package ua.prime.facesearch

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.BufferedInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ImageUtilsTest {
    @Test
    fun decodeAndRotate_appliesAllEightExifOrientations() {
        for (orientation in 1..8) {
            val bytes = jpegWithExifOrientation(orientation)
            val storedOrientation = ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_UNDEFINED
            )
            assertEquals("stored EXIF orientation", orientation, storedOrientation)
            val bufferedOrientation = ExifInterface(
                BufferedInputStream(ByteArrayInputStream(bytes))
            ).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_UNDEFINED
            )
            assertEquals("buffered EXIF orientation", orientation, bufferedOrientation)
            val decoded = ImageUtils.decodeAndRotate(
                openInputStream = { ByteArrayInputStream(bytes) },
                maxDimension = 512
            )

            val swapsDimensions = orientation >= 5
            assertEquals("width for EXIF $orientation", if (swapsDimensions) 64 else 128, decoded.width)
            assertEquals("height for EXIF $orientation", if (swapsDimensions) 128 else 64, decoded.height)

            val expected = expectedCornerColors(orientation)
            val actual = listOf(
                decoded.getPixel(decoded.width / 4, decoded.height / 4),
                decoded.getPixel(decoded.width * 3 / 4, decoded.height / 4),
                decoded.getPixel(decoded.width / 4, decoded.height * 3 / 4),
                decoded.getPixel(decoded.width * 3 / 4, decoded.height * 3 / 4)
            )
            expected.zip(actual).forEachIndexed { index, (expectedColor, actualColor) ->
                assertColorNear("EXIF $orientation corner $index", expectedColor, actualColor)
            }
        }
    }

    @Test
    fun applyExifOrientation_flipsHorizontalPixelsIndependentlyOfJpegExif() {
        val source = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) {
            for (x in 0 until 128) {
                val color = when {
                    x < 64 && y < 32 -> Color.RED
                    x >= 64 && y < 32 -> Color.GREEN
                    x < 64 && y >= 32 -> Color.BLUE
                    else -> Color.YELLOW
                }
                source.setPixel(x, y, color)
            }
        }

        val flipped = ImageUtils.applyExifOrientation(
            source,
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL
        )
        try {
            assertEquals(128, flipped.width)
            assertEquals(64, flipped.height)
            assertColorNear("direct EXIF 2 top-left", Color.GREEN, flipped.getPixel(32, 16))
            assertColorNear("direct EXIF 2 top-right", Color.RED, flipped.getPixel(96, 16))
            assertColorNear("direct EXIF 2 bottom-left", Color.YELLOW, flipped.getPixel(32, 48))
            assertColorNear("direct EXIF 2 bottom-right", Color.BLUE, flipped.getPixel(96, 48))
        } finally {
            flipped.recycle()
            source.recycle()
        }
    }

    @Test
    fun androidBitmapCreateBitmap_appliesExplicitScaleAndTranslationForHorizontalFlip() {
        val source = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) {
            for (x in 0 until 128) {
                source.setPixel(x, y, when {
                    x < 64 && y < 32 -> Color.RED
                    x >= 64 && y < 32 -> Color.GREEN
                    x < 64 && y >= 32 -> Color.BLUE
                    else -> Color.YELLOW
                })
            }
        }
        val matrix = Matrix().apply {
            setScale(-1f, 1f)
            postTranslate(128f, 0f)
        }
        val flipped = Bitmap.createBitmap(source, 0, 0, 128, 64, matrix, true)
        try {
            assertColorNear("scale/translate EXIF 2 top-left", Color.GREEN, flipped.getPixel(32, 16))
            assertColorNear("scale/translate EXIF 2 top-right", Color.RED, flipped.getPixel(96, 16))
        } finally {
            flipped.recycle()
            source.recycle()
        }
    }

    @Test
    fun decodeAndRotate_respectsMaximumDimension() {
        val bytes = jpegWithExifOrientation(ExifInterface.ORIENTATION_NORMAL)
        val decoded = ImageUtils.decodeAndRotate(
            openInputStream = { ByteArrayInputStream(bytes) },
            maxDimension = 32
        )
        assertEquals(32, decoded.width)
        assertEquals(16, decoded.height)
    }

    @Test
    fun decodeAndRotate_rejectsUnavailableInputStream() {
        try {
            ImageUtils.decodeAndRotate(
                openInputStream = { null },
                maxDimension = 512
            )
            throw AssertionError("Unavailable image stream should not decode")
        } catch (expected: java.io.IOException) {
            assertTrue(expected.message.orEmpty().isNotBlank())
        }
    }

    private fun jpegWithExifOrientation(orientation: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) {
            for (x in 0 until 128) {
                val color = when {
                    x < 64 && y < 32 -> Color.RED
                    x >= 64 && y < 32 -> Color.GREEN
                    x < 64 && y >= 32 -> Color.BLUE
                    else -> Color.YELLOW
                }
                bitmap.setPixel(x, y, color)
            }
        }

        val output = ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, output))
        bitmap.recycle()

        val file = File.createTempFile("prime-exif-", ".jpg")
        try {
            file.writeBytes(output.toByteArray())
            ExifInterface(file.absolutePath).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
            return file.readBytes()
        } finally {
            file.delete()
        }
    }

    private fun expectedCornerColors(orientation: Int): List<Int> = when (orientation) {
        ExifInterface.ORIENTATION_NORMAL -> listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> listOf(Color.GREEN, Color.RED, Color.YELLOW, Color.BLUE)
        ExifInterface.ORIENTATION_ROTATE_180 -> listOf(Color.YELLOW, Color.BLUE, Color.GREEN, Color.RED)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> listOf(Color.BLUE, Color.YELLOW, Color.RED, Color.GREEN)
        ExifInterface.ORIENTATION_TRANSPOSE -> listOf(Color.RED, Color.BLUE, Color.GREEN, Color.YELLOW)
        ExifInterface.ORIENTATION_ROTATE_90 -> listOf(Color.BLUE, Color.RED, Color.YELLOW, Color.GREEN)
        ExifInterface.ORIENTATION_TRANSVERSE -> listOf(Color.YELLOW, Color.GREEN, Color.BLUE, Color.RED)
        ExifInterface.ORIENTATION_ROTATE_270 -> listOf(Color.GREEN, Color.YELLOW, Color.RED, Color.BLUE)
        else -> error("Unexpected EXIF orientation: $orientation")
    }

    private fun assertColorNear(message: String, expected: Int, actual: Int) {
        val tolerance = 65
        assertTrue("$message red channel expected=${Color.red(expected)} actual=${Color.red(actual)}", kotlin.math.abs(Color.red(expected) - Color.red(actual)) <= tolerance)
        assertTrue("$message green channel expected=${Color.green(expected)} actual=${Color.green(actual)}", kotlin.math.abs(Color.green(expected) - Color.green(actual)) <= tolerance)
        assertTrue("$message blue channel expected=${Color.blue(expected)} actual=${Color.blue(actual)}", kotlin.math.abs(Color.blue(expected) - Color.blue(actual)) <= tolerance)
    }
}
