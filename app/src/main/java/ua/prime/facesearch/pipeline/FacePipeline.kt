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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class FacePoint(val x: Double, val y: Double)
data class ScrfdDetection(
    val x1: Float, val y1: Float, val x2: Float, val y2: Float,
    val confidence: Float,
    val landmarks: List<FacePoint>
)

/** On-device SCRFD-10G detection -> five-point alignment -> AdaFace IR-50 embedding. */
class FacePipeline private constructor(
    private val detector: ScrfdFaceDetector,
    private val recognizer: AdaFaceRecognizer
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
            val embedding = recognizer.embed(source, detection.landmarks)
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

    /**
     * Execute real SCRFD and AdaFace inference before the UI reports models as ready.
     * Session creation alone does not prove that NNAPI/CPU can execute the graph.
     */
    fun verifyInference() {
        val probe = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
        try {
            // Keep detector and recognizer failures distinct in the on-device diagnostic.
            try {
                // Exercises SCRFD tensor creation, inference, named outputs and output shapes.
                detector.detect(probe)
            } catch (error: Exception) {
                throw IllegalStateException(
                    "Етап SCRFD-10G (створення сесії / інференс / форми виходів): " +
                        (error.message ?: error.javaClass.simpleName),
                    error
                )
            }

            // Exercises alignment, AdaFace tensor creation, inference and 512-D output.
            val referenceLandmarks = listOf(
                FacePoint(38.2946, 51.6963),
                FacePoint(73.5318, 51.5014),
                FacePoint(56.0252, 71.7366),
                FacePoint(41.5493, 92.3655),
                FacePoint(70.7299, 92.2041)
            )
            try {
                val embedding = recognizer.embed(probe, referenceLandmarks)
                check(embedding.size == 512 && embedding.all { it.isFinite() }) {
                    "Очікується 512 скінченних ознак AdaFace IR-50."
                }
            } catch (error: Exception) {
                throw IllegalStateException(
                    "Етап AdaFace IR-50 (вирівнювання / інференс / embedding): " +
                        (error.message ?: error.javaClass.simpleName),
                    error
                )
            }
        } finally {
            probe.recycle()
        }
    }

    companion object {
        fun create(context: android.content.Context): FacePipeline {
            val detectorFile = FaceModelManager.detectorFile(context)
            val recognizerFile = FaceModelManager.recognizerFile(context)
            check(detectorFile.isFile && recognizerFile.isFile) {
                "Моделі SCRFD-10G / AdaFace IR-50 не встановлені. Спочатку встановіть моделі."
            }
            val env = OrtEnvironment.getEnvironment()
            val detector = ScrfdFaceDetector(env, detectorFile)
            return try {
                FacePipeline(detector, AdaFaceRecognizer(env, recognizerFile))
            } catch (error: Exception) {
                detector.close()
                throw error
            }
        }

        internal fun estimateAlignment(source: List<FacePoint>): DoubleArray {
            require(source.size == 5) { "Для вирівнювання потрібні рівно 5 орієнтирів." }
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

internal data class ScrfdOutputNames(val score: String, val bbox: String, val kps: String)

/** Resolve named ONNX outputs safely: OrtSession.Result.get(name) returns Optional<OnnxValue>. */
private fun OrtSession.Result.tensor(name: String): OnnxTensor {
    val value = get(name).orElseThrow {
        IllegalStateException("ONNX Runtime не повернув очікуваний вихід '$name'.")
    }
    return value as? OnnxTensor
        ?: throw IllegalStateException("ONNX Runtime повернув вихід '$name' не у форматі OnnxTensor.")
}

/**
 * The bundled SCRFD-10G ONNX graph uses numeric output names. Map them
 * explicitly; never rely on Set/Map iteration order to infer tensor semantics.
 */
internal fun mapScrfdOutputNames(names: Collection<String>): Map<Int, ScrfdOutputNames> {
    val expected = setOf("448", "471", "494", "451", "474", "497", "454", "477", "500")
    require(names.size == 9 && names.toSet() == expected) {
        "SCRFD-10G очікує виходи 448/471/494, 451/474/497, 454/477/500; " +
            "отримано ${names.joinToString()}."
    }
    return mapOf(
        8 to ScrfdOutputNames(score = "448", bbox = "451", kps = "454"),
        16 to ScrfdOutputNames(score = "471", bbox = "474", kps = "477"),
        32 to ScrfdOutputNames(score = "494", bbox = "497", kps = "500")
    )
}

private class OrtSessionBundle(
    private val env: OrtEnvironment,
    private val model: File,
    initialSession: OrtSession,
    initialOptions: OrtSession.SessionOptions,
    initiallyUsingNnapi: Boolean
) : AutoCloseable {
    private var session = initialSession
    private var options = initialOptions
    private var usingNnapi = initiallyUsingNnapi

    val inputNames: Set<String> get() = session.inputNames
    val outputNames: Set<String> get() = session.outputNames

    @Synchronized
    fun run(inputs: Map<String, OnnxTensor>): OrtSession.Result {
        if (!usingNnapi) return session.run(inputs)
        try {
            return session.run(inputs)
        } catch (nnapiError: Exception) {
            // Some devices create an NNAPI session successfully but fail only
            // when the first inference is executed. Retry once on CPU.
            try {
                session.close()
            } finally {
                options.close()
            }
            val cpuOptions = OrtSession.SessionOptions()
            var cpuSession: OrtSession? = null
            try {
                cpuOptions.setIntraOpNumThreads(2)
                cpuSession = env.createSession(model.absolutePath, cpuOptions)
                val result = cpuSession.run(inputs)
                session = cpuSession
                options = cpuOptions
                usingNnapi = false
                return result
            } catch (cpuError: Exception) {
                try {
                    cpuSession?.close()
                } finally {
                    cpuOptions.close()
                }
                cpuError.addSuppressed(nnapiError)
                throw IllegalStateException("ONNX inference failed on NNAPI and CPU fallback.", cpuError)
            }
        }
    }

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
        val nnapiSession = env.createSession(model.absolutePath, nnapiOptions)
        return OrtSessionBundle(env, model, nnapiSession, nnapiOptions, true)
    } catch (nnapiError: Exception) {
        nnapiOptions.close()
        val cpuOptions = OrtSession.SessionOptions()
        try {
            cpuOptions.setIntraOpNumThreads(2)
            val cpuSession = env.createSession(model.absolutePath, cpuOptions)
            return OrtSessionBundle(env, model, cpuSession, cpuOptions, false)
        } catch (cpuError: Exception) {
            cpuOptions.close()
            cpuError.addSuppressed(nnapiError)
            throw IllegalStateException("Не вдалося запустити ONNX-модель на NNAPI або CPU.", cpuError)
        }
    }
}

private class ScrfdFaceDetector(private val env: OrtEnvironment, model: File) : AutoCloseable {
    private val bundle = createMobileSession(env, model)
    private val session = bundle
    private val inputName = bundle.inputNames.first()
    private val outputNames = bundle.outputNames.toList()
    private val inputSize = 640
    private val strides = intArrayOf(8, 16, 32)
    private val anchorsPerCell = 2
    private val confidenceThreshold = 0.50f
    private val nmsThreshold = 0.40f

    // Bind numeric graph-output names explicitly; output Set order is irrelevant.
    private val outputNameByStride: Map<Int, ScrfdOutputNames> =
        mapScrfdOutputNames(outputNames)

    init {
        check(outputNames.size == 9) {
            "SCRFD-10G має повертати 9 виходів (score/bbox/kps × stride 8/16/32); " +
                "отримано ${outputNames.size}: ${outputNames.joinToString()}."
        }
    }

    override fun close() = bundle.close()

    fun detect(bitmap: Bitmap): List<ScrfdDetection> {
        // Match the reference SCRFD preprocessing: preserve aspect ratio, truncate
        // the resized dimensions, then derive the inverse scale from resized height.
        val imageRatio = bitmap.height.toDouble() / bitmap.width.toDouble()
        val modelRatio = 1.0
        val resizedWidth: Int
        val resizedHeight: Int
        if (imageRatio > modelRatio) {
            resizedHeight = inputSize
            resizedWidth = (resizedHeight / imageRatio).toInt().coerceIn(1, inputSize)
        } else {
            resizedWidth = inputSize
            resizedHeight = (resizedWidth * imageRatio).toInt().coerceIn(1, inputSize)
        }
        val scale = resizedHeight.toDouble() / bitmap.height.toDouble()
        val resized = Bitmap.createScaledBitmap(bitmap, resizedWidth, resizedHeight, true)
        val padded = Bitmap.createBitmap(inputSize, inputSize, Bitmap.Config.ARGB_8888)
        try {
            Canvas(padded).drawBitmap(resized, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
            val pixels = IntArray(inputSize * inputSize)
            padded.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
            val plane = inputSize * inputSize
            val input = FloatArray(plane * 3)
            for (i in pixels.indices) {
                val color = pixels[i]
                val red = (color shr 16) and 0xff
                val green = (color shr 8) and 0xff
                val blue = color and 0xff
                input[i] = (red - 127.5f) / 128f
                input[plane + i] = (green - 127.5f) / 128f
                input[plane * 2 + i] = (blue - 127.5f) / 128f
            }
            val direct = ByteBuffer.allocateDirect(input.size * 4).order(ByteOrder.nativeOrder())
            val buffer = direct.asFloatBuffer()
            buffer.put(input)
            buffer.rewind()
            val tensor = OnnxTensor.createTensor(env, buffer, longArrayOf(1, 3, 640, 640))
            try {
                session.run(mapOf(inputName to tensor)).use { result ->
                    val candidates = ArrayList<ScrfdDetection>()
                    for (stride in strides) {
                        val featureWidth = inputSize / stride
                        val featureHeight = inputSize / stride
                        val count = featureWidth * featureHeight * anchorsPerCell
                        // Resolve tensors by their ONNX names. Set iteration order is not
                        // a safe contract for mapping outputs to SCRFD feature strides.
                        val outputNames = outputNameByStride[stride]
                            ?: error("SCRFD-10G: відсутнє зіставлення виходів для stride=$stride.")
                        val scores = readOutput(result.tensor(outputNames.score))
                        val boxes = readOutput(result.tensor(outputNames.bbox))
                        val keypoints = readOutput(result.tensor(outputNames.kps))
                        check(scores.size == count && boxes.size == count * 4 && keypoints.size == count * 10) {
                            "SCRFD-10G: неправильні розміри виходів stride=$stride: " +
                                "score=${scores.size} (очікується $count), " +
                                "bbox=${boxes.size} (очікується ${count * 4}), " +
                                "kps=${keypoints.size} (очікується ${count * 10}); " +
                                "імена: score=${outputNames.score}, bbox=${outputNames.bbox}, kps=${outputNames.kps}."
                        }
                        for (i in 0 until count) {
                            val score = scores[i]
                            if (!score.isFinite() || score < confidenceThreshold) continue
                            val cell = i / anchorsPerCell
                            val centerX = (cell % featureWidth) * stride.toFloat()
                            val centerY = (cell / featureWidth) * stride.toFloat()
                            val base = i * 4
                            val x1 = (((centerX - boxes[base] * stride).toDouble() / scale).toFloat()).coerceIn(0f, bitmap.width.toFloat())
                            val y1 = (((centerY - boxes[base + 1] * stride).toDouble() / scale).toFloat()).coerceIn(0f, bitmap.height.toFloat())
                            val x2 = (((centerX + boxes[base + 2] * stride).toDouble() / scale).toFloat()).coerceIn(0f, bitmap.width.toFloat())
                            val y2 = (((centerY + boxes[base + 3] * stride).toDouble() / scale).toFloat()).coerceIn(0f, bitmap.height.toFloat())
                            if (x2 <= x1 || y2 <= y1) continue
                            val points = ArrayList<FacePoint>(5)
                            for (p in 0 until 5) {
                                points += FacePoint(
                                    ((centerX + keypoints[i * 10 + p * 2] * stride).toDouble() / scale)
                                        .coerceIn(0.0, bitmap.width.toDouble()),
                                    ((centerY + keypoints[i * 10 + p * 2 + 1] * stride).toDouble() / scale)
                                        .coerceIn(0.0, bitmap.height.toDouble())
                                )
                            }
                            candidates += ScrfdDetection(x1, y1, x2, y2, score, points)
                        }
                    }
                    return nonMaximumSuppression(candidates).take(100)
                }
            } finally {
                tensor.close()
            }
        } finally {
            if (resized !== bitmap) resized.recycle()
            padded.recycle()
        }
    }

    private fun readOutput(tensor: OnnxTensor): FloatArray {
        val buffer = tensor.floatBuffer ?: error("SCRFD-10G повернув вихід не у форматі float.")
        return FloatArray(buffer.remaining()).also { buffer.get(it) }
    }

    private fun nonMaximumSuppression(input: List<ScrfdDetection>): List<ScrfdDetection> {
        val sorted = input.sortedByDescending { it.confidence }.take(5000)
        val kept = ArrayList<ScrfdDetection>()
        for (candidate in sorted) {
            if (kept.none { intersectionOverUnion(it, candidate) > nmsThreshold }) kept += candidate
        }
        return kept
    }

    private fun intersectionOverUnion(a: ScrfdDetection, b: ScrfdDetection): Float {
        val x1 = max(a.x1, b.x1)
        val y1 = max(a.y1, b.y1)
        val x2 = min(a.x2, b.x2)
        val y2 = min(a.y2, b.y2)
        // SCRFD reference NMS uses inclusive pixel extents (+1) for both
        // intersection and box areas.
        val intersection = max(0f, x2 - x1 + 1f) * max(0f, y2 - y1 + 1f)
        val areaA = (a.x2 - a.x1 + 1f) * (a.y2 - a.y1 + 1f)
        val areaB = (b.x2 - b.x1 + 1f) * (b.y2 - b.y1 + 1f)
        return intersection / (areaA + areaB - intersection).coerceAtLeast(1e-6f)
    }
}

private class AdaFaceRecognizer(private val env: OrtEnvironment, model: File) : AutoCloseable {
    private val bundle = createMobileSession(env, model)
    private val session = bundle
    private val inputName = bundle.inputNames.first()
    private val outputNames = bundle.outputNames.toList()

    init {
        check(outputNames.size == 1) {
            "AdaFace IR-50 ONNX має повертати один embedding-вихід; отримано ${outputNames.size}."
        }
    }

    override fun close() = bundle.close()

    fun embed(source: Bitmap, landmarks: List<FacePoint>): FloatArray {
        val aligned = align(source, landmarks)
        try {
            val pixels = IntArray(112 * 112)
            aligned.getPixels(pixels, 0, 112, 0, 0, 112, 112)
            val plane = 112 * 112
            val input = FloatArray(plane * 3)
            for (i in pixels.indices) {
                val color = pixels[i]
                val red = (color shr 16) and 0xff
                val green = (color shr 8) and 0xff
                val blue = color and 0xff
                // AdaFace reference implementation expects BGR channel order.
                input[i] = (blue - 127.5f) / 127.5f
                input[plane + i] = (green - 127.5f) / 127.5f
                input[plane * 2 + i] = (red - 127.5f) / 127.5f
            }
            val direct = ByteBuffer.allocateDirect(input.size * 4).order(ByteOrder.nativeOrder())
            val buffer = direct.asFloatBuffer()
            buffer.put(input)
            buffer.rewind()
            val tensor = OnnxTensor.createTensor(env, buffer, longArrayOf(1, 3, 112, 112))
            try {
                session.run(mapOf(inputName to tensor)).use { result ->
                    val output = result.tensor(outputNames.single())
                    val values = output.floatBuffer ?: error("AdaFace повернув нечисловий вихід.")
                    val embedding = FloatArray(values.remaining())
                    values.get(embedding)
                    check(embedding.size == 512) {
                        "AdaFace IR-50 має повертати 512 ознак; отримано ${embedding.size}."
                    }
                    var normSquared = 0.0
                    for (value in embedding) {
                        require(value.isFinite()) { "AdaFace повернув некоректні числові значення." }
                        normSquared += value * value
                    }
                    check(normSquared > 1e-12) { "AdaFace повернув нульовий вектор ознак." }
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
