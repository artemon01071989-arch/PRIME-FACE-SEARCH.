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

    /** Open both ONNX sessions before enabling face-search actions. */
    fun prepare(context: Context) {
        pipeline ?: synchronized(this) {
            pipeline ?: FacePipeline.create(context.applicationContext).also { pipeline = it }
        }
    }

    fun analyze(context: Context, source: Bitmap): LocalFaceAnalysis {
        val active = pipeline ?: synchronized(this) {
            pipeline ?: FacePipeline.create(context.applicationContext).also { pipeline = it }
        }
        return active.process(source)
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
