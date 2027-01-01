package com.arcinks.flaretune.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream

fun interface CoverImageProcessor {
    /** Transient picker URI in, metadata-free 1024 square WebP out. Never persists the URI. */
    fun prepare(sourceUri: String): ByteArray

    /** Transient picker URI in, metadata-free 512 square WebP out for account avatars. */
    fun prepareAvatar(sourceUri: String): ByteArray = prepare(sourceUri)
}

class AndroidCoverImageProcessor(private val context: Context) : CoverImageProcessor {
    override fun prepare(sourceUri: String): ByteArray = prepareSquareWebp(sourceUri, 1024)

    override fun prepareAvatar(sourceUri: String): ByteArray = prepareSquareWebp(sourceUri, 512)

    private fun prepareSquareWebp(sourceUri: String, targetSize: Int): ByteArray {
        try {
            val uri = Uri.parse(sourceUri)
            if (uri.scheme != "content" || uri.authority.isNullOrBlank()) throw ApiFailure(Failure.REQUEST)
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_SOURCE_BYTES) throw ApiFailure(Failure.REQUEST)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: throw ApiFailure(Failure.REQUEST)
            return encode(bytes, targetSize)
        } catch (error: ApiFailure) { throw error }
        catch (_: Exception) { throw ApiFailure(Failure.REQUEST) }
    }

    internal fun encode(bytes: ByteArray, targetSize: Int = 1024, stripMetadata: Boolean = true): ByteArray {
        if (bytes.isEmpty() || bytes.size > MAX_SOURCE_BYTES) throw ApiFailure(Failure.REQUEST)
        val decodeCap = (targetSize * 2).coerceAtLeast(1024)
        val bitmaps = linkedSetOf<Bitmap>()
        try {
            var decoded = if (Build.VERSION.SDK_INT >= 28) {
                try {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                        if (info.size.width !in 1..32768 || info.size.height !in 1..32768) throw ApiFailure(Failure.REQUEST)
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                        val scale = (decodeCap.toDouble() / maxOf(info.size.width, info.size.height)).coerceAtMost(1.0)
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt().coerceAtLeast(1),
                            (info.size.height * scale).toInt().coerceAtLeast(1),
                        )
                    }
                } catch (error: ApiFailure) {
                    throw error
                } catch (_: Exception) {
                    throw ApiFailure(Failure.REQUEST)
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth !in 1..32768 || bounds.outHeight !in 1..32768) throw ApiFailure(Failure.REQUEST)
                val options = BitmapFactory.Options().apply { inSampleSize = 1 }
                while (maxOf(bounds.outWidth, bounds.outHeight) / (options.inSampleSize * 2) >= decodeCap)
                    options.inSampleSize *= 2
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    ?: throw ApiFailure(Failure.REQUEST)
                bitmaps += bitmap
                orient(bitmap, bytes)
            }
            bitmaps += decoded
            val size = minOf(decoded.width, decoded.height)
            val square = Bitmap.createBitmap(decoded, (decoded.width - size) / 2, (decoded.height - size) / 2, size, size)
            bitmaps += square
            decoded = Bitmap.createScaledBitmap(square, targetSize, targetSize, true)
            bitmaps += decoded
            val output = ByteArrayOutputStream()
            @Suppress("DEPRECATION")
            val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            if (!decoded.compress(format, 90, output) || output.size() !in 1..MAX_COVER_BYTES)
                throw ApiFailure(Failure.REQUEST)
            val encoded = output.toByteArray()
            return if (stripMetadata) stripWebpMetadata(encoded) else encoded
        } finally { bitmaps.forEach { if (!it.isRecycled) it.recycle() } }
    }

    internal fun stripWebpMetadata(bytes: ByteArray): ByteArray {
        if (bytes.size < 12 ||
            bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII) != "RIFF" ||
            bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) != "WEBP"
        ) throw ApiFailure(Failure.REQUEST)
        val chunks = mutableListOf<ByteArray>()
        var size = 12L
        var at = 12
        while (at + 8 <= bytes.size) {
            val type = bytes.copyOfRange(at, at + 4).toString(Charsets.US_ASCII)
            val length = readU32LE(bytes, at + 4)
            val end = at.toLong() + 8L + length + (length % 2L)
            if (end > bytes.size.toLong()) throw ApiFailure(Failure.REQUEST)
            if (type !in METADATA_CHUNKS) {
                val chunk = bytes.copyOfRange(at, end.toInt())
                if (type == "VP8X") {
                    if (length < 1L) throw ApiFailure(Failure.REQUEST)
                    chunk[8] = (chunk[8].toInt() and VP8X_METADATA_FLAGS.inv()).toByte()
                }
                chunks += chunk
                size += chunk.size.toLong()
            }
            at = end.toInt()
        }
        if (at != bytes.size || size !in 1L..MAX_COVER_BYTES.toLong()) throw ApiFailure(Failure.REQUEST)
        val output = ByteArray(size.toInt())
        System.arraycopy(bytes, 0, output, 0, 12)
        writeU32LE(output, 4, size - 8L)
        var offset = 12
        for (chunk in chunks) {
            System.arraycopy(chunk, 0, output, offset, chunk.size)
            offset += chunk.size
        }
        return output
    }

    private fun readU32LE(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

    private fun writeU32LE(bytes: ByteArray, offset: Int, value: Long) {
        bytes[offset] = (value and 0xFFL).toByte()
        bytes[offset + 1] = ((value ushr 8) and 0xFFL).toByte()
        bytes[offset + 2] = ((value ushr 16) and 0xFFL).toByte()
        bytes[offset + 3] = ((value ushr 24) and 0xFFL).toByte()
    }

    private fun orient(bitmap: Bitmap, bytes: ByteArray): Bitmap {
        val orientation = try {
            ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private companion object {
        const val MAX_SOURCE_BYTES = 20 * 1024 * 1024
        const val MAX_COVER_BYTES = 5 * 1024 * 1024
        const val VP8X_METADATA_FLAGS = 32 or 8 or 4
        val METADATA_CHUNKS = setOf("ICCP", "EXIF", "XMP ")
    }
}
