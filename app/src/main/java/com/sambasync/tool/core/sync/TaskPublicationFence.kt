package com.sambasync.tool.core.sync

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes final file submission with local edits, disabling or cancelling that task. */
internal object TaskPublicationFence {
    private val locks = Array(64) { Mutex() }
    suspend fun <T> protect(taskId: String, block: suspend () -> T): T =
        locks[Math.floorMod(taskId.hashCode(), locks.size)].withLock { block() }
}
