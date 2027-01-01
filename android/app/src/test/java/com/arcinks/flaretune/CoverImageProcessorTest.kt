package com.arcinks.flaretune

import android.app.Application
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ColorSpace
import android.net.Uri
import android.os.Build
import com.arcinks.flaretune.data.AndroidCoverImageProcessor
import com.arcinks.flaretune.data.ApiFailure
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverImageProcessorTest {
    private val processor get() = AndroidCoverImageProcessor(RuntimeEnvironment.getApplication())

    @Test fun realNativeBitmapIsCenterCroppedToStaticSquareWebpWithinHostLimit() {
        val bitmap = Bitmap.createBitmap(2400, 1200, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLUE)
        val input = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        bitmap.recycle()
        val output = processor.encode(input)
        assertTrue(output.size <= 5 * 1024 * 1024)
        assertEquals("RIFF", output.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals("WEBP", output.copyOfRange(8, 12).toString(Charsets.US_ASCII))
        val decoded = BitmapFactory.decodeByteArray(output, 0, output.size)
        try { assertEquals(1024, decoded.width); assertEquals(1024, decoded.height) }
        finally { decoded.recycle() }
    }

    @Test fun prepareAvatarProduces512SquareWebp() {
        val context = RuntimeEnvironment.getApplication()
        val input = png(1600, 900)
        val uri = Uri.parse("content://cover-fixture/avatar-512")
        shadowOf(context.contentResolver).registerInputStream(uri, input.inputStream())

        val output = processor.prepareAvatar(uri.toString())

        assertTrue(output.isNotEmpty())
        assertTrue(output.size <= 5 * 1024 * 1024)
        assertEquals("RIFF", output.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals("WEBP", output.copyOfRange(8, 12).toString(Charsets.US_ASCII))
        val decoded = BitmapFactory.decodeByteArray(output, 0, output.size)
        try { assertEquals(512, decoded.width); assertEquals(512, decoded.height) }
        finally { decoded.recycle() }
    }

    @Test fun externalNetworkFileAndMalformedInputsAreRejectedBeforeAnyAuthenticatedRequest() {
        for (uri in listOf("https://other.example/image", "file:///private/image", "data:image/png;base64,AA==")) {
            try { processor.prepare(uri); fail("Expected content URI only") } catch (_: ApiFailure) { }
        }
        for (bytes in listOf(byteArrayOf(), byteArrayOf(1, 2, 3), ByteArray(20 * 1024 * 1024 + 1))) {
            try { processor.encode(bytes); fail("Expected invalid image rejection") } catch (_: ApiFailure) { }
        }
    }

    @Test
    @Config(sdk = [23])
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    fun api23ValidPickedPngTraversesLegacyDecodeWithoutLeavingImageDataInCache() {
        assertEquals(23, Build.VERSION.SDK_INT)
        val context = RuntimeEnvironment.getApplication()
        val input = png(4608, 1024)
        val priorTemporaryFiles = context.cacheDir.listFiles().orEmpty().map { it.name }.toSet()

        // SDK23 uses Robolectric LEGACY: its ImageUtil substitutes PNG for WEBP,
        // so pass stripMetadata = false to verify the API 23 decode/crop/no-cache path.
        // SDK27/35 NATIVE tests verify real WebP bytes and stripWebpMetadata().
        val output = processor.encode(input, stripMetadata = false)

        assertTrue(output.isNotEmpty())
        assertTrue(output.size <= 5 * 1024 * 1024)
        val decoded = BitmapFactory.decodeByteArray(output, 0, output.size)
        try { assertEquals(1024, decoded.width); assertEquals(1024, decoded.height) }
        finally { decoded.recycle() }
        assertEquals(priorTemporaryFiles, context.cacheDir.listFiles().orEmpty().map { it.name }.toSet())
    }

    @Test
    @Config(sdk = [27])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun api27LegacyDecodeUsesPositiveSamplingAndProducesRealWebp() {
        assertEquals(27, Build.VERSION.SDK_INT)
        val output = processor.encode(png(4608, 1024))
        assertTrue(output.size <= 5 * 1024 * 1024)
        assertEquals("RIFF", output.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals("WEBP", output.copyOfRange(8, 12).toString(Charsets.US_ASCII))
        val decoded = BitmapFactory.decodeByteArray(output, 0, output.size)
        try { assertEquals(1024, decoded.width); assertEquals(1024, decoded.height) }
        finally { decoded.recycle() }
    }

    @Test
    @Config(sdk = [27])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun api27LegacyDecodeReadsOrientationWithoutAFile() {
        val bitmap = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888)
        val jpeg = try {
            bitmap.setPixels(IntArray(160 * 80) { if (it % 160 < 80) Color.RED else Color.BLUE }, 0, 160, 0, 0, 160, 80)
            ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it)) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
        // JPEG APP1 with a little-endian TIFF IFD containing orientation 6 (90° clockwise).
        val orientationApp1 = byteArrayOf(
            0xff.toByte(), 0xe1.toByte(), 0, 34, 0x45, 0x78, 0x69, 0x66, 0, 0,
            0x49, 0x49, 42, 0, 8, 0, 0, 0, 1, 0, 0x12, 1, 3, 0,
            1, 0, 0, 0, 6, 0, 0, 0, 0, 0, 0, 0,
        )
        val withOrientation = jpeg.copyOfRange(0, 2) + orientationApp1 + jpeg.copyOfRange(2, jpeg.size)
        val readOnlyCacheContext = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getCacheDir(): File = error("Image orientation must not use the cache directory")
        }
        val output = AndroidCoverImageProcessor(readOnlyCacheContext).encode(withOrientation, targetSize = 64)
        val decoded = BitmapFactory.decodeByteArray(output, 0, output.size)
        try {
            val upper = decoded.getPixel(32, 8)
            val lower = decoded.getPixel(32, 56)
            assertTrue("the red left side should rotate to the top", Color.red(upper) > Color.blue(upper))
            assertTrue("the blue right side should rotate to the bottom", Color.blue(lower) > Color.red(lower))
        } finally {
            decoded.recycle()
        }
    }

    @Test fun displayP3BitmapEncodesTo512SquareWebpWithoutMetadataChunksOrFlags() {
        val displayP3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        val bitmap = Bitmap.createBitmap(1024, 640, Bitmap.Config.ARGB_8888, true, displayP3)
        val input = try {
            bitmap.eraseColor(Color.rgb(220, 40, 120))
            ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally {
            bitmap.recycle()
        }

        val output = processor.encode(input, targetSize = 512)

        assertWebpHasNoMetadataAndExactRiffSize(output)
        val decoded = BitmapFactory.decodeByteArray(output, 0, output.size)
        try {
            assertEquals(512, decoded.width)
            assertEquals(512, decoded.height)
        } finally {
            decoded.recycle()
        }
    }

    @Test fun stripWebpMetadataDropsMetadataChunksAndClearsVp8xFlagsWhileKeepingRiffSizeExact() {
        val vp8xPayload = ByteArray(10).also {
            it[0] = (0x20 or 0x10 or 0x08 or 0x04).toByte() // ICC | ALPH | EXIF | XMP
        }
        val vp8Payload = ByteArray(12)
        val iccpPayload = byteArrayOf(1, 2, 3, 4, 5) // odd length tests padding
        val exifPayload = byteArrayOf(6, 7, 8) // odd length tests padding
        val xmpPayload = byteArrayOf(9, 10, 11, 12)
        val synthetic = buildWebp(
            "VP8X" to vp8xPayload,
            "ICCP" to iccpPayload,
            "VP8 " to vp8Payload,
            "EXIF" to exifPayload,
            "XMP " to xmpPayload,
        )

        val stripped = processor.stripWebpMetadata(synthetic)

        val chunks = parseWebpChunks(stripped)
        assertEquals(listOf("VP8X", "VP8 "), chunks.map { it.first })
        assertEquals("ALPH flag must be preserved while metadata flags are cleared", 0x10, chunks[0].second[0].toInt() and 0xFF)
        assertEquals(stripped.size - 8, readU32LE(stripped, 4))
    }

    @Test fun stripWebpMetadataRejectsMalformedHeaderAndTruncatedChunk() {
        for (bad in listOf(
            byteArrayOf(),
            "PNG!".toByteArray(Charsets.US_ASCII) + ByteArray(16),
            "RIFF\u0008\u0000\u0000\u0000WEBP".toByteArray(Charsets.US_ASCII) + byteArrayOf('V'.code.toByte(), 'P'.code.toByte(), '8'.code.toByte(), ' '.code.toByte(), 20, 0, 0, 0),
        )) {
            try { processor.stripWebpMetadata(bad); fail("Expected invalid WebP rejection") } catch (_: ApiFailure) { }
        }
    }

    private fun assertWebpHasNoMetadataAndExactRiffSize(bytes: ByteArray) {
        assertTrue(bytes.size in 20..(5 * 1024 * 1024))
        assertEquals("RIFF", bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals("WEBP", bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII))
        assertEquals(bytes.size - 8, readU32LE(bytes, 4))
        for ((type, payload) in parseWebpChunks(bytes)) {
            assertFalse("Unexpected metadata chunk $type", type in setOf("ICCP", "EXIF", "XMP "))
            if (type == "VP8X") {
                val flags = payload[0].toInt() and 0xFF
                assertEquals("Unexpected VP8X flags: 0x${flags.toString(16)}", 0, flags and 0x10.inv())
            }
        }
    }

    private fun parseWebpChunks(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val result = mutableListOf<Pair<String, ByteArray>>()
        var at = 12
        while (at < bytes.size) {
            assertTrue("Truncated chunk header at $at", at + 8 <= bytes.size)
            val type = bytes.copyOfRange(at, at + 4).toString(Charsets.US_ASCII)
            val length = readU32LE(bytes, at + 4)
            val end = at + 8 + length + (length % 2)
            assertTrue("Truncated chunk payload for $type", end <= bytes.size)
            result += type to bytes.copyOfRange(at + 8, at + 8 + length)
            at = end
        }
        return result
    }

    private fun buildWebp(vararg chunks: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(ByteArray(4))
        out.write("WEBP".toByteArray(Charsets.US_ASCII))
        for ((type, payload) in chunks) {
            out.write(type.toByteArray(Charsets.US_ASCII))
            out.write(u32LE(payload.size))
            out.write(payload)
            if (payload.size % 2 == 1) out.write(0)
        }
        return out.toByteArray().also { bytes ->
            val sizeBytes = u32LE(bytes.size - 8)
            System.arraycopy(sizeBytes, 0, bytes, 4, 4)
        }
    }

    private fun readU32LE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun u32LE(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte(),
    )

    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(android.graphics.Color.BLUE)
            val output = ByteArrayOutputStream()
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            return output.toByteArray()
        } finally { bitmap.recycle() }
    }
}
