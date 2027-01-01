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
    val embedding: FloatArray,
    val modelSha256: String = FaceModelManager.getArcFaceSha256()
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
    @Volatile private var activeConfig: CalibrationConfig? = null

    /**
     * Serialize inference and pipeline replacement. A changed calibration config closes the
     * previous ONNX sessions and creates sessions with the newly selected runtime parameters.
     */
    @Synchronized
    fun analyze(
        context: Context,
        source: Bitmap,
        config: CalibrationConfig = CalibrationConfig.load(context)
    ): LocalFaceAnalysis {
        config.validate()
        if (pipeline == null || activeConfig != config) {
            pipeline?.close()
            pipeline = FacePipeline.create(context.applicationContext, config)
            activeConfig = config
        }
        return checkNotNull(pipeline).process(source)
    }

    @Synchronized
    fun resetPipeline() {
        pipeline?.close()
        pipeline = null
        activeConfig = null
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
