package com.sambasync.tool.ui.files

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VisibleThumbnailRequestsTest {
    @Test
    fun scrollCancelsActiveAndWaitingRowsAndKeepsTwoReadsThroughCleanup() = runTest {
        val started = mutableListOf<Int>()
        val cancelled = mutableListOf<Int>()
        val displayed = mutableListOf<Int>()
        val finish = (1..6).associateWith { CompletableDeferred<Unit>() }
        val releaseCancelledRead = CompletableDeferred<Unit>()
        var visible = setOf(1, 2, 3, 4)
        var active = 0
        var maximum = 0
        val requests = VisibleThumbnailRequests<Int, Int>(this, { it in visible }, { row ->
            started += row
            active++
            maximum = maxOf(maximum, active)
            try {
                finish.getValue(row).await()
                row
            } finally {
                if (!currentCoroutineContext().isActive) {
                    cancelled += row
                    withContext(NonCancellable) { releaseCancelledRead.await() }
                }
                active--
            }
        }, { _, result -> displayed += result })

        requests.update(visible)
        runCurrent()
        assertEquals(listOf(1, 2), started)

        visible = setOf(2, 5, 6)
        requests.update(visible)
        runCurrent()
        assertEquals(listOf(1), cancelled)
        assertEquals(listOf(1, 2), started)

        finish.getValue(2).complete(Unit)
        runCurrent()
        assertEquals(listOf(1, 2, 5), started)
        releaseCancelledRead.complete(Unit)
        runCurrent()
        assertEquals(listOf(1, 2, 5, 6), started)
        finish.getValue(5).complete(Unit)
        finish.getValue(6).complete(Unit)
        runCurrent()
        assertEquals(listOf(2, 5, 6), displayed)
        assertEquals(2, maximum)
    }

    @Test
    fun recycledRowCannotReceiveLateResultOrStartAQueuedOffscreenReadBeforeNextDraw() = runTest {
        val started = mutableListOf<String>()
        val displayed = mutableListOf<String>()
        val finish = CompletableDeferred<Unit>()
        var visible = setOf("a", "b", "c")
        val requests = VisibleThumbnailRequests<String, String>(this, { it in visible }, { name ->
            started += name
            finish.await()
            name
        }, { _, result -> displayed += result })

        requests.update(visible)
        runCurrent()
        visible = setOf("d")
        finish.complete(Unit)
        runCurrent()
        assertEquals(listOf("a", "b"), started)
        assertEquals(emptyList<String>(), displayed)
        requests.update(visible)
        runCurrent()
        assertEquals(listOf("d"), displayed)
    }

    @Test
    fun leavingAndReopeningSameFileDiscardsOldCompletion() = runTest {
        val oldRead = CompletableDeferred<Unit>()
        val displayed = mutableListOf<String>()
        var reads = 0
        val requests = VisibleThumbnailRequests<String, String>(this, { true }, {
            if (++reads == 1) {
                withContext(NonCancellable) { oldRead.await() }
                "old"
            } else {
                "current"
            }
        }, { _, result -> displayed += result })

        requests.update(setOf("same/path.jpg"))
        runCurrent()
        requests.update(emptySet())
        requests.update(setOf("same/path.jpg"))
        runCurrent()
        oldRead.complete(Unit)
        runCurrent()
        assertEquals(listOf("current"), displayed)
    }

    @Test
    fun aReboundRowCanReloadWhenItReturnsBetweenViewportPasses() = runTest {
        var bound = true
        val finish = CompletableDeferred<Unit>()
        var reads = 0
        val displayed = mutableListOf<Int>()
        val requests = VisibleThumbnailRequests<Int, Int>(this, { bound }, {
            reads++
            finish.await()
            reads
        }, { _, result -> displayed += result })

        requests.update(setOf(1))
        runCurrent()
        bound = false
        finish.complete(Unit)
        runCurrent()
        bound = true
        requests.update(setOf(1))
        runCurrent()
        assertEquals(listOf(2), displayed)
    }

    @Test
    fun unchangedViewportDoesNotRetryFailedFilesOnEveryFrame() = runTest {
        val reads = mutableListOf<String>()
        val displayed = mutableListOf<String>()
        val requests = VisibleThumbnailRequests<String, String>(this, { true }, { name ->
            reads += name
            if (name == "unreadable") throw java.io.IOException()
            if (name == "unsupported") null else name
        }, { _, result -> displayed += result })
        val visible = setOf("unreadable", "unsupported", "photo")

        repeat(3) {
            requests.update(visible)
            runCurrent()
        }
        assertEquals(listOf("unreadable", "unsupported", "photo"), reads)
        assertEquals(listOf("photo"), displayed)
    }
}
