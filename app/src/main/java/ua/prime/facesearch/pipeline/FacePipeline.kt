package ua.prime.facesearch.pipeline

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import ua.prime.facesearch.FaceModelManager
import ua.prime.facesearch.LocalFaceAnalysis
import ua.prime.facesearch.LocalFaceMatch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class FacePoint(val x: Double, val y: Double)
data class RetinaFaceDetection(
    val x1: Float, val y1: Float, val x2: Float, val y2: Float,
    val confidence: Float,
    val landmarks: List<FacePoint>
)

/** One on-device inference pipeline: RetinaFace detection -> 5-point alignment -> ArcFace embedding. */
class FacePipeline private constructor(
    private val detector: RetinaFaceDetector,
    private val recognizer: ArcFaceRecognizer
) : AutoCloseable {
    override fun close() {
        try {
            recognizer.close()
        } finally {
            detector.close()
        }
    }

    fun process(source: Bitmap): LocalFaceAnalysis {
        require(source.width > 0 && source.height > 0) { "Порожнє зображення." }
        val detections = detector.detect(source)
        val faces = detections.mapIndexed { index, detection ->
            // This RetinaFace export follows the upstream label order:
            // left eye, right eye, nose, left mouth corner, right mouth corner.
            val ordered = detection.landmarks
            val embedding = recognizer.embed(source, ordered)
            LocalFaceMatch(
                index = index + 1,
                x = detection.x1,
                y = detection.y1,
                width = detection.x2 - detection.x1,
                height = detection.y2 - detection.y1,
                confidence = detection.confidence,
                embedding = embedding
            )
        }
        return LocalFaceAnalysis(source.width, source.height, faces)
    }

    companion object {
        fun create(context: android.content.Context): FacePipeline {
            val detectorFile = FaceModelManager.retinaFaceFile(context)
            val recognizerFile = FaceModelManager.arcFaceFile(context)
            check(detectorFile.isFile && recognizerFile.isFile) {
                "Моделі RetinaFace / ArcFace не встановлені. Спочатку підготуйте моделі."
            }
            val env = OrtEnvironment.getEnvironment()
            val detector = RetinaFaceDetector(env, detectorFile)
            return try {
                FacePipeline(detector, ArcFaceRecognizer(env, recognizerFile))
            } catch (error: Exception) {
                detector.close()
                throw error
            }
        }

        internal fun estimateAlignment(source: List<FacePoint>): DoubleArray {
            require(source.size == 5) { "Для ArcFace alignment потрібні рівно 5 орієнтирів." }
            val target = listOf(
                FacePoint(38.2946, 51.6963),
                FacePoint(73.5318, 51.5014),
                FacePoint(56.0252, 71.7366),
                FacePoint(41.5493, 92.3655),
                FacePoint(70.7299, 92.2041)
            )
            val meanX = source.map { it.x }.average()
            val meanY = source.map { it.y }.average()
            val meanU = target.map { it.x }.average()
            val meanV = target.map { it.y }.average()
            var denominator = 0.0
            var numeratorA = 0.0
            var numeratorB = 0.0
            for (i in 0 until 5) {
                val x = source[i].x - meanX
                val y = source[i].y - meanY
                val u = target[i].x - meanU
                val v = target[i].y - meanV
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
    }
}

/**
 * Detection-only RetinaFace entry point for classifying public image candidates.
 * It deliberately does not instantiate ArcFace and never creates identity embeddings.
 */
object RetinaFacePresenceDetector {
    @Volatile private var detector: RetinaFaceDetector? = null

    @Synchronized
    fun countFaces(context: android.content.Context, bitmap: Bitmap): Int {
        val active = detector ?: run {
            val model = FaceModelManager.retinaFaceFile(context.applicationContext)
            check(model.isFile) { "Модель RetinaFace не встановлена." }
            RetinaFaceDetector(OrtEnvironment.getEnvironment(), model).also { detector = it }
        }
        return active.detect(bitmap).size
    }
}
 
private class OrtSessionBundle(
    val session: OrtSession,
    private val options: OrtSession.SessionOptions
) : AutoCloseable {
    override fun close() {
        try {
            session.close()
        } finally {
            options.close()
        }
    }
}

private fun createMobileSession(env: OrtEnvironment, model: File): OrtSessionBundle {
    val nnapiOptions = OrtSession.SessionOptions()
    try {
        nnapiOptions.setIntraOpNumThreads(2)
        nnapiOptions.addNnapi()
        // SessionOptions must remain alive until the associated session is closed.
        return OrtSessionBundle(env.createSession(model.absolutePath, nnapiOptions), nnapiOptions)
    } catch (nnapiError: Exception) {
        nnapiOptions.close()
        val cpuOptions = OrtSession.SessionOptions()
        try {
            cpuOptions.setIntraOpNumThreads(2)
            return OrtSessionBundle(env.createSession(model.absolutePath, cpuOptions), cpuOptions)
        } catch (cpuError: Exception) {
            cpuOptions.close()
            cpuError.addSuppressed(nnapiError)
            throw IllegalStateException("Не вдалося запустити ONNX-модель на NNAPI або CPU.", cpuError)
        }
    }
}

private class RetinaFaceDetector(private val env: OrtEnvironment, model: File) : AutoCloseable {
    private val modelSession = createMobileSession(env, model)
    private val session = modelSession.session
    private val inputName = session.inputNames.first()
    private val inputSize = 640
    private val anchors = generateAnchors()
    // Match the upstream yakhyo RetinaFace ONNX inference default. A 0.50 detector cutoff
    // was suppressing lower-confidence face proposals before ArcFace could compare them.
    // ArcFace's independent biometric similarity cutoff remains 0.50 in OnlineFaceMatcher.
    private val confidenceThreshold = 0.02f
    private val nmsThreshold = 0.40f

    override fun close() = modelSession.close()

    fun detect(bitmap: Bitmap): List<RetinaFaceDetection> {
        val scale = min(inputSize.toDouble() / bitmap.width, inputSize.toDouble() / bitmap.height)
        val resizedWidth = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val resizedHeight = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val scaleX = resizedWidth.toDouble() / bitmap.width
        val scaleY = resizedHeight.toDouble() / bitmap.height
        val resized = if (resizedWidth != bitmap.width || resizedHeight != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, resizedWidth, resizedHeight, true)
        } else bitmap
        try {
            val pixels = IntArray(resizedWidth * resizedHeight)
            resized.getPixels(pixels, 0, resizedWidth, 0, 0, resizedWidth, resizedHeight)
            val input = FloatArray(3 * inputSize * inputSize)
            val plane = inputSize * inputSize
            // The upstream preprocessing subtracts BGR means after zero-padding.
            for (i in 0 until plane) {
                input[i] = -104f
                input[plane + i] = -117f
                input[2 * plane + i] = -123f
            }
            for (y in 0 until resizedHeight) {
                for (x in 0 until resizedWidth) {
                    val color = pixels[y * resizedWidth + x]
                    val offset = y * inputSize + x
                    val red = (color shr 16) and 0xff
                    val green = (color shr 8) and 0xff
                    val blue = color and 0xff
                    input[offset] = blue - 104f
                    input[plane + offset] = green - 117f
                    input[2 * plane + offset] = red - 123f
                }
            }
            val direct = ByteBuffer.allocateDirect(input.size * 4).order(ByteOrder.nativeOrder())
            val floatBuffer = direct.asFloatBuffer()
            floatBuffer.put(input)
            floatBuffer.rewind()
            val tensor = OnnxTensor.createTensor(env, floatBuffer, longArrayOf(1, 3, 640, 640))
            try {
                session.run(mapOf(inputName to tensor)).use { result ->
                    val locations = readOutput(result.get(0) as OnnxTensor)
                    val scores = readOutput(result.get(1) as OnnxTensor)
                    val landmarkValues = readOutput(result.get(2) as OnnxTensor)
                    check(locations.size == anchors.size * 4 &&
                        scores.size == anchors.size * 2 &&
                        landmarkValues.size == anchors.size * 10) {
                        "Невідповідна форма виходів RetinaFace ONNX."
                    }
                    val candidates = ArrayList<RetinaFaceDetection>()
                    for (i in anchors.indices) {
                        val confidence = scores[i * 2 + 1]
                        if (!confidence.isFinite() || confidence < confidenceThreshold) continue
                        val prior = anchors[i]
                        val base = i * 4
                        val centerX = prior[0] + locations[base] * 0.1f * prior[2]
                        val centerY = prior[1] + locations[base + 1] * 0.1f * prior[3]
                        val width = prior[2] * exp(locations[base + 2] * 0.2f)
                        val height = prior[3] * exp(locations[base + 3] * 0.2f)
                        val x1 = ((centerX - width / 2f) * inputSize / scaleX).toFloat().coerceIn(0f, bitmap.width.toFloat())
                        val y1 = ((centerY - height / 2f) * inputSize / scaleY).toFloat().coerceIn(0f, bitmap.height.toFloat())
                        val x2 = ((centerX + width / 2f) * inputSize / scaleX).toFloat().coerceIn(0f, bitmap.width.toFloat())
                        val y2 = ((centerY + height / 2f) * inputSize / scaleY).toFloat().coerceIn(0f, bitmap.height.toFloat())
                        if (x2 <= x1 || y2 <= y1) continue
                        val points = ArrayList<FacePoint>(5)
                        for (p in 0 until 5) {
                            val px = prior[0] + landmarkValues[i * 10 + p * 2] * 0.1f * prior[2]
                            val py = prior[1] + landmarkValues[i * 10 + p * 2 + 1] * 0.1f * prior[3]
                            points += FacePoint(
                                (px * inputSize / scaleX).coerceIn(0.0, bitmap.width.toDouble()),
                                (py * inputSize / scaleY).coerceIn(0.0, bitmap.height.toDouble())
                            )
                        }
                        candidates += RetinaFaceDetection(x1, y1, x2, y2, confidence, points)
                    }
                    return nonMaximumSuppression(candidates, nmsThreshold).take(100)
                }
            } finally {
                tensor.close()
            }
        } finally {
            if (resized !== bitmap) resized.recycle()
        }
    }

    private fun readOutput(tensor: OnnxTensor): FloatArray {
        val buffer = tensor.floatBuffer ?: error("RetinaFace повернув вихід не у форматі float.")
        return FloatArray(buffer.remaining()).also { buffer.get(it) }
    }

    private fun generateAnchors(): List<FloatArray> {
        val result = ArrayList<FloatArray>(16800)
        val steps = intArrayOf(8, 16, 32)
        val sizes = arrayOf(intArrayOf(16, 32), intArrayOf(64, 128), intArrayOf(256, 512))
        for (level in steps.indices) {
            val step = steps[level]
            val feature = (inputSize + step - 1) / step
            for (row in 0 until feature) {
                for (column in 0 until feature) {
                    for (size in sizes[level]) {
                        result += floatArrayOf(
                            (column + 0.5f) * step / inputSize,
                            (row + 0.5f) * step / inputSize,
                            size.toFloat() / inputSize,
                            size.toFloat() / inputSize
                        )
                    }
                }
            }
        }
        check(result.size == 16800) { "Некоректна кількість anchor boxes RetinaFace." }
        return result
    }

    private fun nonMaximumSuppression(
        detections: List<RetinaFaceDetection>,
        threshold: Float
    ): List<RetinaFaceDetection> {
        val sorted = detections.sortedByDescending { it.confidence }.take(5000)
        val kept = ArrayList<RetinaFaceDetection>()
        for (candidate in sorted) {
            if (kept.none { intersectionOverUnion(it, candidate) > threshold }) kept += candidate
        }
        return kept
    }

    private fun intersectionOverUnion(a: RetinaFaceDetection, b: RetinaFaceDetection): Float {
        val x1 = max(a.x1, b.x1)
        val y1 = max(a.y1, b.y1)
        val x2 = min(a.x2, b.x2)
        val y2 = min(a.y2, b.y2)
        val intersection = max(0f, x2 - x1) * max(0f, y2 - y1)
        val areaA = (a.x2 - a.x1) * (a.y2 - a.y1)
        val areaB = (b.x2 - b.x1) * (b.y2 - b.y1)
        return intersection / (areaA + areaB - intersection).coerceAtLeast(1e-6f)
    }
}

private class ArcFaceRecognizer(private val env: OrtEnvironment, model: File) : AutoCloseable {
    private val modelSession = createMobileSession(env, model)
    private val session = modelSession.session
    private val inputName = session.inputNames.first()

    override fun close() = modelSession.close()

    fun embed(source: Bitmap, landmarks: List<FacePoint>): FloatArray {
        val aligned = align(source, landmarks)
        try {
            val pixels = IntArray(112 * 112)
            aligned.getPixels(pixels, 0, 112, 0, 0, 112, 112)
            val input = FloatArray(3 * 112 * 112)
            val plane = 112 * 112
            for (i in pixels.indices) {
                val color = pixels[i]
                input[i] = (((color shr 16) and 0xff) - 127.5f) / 127.5f
                input[plane + i] = (((color shr 8) and 0xff) - 127.5f) / 127.5f
                input[2 * plane + i] = ((color and 0xff) - 127.5f) / 127.5f
            }
            val direct = ByteBuffer.allocateDirect(input.size * 4).order(ByteOrder.nativeOrder())
            val buffer = direct.asFloatBuffer()
            buffer.put(input)
            buffer.rewind()
            val tensor = OnnxTensor.createTensor(env, buffer, longArrayOf(1, 3, 112, 112))
            try {
                session.run(mapOf(inputName to tensor)).use { result ->
                    val output = result.get(0) as OnnxTensor
                    val valuesBuffer = output.floatBuffer ?: error("ArcFace повернув нечисловий вихід.")
                    val embedding = FloatArray(valuesBuffer.remaining())
                    valuesBuffer.get(embedding)
                    check(embedding.size == 512) {
                        "ArcFace MobileFaceNet має повертати 512 ознак; отримано ${embedding.size}."
                    }
                    var normSquared = 0.0
                    for (value in embedding) {
                        require(value.isFinite()) { "ArcFace повернув некоректні числові значення." }
                        normSquared += value * value
                    }
                    check(normSquared > 1e-12) { "ArcFace повернув нульовий вектор ознак." }
                    val norm = sqrt(normSquared).toFloat()
                    for (i in embedding.indices) embedding[i] /= norm
                    return embedding
                }
            } finally {
                tensor.close()
            }
        } finally {
            aligned.recycle()
        }
    }

    private fun align(source: Bitmap, points: List<FacePoint>): Bitmap {
        val transform = FacePipeline.estimateAlignment(points)
        val matrix = Matrix()
        matrix.setValues(floatArrayOf(
            transform[0].toFloat(), transform[1].toFloat(), transform[2].toFloat(),
            transform[3].toFloat(), transform[4].toFloat(), transform[5].toFloat(),
            0f, 0f, 1f
        ))
        val output = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
        Canvas(output).drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return output
    }
}
