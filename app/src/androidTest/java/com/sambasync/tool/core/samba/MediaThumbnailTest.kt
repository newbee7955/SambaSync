package com.sambasync.tool.core.samba

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaThumbnailTest {
    private fun readAsset(name: String): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { it.readBytes() }

    private fun source(bytes: ByteArray) = ThumbnailRangeReader(bytes.size.toLong(), bytes.size, {}) {
        position, target, offset, count ->
        bytes.copyInto(target, offset, position.toInt(), position.toInt() + count)
        count
    }

    @Test fun jpegIsSampledAndRotatedUsingItsExifOrientation() {
        val thumbnail = source(readAsset("thumbnail-oriented.jpg")).use { decodeImageThumbnail(it, 32) }!!
        try {
            assertEquals(16, thumbnail.width)
            assertEquals(32, thumbnail.height)
            val top = thumbnail.getPixel(8, 4)
            val bottom = thumbnail.getPixel(8, 27)
            assertTrue(Color.red(top) > 180 && Color.green(top) < 60)
            assertTrue(Color.green(bottom) > 180 && Color.red(bottom) < 60)
        } finally {
            thumbnail.recycle()
        }
    }

    @Test fun largeCameraJpegUsesTheEmbeddedPreviewsOwnOrientation() {
        val header = readAsset("thumbnail-embedded.jpg")
        var transferred = 0
        val source = ThumbnailRangeReader(64L shl 20, 256 * 1024, {}) { position, target, offset, count ->
            target.fill(0, offset, offset + count)
            if (position < header.size) {
                val start = position.toInt()
                header.copyInto(target, offset, start, minOf(header.size, start + count))
            }
            transferred += count
            count
        }
        val thumbnail = source.use { decodeImageThumbnail(it, 32) }!!
        try {
            assertEquals(16, thumbnail.width)
            assertEquals(32, thumbnail.height)
            assertTrue(Color.red(thumbnail.getPixel(8, 4)) > 180)
            assertTrue(Color.green(thumbnail.getPixel(8, 27)) > 180)
            assertTrue(transferred <= 128 * 1024)
        } finally {
            thumbnail.recycle()
        }
    }

    @Test fun h264VideoWithItsIndexAtTheEndProducesABlueFrameWithinOneMibibyte() {
        val movie = readAsset("thumbnail-blue.mp4")
        val atoms = ByteBuffer.wrap(movie)
        var index = 0
        while (atoms.getInt(index + 4) != 0x6d6f6f76) index += atoms.getInt(index) // "moov"
        // Insert a virtual 64 MiB MP4 "free" box before moov. The media offsets in moov still point to mdat.
        val padding = 64 shl 20
        val free = ByteBuffer.allocate(8).putInt(padding).put("free".toByteArray(Charsets.US_ASCII)).array()
        val transferred = AtomicInteger()
        val readIndex = AtomicBoolean()
        val source = ThumbnailRangeReader(movie.size.toLong() + padding, 1 shl 20, {}) { position, target, offset, count ->
            for (i in 0 until count) {
                val at = position.toInt() + i
                target[offset + i] = when {
                    at < index -> movie[at]
                    at < index + free.size -> free[at - index]
                    at < index + padding -> 0
                    else -> movie[at - padding]
                }
            }
            if (position + count > index + padding) readIndex.set(true)
            transferred.addAndGet(count)
            count
        }
        val thumbnail = source.use { decodeVideoThumbnail(it, 32) }!!
        try {
            assertEquals(32, thumbnail.width)
            assertEquals(16, thumbnail.height)
            val pixel = thumbnail.getPixel(16, 8)
            assertTrue(Color.blue(pixel) > 180 && Color.red(pixel) < 60)
            assertTrue(readIndex.get())
            assertTrue(transferred.get() <= (1 shl 20))
        } finally {
            thumbnail.recycle()
        }
    }
}
