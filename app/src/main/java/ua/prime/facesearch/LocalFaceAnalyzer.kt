package ua.prime.facesearch

import android.content.Context
import android.graphics.Bitmap
import ua.prime.facesearch.pipeline.FacePipeline
import ua.prime.facesearch.pipeline.FacePoint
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
 * Compatibility facade used by the UI and local search code.
 * All detection, alignment and embedding inference is performed by ONNX Runtime.
 */
object LocalFaceAnalyzer {
    @Volatile private var pipeline: FacePipeline? = null

    /**
     * Create sessions and run a real inference probe on both networks before
     * enabling search. ONNX session creation by itself can succeed even when
     * the first NNAPI inference later fails on a particular phone.
     */
    fun prepare(context: Context) {
        pipeline ?: synchronized(this) {
            pipeline ?: createVerifiedPipeline(context.applicationContext).also { pipeline = it }
        }
    }

    fun analyze(context: Context, source: Bitmap): LocalFaceAnalysis {
        val active = pipeline ?: synchronized(this) {
            pipeline ?: createVerifiedPipeline(context.applicationContext).also { pipeline = it }
        }
        return active.process(source)
    }

    private fun createVerifiedPipeline(context: Context): FacePipeline {
        val candidate = FacePipeline.create(context)
        try {
            candidate.verifyInference()
            return candidate
        } catch (error: Exception) {
            runCatching { candidate.close() }
            throw IllegalStateException(
                "Самоперевірка моделей не пройшла. SCRFD/AdaFace не готові до пошуку: " +
                    (error.message ?: error.javaClass.simpleName),
                error
            )
        } catch (error: Error) {
            runCatching { candidate.close() }
            throw error
        }
    }

    internal fun estimateArcFaceTransform(source: Array<FacePoint>): DoubleArray =
        FacePipeline.estimateAlignment(source.toList())

    fun cosineSimilarity(first: FloatArray, second: FloatArray): Double {
        require(first.isNotEmpty() && first.size == second.size) {
            "Вектори мають бути однакової ненульової довжини."
        }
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
}
