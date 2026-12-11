package com.arcinks.flaretune

import android.app.Application
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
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
        val uri = Uri.parse("content://cover-fixture/api23")
        shadowOf(context.contentResolver).registerInputStream(uri, input.inputStream())
        val priorTemporaryFiles = context.cacheDir.listFiles().orEmpty().map { it.name }.toSet()

        val output = processor.prepare(uri.toString())

        assertTrue(output.isNotEmpty())
        assertTrue(output.size <= 5 * 1024 * 1024)
        val decoded = BitmapFactory.decodeByteArray(output, 0, output.size)
        try { assertEquals(1024, decoded.width); assertEquals(1024, decoded.height) }
        finally { decoded.recycle() }
        assertEquals(priorTemporaryFiles, context.cacheDir.listFiles().orEmpty().map { it.name }.toSet())
        // SDK23 uses Robolectric LEGACY: its ImageUtil substitutes PNG for WEBP.
        // This covers the actual old decode/crop path; the SDK27 NATIVE test verifies WebP bytes.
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
