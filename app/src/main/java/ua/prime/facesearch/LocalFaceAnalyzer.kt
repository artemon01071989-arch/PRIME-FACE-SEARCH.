package ua.prime.facesearch

import android.content.Context
import android.graphics.Bitmap
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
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

/**
 * On-device face pipeline: YuNet detection + InsightFace ArcFace MobileFaceNet (w600k_mbf).
 * ArcFace input follows InsightFace preprocessing: five-point similarity alignment to 112x112,
 * RGB channel order, and (pixel - 127.5) / 127.5 normalization.
 */
object LocalFaceAnalyzer {
    private var loadedYuNetPath: String? = null
    private var loadedArcFacePath: String? = null
    private var detector: FaceDetectorYN? = null
    private var recognizer: Net? = null

    private val arcFaceTemplate = arrayOf(
        Point(38.2946, 51.6963),
        Point(73.5318, 51.5014),
        Point(56.0252, 71.7366),
        Point(41.5493, 92.3655),
        Point(70.7299, 92.2041)
    )

    @Synchronized
    fun analyze(context: Context, source: Bitmap): LocalFaceAnalysis {
        check(OpenCVLoader.initLocal()) { "Не вдалося ініціалізувати OpenCV на цьому пристрої." }
        val yuNetFile = FaceModelManager.yunetFile(context)
        val arcFaceFile = FaceModelManager.arcFaceFile(context)
        check(yuNetFile.isFile && arcFaceFile.isFile) {
            "Моделі YuNet / ArcFace ще не встановлені. Перевірте підготовку моделей."
        }
        ensureModelsLoaded(yuNetFile, arcFaceFile)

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
                val affine = Mat()
                val blob = Mat()
                val output = Mat()
                try {
                    // YuNet emits right-eye, left-eye, nose, right-mouth, left-mouth.
                    // InsightFace's ArcFace template is left-eye, right-eye, nose, left-mouth, right-mouth.
                    val landmarks = arrayOf(
                        Point(faceBox.get(0, 6)[0], faceBox.get(0, 7)[0]),
                        Point(faceBox.get(0, 4)[0], faceBox.get(0, 5)[0]),
                        Point(faceBox.get(0, 8)[0], faceBox.get(0, 9)[0]),
                        Point(faceBox.get(0, 12)[0], faceBox.get(0, 13)[0]),
                        Point(faceBox.get(0, 10)[0], faceBox.get(0, 11)[0])
                    )
                    affine.put(0, 0, estimateArcFaceTransform(landmarks))
                    Imgproc.warpAffine(bgr, aligned, affine, Size(112.0, 112.0))

                    // InsightFace ArcFaceONNX: blobFromImage(..., 1/127.5, mean=127.5, swapRB=true).
                    blob.release()
                    val input = Dnn.blobFromImage(
                        aligned,
                        1.0 / 127.5,
                        Size(112.0, 112.0),
                        Scalar(127.5, 127.5, 127.5),
                        true,
                        false
                    )
                    input.copyTo(blob)
                    input.release()
                    activeRecognizer.setInput(blob)
                    activeRecognizer.forward(output)

                    val embedding = FloatArray(output.total().toInt())
                    val copied = output.get(0, 0, embedding)
                    check(copied == embedding.size && embedding.isNotEmpty()) {
                        "ArcFace не повернув коректний вектор ознак."
                    }
                    normalizeEmbedding(embedding)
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
                    affine.release()
                    blob.release()
                    output.release()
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

    /**
     * Least-squares 2D similarity transform from five YuNet landmarks to the
     * canonical 112x112 ArcFace template. Returns OpenCV's 2x3 affine matrix.
     */
    internal fun estimateArcFaceTransform(source: Array<Point>): DoubleArray {
        require(source.size == 5) { "Для ArcFace alignment потрібні рівно 5 орієнтирів." }
        val srcX = source.map { it.x }
        val srcY = source.map { it.y }
        val dstX = arcFaceTemplate.map { it.x }
        val dstY = arcFaceTemplate.map { it.y }
        val meanX = srcX.average()
        val meanY = srcY.average()
        val meanU = dstX.average()
        val meanV = dstY.average()

        var denominator = 0.0
        var numeratorA = 0.0
        var numeratorB = 0.0
        for (i in 0 until 5) {
            val x = srcX[i] - meanX
            val y = srcY[i] - meanY
            val u = dstX[i] - meanU
            val v = dstY[i] - meanV
            denominator += x * x + y * y
            numeratorA += x * u + y * v
            numeratorB += x * v - y * u
        }
        require(denominator > 1e-9) { "Некоректні координати орієнтирів обличчя." }
        val a = numeratorA / denominator
        val b = numeratorB / denominator
        val tx = meanU - a * meanX + b * meanY
        val ty = meanV - b * meanX - a * meanY
        return doubleArrayOf(a, -b, tx, b, a, ty)
    }

    private fun normalizeEmbedding(embedding: FloatArray) {
        var normSquared = 0.0
        for (value in embedding) {
            require(value.isFinite()) { "ArcFace повернув некоректні числові значення." }
            normSquared += value * value
        }
        require(normSquared > 1e-12) { "ArcFace повернув нульовий вектор ознак." }
        val norm = sqrt(normSquared).toFloat()
        for (i in embedding.indices) embedding[i] /= norm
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

    private fun ensureModelsLoaded(yuNetFile: File, arcFaceFile: File) {
        if (loadedYuNetPath == yuNetFile.absolutePath && loadedArcFacePath == arcFaceFile.absolutePath &&
            detector != null && recognizer != null
        ) return

        val newDetector = FaceDetectorYN.create(
            yuNetFile.absolutePath,
            "",
            Size(320.0, 320.0),
            0.85f,
            0.3f,
            5000
        )
        val newRecognizer = Dnn.readNetFromONNX(arcFaceFile.absolutePath)
        check(!newRecognizer.empty()) { "Не вдалося завантажити ONNX-модель ArcFace MobileFaceNet." }
        newRecognizer.setPreferableBackend(Dnn.DNN_BACKEND_OPENCV)
        newRecognizer.setPreferableTarget(Dnn.DNN_TARGET_CPU)

        detector = newDetector
        recognizer = newRecognizer
        loadedYuNetPath = yuNetFile.absolutePath
        loadedArcFacePath = arcFaceFile.absolutePath
    }
}
