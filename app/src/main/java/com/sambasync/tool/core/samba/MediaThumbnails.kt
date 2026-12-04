package com.sambasync.tool.core.samba

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import kotlin.math.roundToInt

internal const val THUMBNAIL_IMAGE_BYTES = 16 * 1024 * 1024
internal const val THUMBNAIL_VIDEO_BYTES = 8 * 1024 * 1024
private const val IMAGE_HEADER_BYTES = 128 * 1024

internal fun decodeImageThumbnail(source: ThumbnailRangeReader, target: Int): Bitmap? {
    // Reuse this prefix for EXIF, dimensions and decoding; camera JPEGs often need no further I/O.
    val header = ByteArray(minOf(source.length, IMAGE_HEADER_BYTES.toLong()).toInt())
    if (header.isEmpty() || source.readAt(0, header, 0, header.size) != header.size) return null
    val jpeg = header.size >= 2 && header[0] == 0xff.toByte() && header[1] == 0xd8.toByte()
    val exif = if (jpeg) {
        try { ExifInterface(header.inputStream()) } catch (_: IOException) { null }
    } else null
    val embedded = exif?.thumbnail?.let { jpegBytes -> sampledBitmap(target) { jpegBytes.inputStream() } }
    val bitmap = embedded ?: run {
        if (source.length > THUMBNAIL_IMAGE_BYTES) return null
        sampledBitmap(target) {
            SequenceInputStream(header.inputStream(), ThumbnailInputStream(source, header.size.toLong()))
        }
    } ?: return null
    val primaryOrientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        ?: ExifInterface.ORIENTATION_NORMAL
    val orientation = if (embedded != null) {
        // AndroidX reads this EXIF thumbnail tag on older releases too. The framework published its name in API 30.
        val tag = if (Build.VERSION.SDK_INT >= 30) android.media.ExifInterface.TAG_THUMBNAIL_ORIENTATION
            else "ThumbnailOrientation"
        exif.getAttributeInt(tag, primaryOrientation)
    } else primaryOrientation
    return bitmap.orient(orientation)
}

private fun Bitmap.orient(orientation: Int): Bitmap {
    // EXIF expresses mirrored rotations as a horizontal flip followed by a clockwise rotation.
    val degrees = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSVERSE -> 90f
        ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180f
        ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSPOSE -> 270f
        else -> 0f
    }
    val flipped = when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL, ExifInterface.ORIENTATION_FLIP_VERTICAL,
        ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE -> true
        else -> false
    }
    if (!flipped && degrees == 0f) return this
    val transform = Matrix().apply {
        if (flipped) setScale(-1f, 1f)
        postRotate(degrees)
    }
    val rotated = Bitmap.createBitmap(this, 0, 0, width, height, transform, true)
    if (rotated !== this) recycle()
    return rotated
}

private fun sampledBitmap(target: Int, open: () -> InputStream): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { BitmapFactory.decodeStream(it, null, bounds) }
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0 || width.toLong() * height > 128_000_000L) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = Integer.highestOneBit((maxOf(width, height) / target).coerceAtLeast(1))
    }
    return open().use { BitmapFactory.decodeStream(it, null, options) }?.fitWithin(target)
}

private class ThumbnailInputStream(private val source: ThumbnailRangeReader, private var position: Long) : InputStream() {
    private val singleByte = ByteArray(1)

    override fun read(): Int = if (read(singleByte, 0, 1) < 0) -1 else singleByte[0].toInt() and 255

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = source.readAt(position, buffer, offset, length)
        if (count > 0) position += count
        return count
    }
}

internal fun decodeVideoThumbnail(source: ThumbnailRangeReader, target: Int): Bitmap? {
    val media = object : MediaDataSource() {
        override fun getSize() = source.length
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int) =
            source.readAt(position, buffer, offset, size)
        override fun close() = source.close()
    }
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(media)
        val sync = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            return retriever.getScaledFrameAtTime(-1L, sync, target, target)
        }
        // Android 8.0 only exposes full-size frame extraction.
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
        if (width <= 0 || height <= 0 || width.toLong() * height > 2_100_000L) return null
        return retriever.getFrameAtTime(-1L, sync)?.fitWithin(target)
    } finally {
        try { retriever.release() } finally { media.close() }
    }
}

private fun Bitmap.fitWithin(target: Int): Bitmap {
    val longest = maxOf(width, height)
    if (longest <= target) return this
    val scale = target.toDouble() / longest
    val scaled = Bitmap.createScaledBitmap(this, (width * scale).roundToInt().coerceAtLeast(1),
        (height * scale).roundToInt().coerceAtLeast(1), true)
    if (scaled !== this) recycle()
    return scaled
}
