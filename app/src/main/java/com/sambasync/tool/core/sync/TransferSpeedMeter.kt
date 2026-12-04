package com.sambasync.tool.core.sync

import java.util.ArrayDeque

/** Recent payload bytes per elapsed second. Verification and previously verified prefixes are excluded. */
internal class TransferSpeedMeter {
    private data class Sample(val time: Long, val bytes: Long)
    private val window = ArrayDeque<Sample>()
    private var last: Sample? = null

    fun sample(elapsedMillis: Long, copiedBytes: Long, transferring: Boolean): Long? {
        val next = Sample(elapsedMillis, copiedBytes)
        val previous = last
        last = next
        if (!transferring || previous != null && (elapsedMillis < previous.time ||
                elapsedMillis - previous.time > WINDOW_MS || copiedBytes < previous.bytes)) {
            window.clear()
            if (transferring) window.add(next)
            return null
        }
        if (window.isEmpty() && previous != null && elapsedMillis - previous.time in 1..1_500L) {
            window.add(previous)
        }
        if (window.peekLast()?.time == elapsedMillis) window.removeLast()
        window.add(next)
        while (window.size > 1 && elapsedMillis - window.first.time > WINDOW_MS) window.removeFirst()
        val duration = elapsedMillis - window.first.time
        return if (duration < 500L) null else ((copiedBytes - window.first.bytes).toDouble() * 1_000 / duration).toLong()
    }

    private companion object { const val WINDOW_MS = 3_000L }
}
