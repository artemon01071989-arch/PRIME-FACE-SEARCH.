package ua.prime.facesearch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Shared image decoder. Call from a background dispatcher.
 *
 * ImageDecoder applies EXIF orientation itself on Android 9+; the legacy
 * BitmapFactory path reads and applies EXIF exactly once on API 26-27.
 */
object ImageUtils {
    private const val DEFAULT_MAX_DIMENSION = 1600

    @JvmStatic
    @JvmOverloads
    fun decodeAndRotate(
        context: Context,
        uri: Uri,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): Bitmap {
        require(maxDimension > 0) { "Максимальний розмір має бути більшим за нуль." }
        val resolver = context.contentResolver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(resolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
                val largestSide = maxOf(info.size.width, info.size.height)
                require(largestSide > 0) { "Некоректні розміри зображення." }
                if (largestSide > maxDimension) {
                    val scale = maxDimension.toDouble() / largestSide.toDouble()
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1),
                        (info.size.height * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
        }

        return decodeLegacy(
            openInputStream = { resolver.openInputStream(uri) },
            maxDimension = maxDimension
        )
    }

    /**
     * Stream-based overload makes the API 26-27 decoding path independently
     * testable without changing the production ContentResolver entry point.
     */
    internal fun decodeAndRotate(
        openInputStream: () -> InputStream?,
        maxDimension: Int = DEFAULT_MAX_DIMENSION
    ): Bitmap = decodeLegacy(openInputStream, maxDimension)

    private fun decodeLegacy(
        openInputStream: () -> InputStream?,
        maxDimension: Int
    ): Bitmap {
        require(maxDimension > 0) { "Максимальний розмір має бути більшим за нуль." }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openInputStream().useStream { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("Вибраний файл не є коректним растровим зображенням.")
        }

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDimension ||
            bounds.outHeight / sampleSize > maxDimension
        ) {
            // Dimensions are positive Ints. This guard prevents multiplication overflow.
            if (sampleSize > Int.MAX_VALUE / 2) break
            sampleSize *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = openInputStream().useStream { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        } ?: throw IOException("Не вдалося декодувати вибране фото.")

        val orientation = try {
            openInputStream().useStream { stream ->
                ExifInterface(BufferedInputStream(stream)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        } catch (_: IOException) {
            // A readable image with absent or malformed EXIF remains usable.
            ExifInterface.ORIENTATION_NORMAL
        }

        return applyExifOrientation(decoded, orientation)
    }

    private inline fun <T> InputStream?.useStream(block: (InputStream) -> T): T {
        val stream = this ?: throw IOException("Не вдалося відкрити потік зображення.")
        return stream.use(block)
    }

    internal fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val matrix = Matrix()

        // Map the source image rectangle to the correctly oriented destination.
        val values = when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                floatArrayOf(-1f, 0f, width.toFloat(), 0f, 1f, 0f, 0f, 0f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 ->
                floatArrayOf(-1f, 0f, width.toFloat(), 0f, -1f, height.toFloat(), 0f, 0f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL ->
                floatArrayOf(1f, 0f, 0f, 0f, -1f, height.toFloat(), 0f, 0f, 1f)
            ExifInterface.ORIENTATION_TRANSPOSE ->
                floatArrayOf(0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
            ExifInterface.ORIENTATION_ROTATE_90 ->
                floatArrayOf(0f, -1f, height.toFloat(), 1f, 0f, 0f, 0f, 0f, 1f)
            ExifInterface.ORIENTATION_TRANSVERSE ->
                floatArrayOf(0f, -1f, height.toFloat(), -1f, 0f, width.toFloat(), 0f, 0f, 1f)
            ExifInterface.ORIENTATION_ROTATE_270 ->
                floatArrayOf(0f, 1f, 0f, -1f, 0f, width.toFloat(), 0f, 0f, 1f)
            else -> return bitmap
        }

        matrix.setValues(values)
        return Bitmap.createBitmap(bitmap, 0, 0, width, height, matrix, true)
    }
}
