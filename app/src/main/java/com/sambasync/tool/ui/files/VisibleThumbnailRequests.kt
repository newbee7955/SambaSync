package com.sambasync.tool.ui.files

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal class VisibleThumbnailRequests<K : Any, T : Any>(
    private val scope: CoroutineScope,
    private val isVisible: (K) -> Boolean,
    private val load: suspend (K) -> T?,
    private val onReady: (K, T) -> Unit
) {
    // Call on the UI thread. Completed entries suppress retries until the row leaves the viewport.
    private val jobs = mutableMapOf<K, Job>()
    private var wanted: Set<K> = emptySet()

    fun update(visible: Set<K>) {
        wanted = visible
        for (key in jobs.keys - visible) jobs.remove(key)?.cancel()
        for (key in visible) {
            if (key in jobs) continue
            val job = scope.launch(start = CoroutineStart.LAZY) {
                val result = permits.withPermit {
                    ensureActive()
                    if (!stillWanted(key)) {
                        jobs.remove(key)
                        return@launch
                    }
                    try {
                        load(key)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                }
                ensureActive()
                if (!stillWanted(key)) jobs.remove(key)
                else if (result != null) onReady(key, result)
            }
            jobs[key] = job
            job.start()
        }
    }

    private fun stillWanted(key: K): Boolean = key in wanted && isVisible(key)

    private companion object {
        // A cancelled SMB read keeps its slot until its cleanup finishes, even across recreated views.
        val permits = Semaphore(2)
    }
}
