package com.sambasync.tool

import android.app.Activity
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.PixelCopy
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Captures only the rendered target window, even when other apps are present on a shared emulator. */
internal fun <T : Activity> screenshot(scenario: ActivityScenario<T>, name: String) {
    if (Build.VERSION.SDK_INT < 26 || InstrumentationRegistry.getArguments().getString("capture_workflow") != "true") return
    val output = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "qa-workflow-screens")
    check(output.isDirectory || output.mkdir())
    val callbacks = HandlerThread("qa-window-capture").apply { start() }
    try {
        val done = CountDownLatch(1)
        var status = PixelCopy.ERROR_UNKNOWN
        lateinit var bitmap: Bitmap
        scenario.onActivity { activity ->
            val view = activity.window.decorView
            check(view.isAttachedToWindow && view.width > 0 && view.height > 0)
            bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(activity.window, bitmap, { result -> status = result; done.countDown() }, Handler(callbacks.looper))
        }
        assertTrue(done.await(8, TimeUnit.SECONDS))
        assertEquals(PixelCopy.SUCCESS, status)
        File(output, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    } finally { callbacks.quitSafely() }
}
