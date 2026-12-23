package ua.prime.facesearch

import android.content.Context
import android.graphics.Bitmap
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
import org.opencv.objdetect.FaceRecognizerSF
import java.io.File
import kotlin.math.sqrt

data class LocalFaceMatch(
    val index: Int,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val confidence: Float,
    val embedding: FloatArray
)

data class LocalFaceAnalysis(
    val imageWidth: Int,
    val imageHeight: Int,
    val faces: List<LocalFaceMatch>
)

object LocalFaceAnalyzer {
    private var loadedYuNetPath: String? = null
    private var loadedSFacePath: String? = null
    private var detector: FaceDetectorYN? = null
    private var recognizer: FaceRecognizerSF? = null

    @Synchronized
    fun analyze(context: Context, source: Bitmap): LocalFaceAnalysis {
        check(OpenCVLoader.initLocal()) { "Не вдалося ініціалізувати OpenCV на цьому пристрої." }
        val yuNetFile = FaceModelManager.yunetFile(context)
        val sFaceFile = FaceModelManager.sfaceFile(context)
        check(yuNetFile.isFile && sFaceFile.isFile) { "Спочатку завантажте моделі YuNet і SFace." }
        ensureModelsLoaded(yuNetFile, sFaceFile)

        val maxDimension = 1600
        val scale = minOf(1.0, maxDimension.toDouble() / maxOf(source.width, source.height))
        val bitmap = if (scale < 1.0) {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else source

        val rgba = Mat()
        val bgr = Mat()
        val facesMat = Mat()
        try {
            Utils.bitmapToMat(bitmap, rgba)
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
            val activeDetector = checkNotNull(detector)
            activeDetector.setInputSize(Size(bgr.cols().toDouble(), bgr.rows().toDouble()))
            activeDetector.detect(bgr, facesMat)

            val results = ArrayList<LocalFaceMatch>(facesMat.rows())
            val activeRecognizer = checkNotNull(recognizer)
            for (index in 0 until facesMat.rows()) {
                val faceBox = facesMat.row(index)
                val aligned = Mat()
                val feature = Mat()
                try {
                    activeRecognizer.alignCrop(bgr, faceBox, aligned)
                    activeRecognizer.feature(aligned, feature)
                    val embedding = FloatArray(feature.cols() * feature.rows())
                    val copied = feature.get(0, 0, embedding)
                    check(copied > 0 && embedding.isNotEmpty()) { "Не вдалося отримати вектор ознак обличчя." }
                    results += LocalFaceMatch(
                        index = index + 1,
                        x = faceBox.get(0, 0)[0].toFloat(),
                        y = faceBox.get(0, 1)[0].toFloat(),
                        width = faceBox.get(0, 2)[0].toFloat(),
                        height = faceBox.get(0, 3)[0].toFloat(),
                        confidence = faceBox.get(0, 14)[0].toFloat(),
                        embedding = embedding
                    )
                } finally {
                    faceBox.release()
                    aligned.release()
                    feature.release()
                }
            }
            return LocalFaceAnalysis(bgr.cols(), bgr.rows(), results)
        } finally {
            rgba.release()
            bgr.release()
            facesMat.release()
            if (bitmap !== source) bitmap.recycle()
        }
    }

    fun cosineSimilarity(first: FloatArray, second: FloatArray): Double {
        require(first.isNotEmpty() && first.size == second.size) { "Вектори мають бути однакової ненульової довжини." }
        require(first.all { it.isFinite() } && second.all { it.isFinite() }) {
            "Вектори містять некоректні числові значення."
        }
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (index in first.indices) {
            dot += first[index] * second[index]
            normA += first[index] * first[index]
            normB += second[index] * second[index]
        }
        if (normA == 0.0 || normB == 0.0) return 0.0
        return dot / (sqrt(normA) * sqrt(normB))
    }

    private fun ensureModelsLoaded(yuNetFile: File, sFaceFile: File) {
        if (loadedYuNetPath == yuNetFile.absolutePath && loadedSFacePath == sFaceFile.absolutePath &&
            detector != null && recognizer != null
        ) return

        detector = FaceDetectorYN.create(
            yuNetFile.absolutePath,
            "",
            Size(320.0, 320.0),
            0.85f,
            0.3f,
            5000
        )
        recognizer = FaceRecognizerSF.create(sFaceFile.absolutePath, "")
        loadedYuNetPath = yuNetFile.absolutePath
        loadedSFacePath = sFaceFile.absolutePath
    }
}
