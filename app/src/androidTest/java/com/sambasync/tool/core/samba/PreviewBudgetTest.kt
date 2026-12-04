package com.sambasync.tool.core.samba

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sambasync.tool.qa.QaAccess
import com.sambasync.tool.ui.files.officeViewIntent
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PreviewBudgetTest {
    @Test fun unknownLengthQuotaCancellationAndCleanupStayInsideTheirOwnPreview() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = File(context.cacheDir, "qa-preview-" + UUID.randomUUID()).apply { check(mkdir()) }
        val cache = PreviewCache(object : ContextWrapper(context) { override fun getCacheDir() = scope },
            EntryPointAccessors.fromApplication(context, QaAccess::class.java).remote())
        val folder = File(scope, "smb-previews")
        try {
            var opened = false
            val rejected = runCatching { cache.cache(PreviewKind.TEXT, PreviewKind.TEXT.limit + 1) {
                opened = true; byteArrayOf().inputStream()
            } }
            assertTrue(rejected.exceptionOrNull() is IOException)
            assertFalse(opened)
            val overrun = runCatching { cache.cache(PreviewKind.TEXT, -1) {
                ByteArray((PreviewKind.TEXT.limit + 1).toInt()).inputStream()
            } }
            assertTrue(overrun.exceptionOrNull() is IOException)
            assertEquals(0, folder.listFiles().orEmpty().size)

            val first = cache.cache(PreviewKind.TEXT, 3) { "abc".byteInputStream() }
            val second = cache.cache(PreviewKind.TEXT, 3) { "def".byteInputStream() }
            assertNotEquals(first.name, second.name)
            cache.release(first)
            cache.recover()
            assertEquals("def", second.readText())
            val admitted = CompletableDeferred<Unit>()
            val hold = CompletableDeferred<Unit>()
            val inflight = launch(Dispatchers.IO) { cache.cache(PreviewKind.VIDEO, -1) {
                admitted.complete(Unit); hold.await(); byteArrayOf().inputStream()
            } }
            admitted.await()
            assertTrue(runCatching { cache.cache(PreviewKind.VIDEO, -1) { byteArrayOf().inputStream() } }
                .exceptionOrNull() is IOException)
            inflight.cancelAndJoin()
            assertEquals(setOf(second), folder.listFiles().orEmpty().toSet())
            cache.release(second)

            val document = cache.cache(PreviewKind.OFFICE, 0) { byteArrayOf().inputStream() }
            cache.handedToViewer(document)
            cache.recover()
            assertTrue(document.exists())
            check(document.setLastModified(System.currentTimeMillis() - 31 * 60 * 1000))
            cache.recover()
            assertFalse(document.exists())
        } finally {
            folder.listFiles().orEmpty().forEach(File::delete)
            folder.delete()
            scope.delete()
        }
    }

    @Test fun officeViewerReceivesOneTemporaryReadGrantWithAUsableName() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = File(ctx.cacheDir, "smb-previews").apply { mkdirs() }
        val file = File.createTempFile("qa-", ".view", root)
        try {
            file.writeText("fixture")
            val intent = officeViewIntent(ctx, file, "会议记录.docx")
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals("content", intent.data?.scheme)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
            assertEquals(1, intent.clipData?.itemCount)
            assertEquals(intent.data, intent.clipData?.getItemAt(0)?.uri)
            assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", intent.type)
            ctx.contentResolver.query(intent.data!!, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)!!.use {
                assertTrue(it.moveToFirst()); assertEquals("会议记录.docx", it.getString(0))
            }
            assertEquals("fixture", ctx.contentResolver.openInputStream(intent.data!!)!!.bufferedReader().use { it.readText() })
            assertTrue(runCatching { FileProvider.getUriForFile(ctx, ctx.packageName + ".preview",
                File(ctx.filesDir, "different-private-file")) }.exceptionOrNull() is IllegalArgumentException)
        } finally { file.delete() }
    }
}
