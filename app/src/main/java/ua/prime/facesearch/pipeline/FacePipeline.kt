package ua.prime.facesearch.pipeline

import android.content.Context
import android.graphics.Bitmap
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ua.prime.facesearch.FaceModelManager
import ua.prime.facesearch.LocalFaceAnalysis
import ua.prime.facesearch.LocalFaceMatch
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class FacePoint(val x: Double, val y: Double)
data class ScrfdDetection(
    val x1: Float, val y1: Float, val x2: Float, val y2: Float,
    val confidence: Float,
    val landmarks: List<FacePoint>
)

/**
 * Local SCRFD-10G + AdaFace IR-50 inference.
 *
 * SCRFD follows yakhyo/adaface-onnx: 640x640, RGB, (pixel-127.5)/128,
 * three FPN strides (8/16/32), two anchors per cell and nine outputs.
 * AdaFace follows the same reference implementation: BGR aligned 112x112,
 * (pixel-127.5)/127.5 and an L2-normalized 512-dimensional embedding.
 */
class FacePipeline private constructor(
    private val environment: OrtEnvironment,
    private val detector: OrtSession,
    private val recognizer: OrtSession
) : AutoCloseable {

    private val detectorInput = detector.inputNames.first()
    private val detectorOutputs = detector.outputNames.toList()
    private val recognizerInput = recognizer.inputNames.first()
    private val recognizerOutput = recognizer.outputNames.first()

    fun process(source: Bitmap): LocalFaceAnalysis {
        require(source.width > 0 && source.height > 0) { "Зображення порожнє." }
        val scale = min(INPUT_SIZE.toFloat() / source.width, INPUT_SIZE.toFloat() / source.height)
        val resizedWidth = max(1, (source.width * scale).toInt())
        val resizedHeight = max(1, (source.height * scale).toInt())
        val resized = Bitmap.createScaledBitmap(source, resizedWidth, resizedHeight, true)
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        resized.getPixels(pixels, 0, resizedWidth, 0, 0, resizedWidth, resizedHeight)
        if (resized !== source) resized.recycle()

        val input = FloatArray(3 * INPUT_SIZE * INPUT_SIZE) { -127.5f / 128f }
        val plane = INPUT_SIZE * INPUT_SIZE
        for (y in 0 until resizedHeight) {
            for (x in 0 until resizedWidth) {
                val color = pixels[y * resizedWidth + x]
                val index = y * INPUT_SIZE + x
                input[index] = (((color shr 16) and 0xff) - 127.5f) / 128f
                input[plane + index] = (((color shr 8) and 0xff) - 127.5f) / 128f
                input[2 * plane + index] = ((color and 0xff) - 127.5f) / 128f
            }
        }

        val raw = runDetector(input)
        val detections = decodeDetections(raw, scale, source.width, source.height)
        val matches = detections.mapIndexedNotNull { index, detection ->
            val aligned = alignFace(source, detection.landmarks)
            try {
                val embedding = runRecognizer(aligned)
                LocalFaceMatch(
                    index = index,
                    x = detection.x1,
                    y = detection.y1,
                    width = detection.x2 - detection.x1,
                    height = detection.y2 - detection.y1,
                    confidence = detection.confidence,
                    embedding = embedding
                )
            } finally {
                aligned.recycle()
            }
        }
        return LocalFaceAnalysis(source.width, source.height, matches)
    }

    private fun runDetector(input: FloatArray): List<FloatArray> {
        val tensor = OnnxTensor.createTensor(
            environment, FloatBuffer.wrap(input), longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
        )
        tensor.use {
            detector.run(mapOf(detectorInput to tensor)).use { result ->
                return detectorOutputs.map { name ->
                    val output = result.get(name).orElseThrow { IllegalStateException("SCRFD output $name відсутній.") } as OnnxTensor
                    output.floatBuffer.let { buffer ->
                        val copy = FloatArray(buffer.remaining())
                        buffer.get(copy)
                        copy
                    }
                }
            }
        }
    }

    private fun decodeDetections(
        outputs: List<FloatArray>,
        scale: Float,
        imageWidth: Int,
        imageHeight: Int
    ): List<ScrfdDetection> {
        require(outputs.size == 9) { "Несумісна схема SCRFD: очікується 9 виходів, отримано ${outputs.size}." }
        val candidates = mutableListOf<ScrfdDetection>()
        val strides = intArrayOf(8, 16, 32)
        for (level in strides.indices) {
            val stride = strides[level]
            val gridHeight = INPUT_SIZE / stride
            val gridWidth = INPUT_SIZE / stride
            val count = gridHeight * gridWidth * ANCHORS
            val scores = outputs[level]
            val boxes = outputs[level + 3]
            val landmarks = outputs[level + 6]
            require(scores.size >= count && boxes.size >= count * 4 && landmarks.size >= count * 10) {
                "Некоректна форма виходів SCRFD для stride=$stride."
            }
            for (i in 0 until count) {
                val score = scores[i]
                if (!score.isFinite() || score < CONFIDENCE_THRESHOLD) continue
                val cell = i / ANCHORS
                val centerX = (cell % gridWidth) * stride.toFloat()
                val centerY = (cell / gridWidth) * stride.toFloat()
                val boxOffset = i * 4
                val x1 = (centerX - boxes[boxOffset] * stride) / scale
                val y1 = (centerY - boxes[boxOffset + 1] * stride) / scale
                val x2 = (centerX + boxes[boxOffset + 2] * stride) / scale
                val y2 = (centerY + boxes[boxOffset + 3] * stride) / scale
                if (x2 <= x1 || y2 <= y1) continue
                val points = ArrayList<FacePoint>(5)
                val kpOffset = i * 10
                for (point in 0 until 5) {
                    points += FacePoint(
                        ((centerX + landmarks[kpOffset + point * 2] * stride) / scale).toDouble(),
                        ((centerY + landmarks[kpOffset + point * 2 + 1] * stride) / scale).toDouble()
                    )
                }
                candidates += ScrfdDetection(
                    x1.coerceIn(0f, imageWidth.toFloat()),
                    y1.coerceIn(0f, imageHeight.toFloat()),
                    x2.coerceIn(0f, imageWidth.toFloat()),
                    y2.coerceIn(0f, imageHeight.toFloat()),
                    score,
                    points
                )
            }
        }
        return nonMaximumSuppression(candidates).take(MAX_FACES)
    }

    private fun nonMaximumSuppression(input: List<ScrfdDetection>): List<ScrfdDetection> {
        val sorted = input.sortedByDescending { it.confidence }
        val kept = mutableListOf<ScrfdDetection>()
        for (candidate in sorted) {
            if (kept.none { intersectionOverUnion(it, candidate) > NMS_THRESHOLD }) kept += candidate
        }
        return kept
    }

    private fun intersectionOverUnion(a: ScrfdDetection, b: ScrfdDetection): Float {
        val left = max(a.x1, b.x1)
        val top = max(a.y1, b.y1)
        val right = min(a.x2, b.x2)
        val bottom = min(a.y2, b.y2)
        val intersection = max(0f, right - left) * max(0f, bottom - top)
        val areaA = max(0f, a.x2 - a.x1) * max(0f, a.y2 - a.y1)
        val areaB = max(0f, b.x2 - b.x1) * max(0f, b.y2 - b.y1)
        return intersection / (areaA + areaB - intersection + 1e-6f)
    }

    private fun alignFace(source: Bitmap, landmarks: List<FacePoint>): Bitmap {
        require(landmarks.size == 5) { "SCRFD має повернути п'ять landmarks." }
        val transform = estimateAlignment(landmarks)
        val a = transform[0]
        val b = transform[1]
        val tx = transform[2]
        val d = transform[3]
        val e = transform[4]
        val ty = transform[5]
        val determinant = a * e - b * d
        require(kotlin.math.abs(determinant) > 1e-12) { "Неможливо вирівняти обличчя." }
        val output = Bitmap.createBitmap(FACE_SIZE, FACE_SIZE, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(FACE_SIZE * FACE_SIZE)
        for (y in 0 until FACE_SIZE) {
            for (x in 0 until FACE_SIZE) {
                val px = x - tx
                val py = y - ty
                val sx = (e * px - b * py) / determinant
                val sy = (-d * px + a * py) / determinant
                val ix = sx.toInt()
                val iy = sy.toInt()
                pixels[y * FACE_SIZE + x] =
                    if (ix in 0 until source.width && iy in 0 until source.height) source.getPixel(ix, iy)
                    else 0xff000000.toInt()
            }
        }
        output.setPixels(pixels, 0, FACE_SIZE, 0, 0, FACE_SIZE, FACE_SIZE)
        return output
    }

    private fun runRecognizer(face: Bitmap): FloatArray {
        val pixels = IntArray(FACE_SIZE * FACE_SIZE)
        face.getPixels(pixels, 0, FACE_SIZE, 0, 0, FACE_SIZE, FACE_SIZE)
        val plane = FACE_SIZE * FACE_SIZE
        val input = FloatArray(3 * plane)
        for (i in pixels.indices) {
            val color = pixels[i]
            // The reference AdaFace implementation keeps OpenCV's BGR channel order.
            input[i] = ((color and 0xff) - 127.5f) / 127.5f
            input[plane + i] = (((color shr 8) and 0xff) - 127.5f) / 127.5f
            input[2 * plane + i] = (((color shr 16) and 0xff) - 127.5f) / 127.5f
        }
        val tensor = OnnxTensor.createTensor(
            environment, FloatBuffer.wrap(input), longArrayOf(1, 3, FACE_SIZE.toLong(), FACE_SIZE.toLong())
        )
        tensor.use {
            recognizer.run(mapOf(recognizerInput to tensor)).use { result ->
                val output = result.get(recognizerOutput).orElseThrow { IllegalStateException("AdaFace output відсутній.") } as OnnxTensor
                val buffer = output.floatBuffer
                val embedding = FloatArray(buffer.remaining())
                buffer.get(embedding)
                require(embedding.size == 512) { "AdaFace має повернути 512 значень, отримано ${embedding.size}." }
                var norm = 0.0
                embedding.forEach { value -> norm += value * value }
                val length = sqrt(norm).toFloat()
                require(length > 0f && length.isFinite()) { "AdaFace повернула некоректний embedding." }
                return FloatArray(embedding.size) { embedding[it] / length }
            }
        }
    }

    override fun close() {
        recognizer.close()
        detector.close()
    }

    companion object {
        private const val INPUT_SIZE = 640
        private const val FACE_SIZE = 112
        private const val ANCHORS = 2
        private const val CONFIDENCE_THRESHOLD = 0.5f
        private const val NMS_THRESHOLD = 0.4f
        private const val MAX_FACES = 50

        fun create(context: Context): FacePipeline {
            val status = FaceModelManager.installBundledModels(context.applicationContext)
            check(status.ready) { status.error ?: "Моделі облич не готові." }
            val environment = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setInterOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            return try {
                val detector = environment.createSession(FaceModelManager.detectorFile(context).absolutePath, options)
                try {
                    val recognizer = environment.createSession(FaceModelManager.recognizerFile(context).absolutePath, options)
                    FacePipeline(environment, detector, recognizer)
                } catch (error: Throwable) {
                    detector.close()
                    throw error
                }
            } finally {
                options.close()
            }
        }

        /**
         * Least-squares 2D similarity transform mapping five source landmarks
         * to the canonical ArcFace 112x112 landmark template.
         */
        fun estimateAlignment(source: List<FacePoint>): DoubleArray {
            require(source.size == 5) { "Потрібно рівно п'ять landmarks." }
            val target = listOf(
                FacePoint(38.2946, 51.6963),
                FacePoint(73.5318, 51.5014),
                FacePoint(56.0252, 71.7366),
                FacePoint(41.5493, 92.3655),
                FacePoint(70.7299, 92.2041)
            )
            val mx = source.map { it.x }.average()
            val my = source.map { it.y }.average()
            val ux = target.map { it.x }.average()
            val uy = target.map { it.y }.average()
            var denominator = 0.0
            var real = 0.0
            var imaginary = 0.0
            for (i in source.indices) {
                val x = source[i].x - mx
                val y = source[i].y - my
                val u = target[i].x - ux
                val v = target[i].y - uy
                denominator += x * x + y * y
                real += x * u + y * v
                imaginary += x * v - y * u
            }
            require(denominator > 1e-12 && denominator.isFinite()) { "Landmarks вироджені." }
            val a = real / denominator
            val b = imaginary / denominator
            val tx = ux - a * mx + b * my
            val ty = uy - b * mx - a * my
            return doubleArrayOf(a, -b, tx, b, a, ty)
        }
    }
}
