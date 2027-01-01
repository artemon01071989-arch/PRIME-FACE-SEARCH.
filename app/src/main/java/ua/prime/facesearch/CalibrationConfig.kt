package ua.prime.facesearch

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest

/**
 * User-adjustable inference settings. Defaults preserve the currently shipped pipeline.
 * Only validated values are persisted; model weights and embedding dimensions never change.
 */
data class CalibrationConfig(
    val retinaConfidenceThreshold: Float = 0.50f,
    val similarityThreshold: Float = 0.50f,
    val arcFaceColorSpace: String = "RGB",
    val arcFaceNormalizationDivisor: Float = 127.5f,
    val executionProvider: String = "AUTO",
    val nmsThreshold: Float = 0.40f,
    val preNmsTopK: Int = 5000,
    val maxFaces: Int = 100,
    val alignmentMode: String = "SIMILARITY_5_POINT"
) {
    fun validate(): CalibrationConfig {
        require(retinaConfidenceThreshold in 0.01f..0.99f) { "Поріг RetinaFace має бути 0.01–0.99." }
        require(similarityThreshold in -1.0f..1.0f) { "Поріг схожості має бути -1.0–1.0." }
        require(arcFaceColorSpace == "RGB" || arcFaceColorSpace == "BGR") { "Невідомий колірний простір ArcFace." }
        require(arcFaceNormalizationDivisor == 127.5f || arcFaceNormalizationDivisor == 128.0f) {
            "Підтримуються лише дільники нормалізації 127.5 або 128."
        }
        require(executionProvider == "AUTO" || executionProvider == "CPU") { "Невідомий execution provider." }
        require(nmsThreshold in 0.05f..0.95f) { "NMS threshold має бути 0.05–0.95." }
        require(preNmsTopK in 100..10000) { "Pre-NMS top-K має бути 100–10000." }
        require(maxFaces in 1..500) { "Максимум облич має бути 1–500." }
        require(alignmentMode == "SIMILARITY_5_POINT") {
            "Наразі реалізовано лише перевірене 5-точкове similarity-вирівнювання."
        }
        return this
    }

    /**
     * Fingerprint of settings that can change the produced embedding or selected face.
     * The shipped default profile intentionally retains the original model SHA so existing
     * default-profile indexes remain compatible. Similarity threshold is excluded.
     */
    fun embeddingProfileId(): String {
        val default = CalibrationConfig()
        val sameEmbeddingProfile =
            retinaConfidenceThreshold == default.retinaConfidenceThreshold &&
            arcFaceColorSpace == default.arcFaceColorSpace &&
            arcFaceNormalizationDivisor == default.arcFaceNormalizationDivisor &&
            executionProvider == default.executionProvider &&
            nmsThreshold == default.nmsThreshold &&
            preNmsTopK == default.preNmsTopK &&
            maxFaces == default.maxFaces &&
            alignmentMode == default.alignmentMode
        if (sameEmbeddingProfile) return FaceModelManager.getArcFaceSha256()
        val profile = listOf(
            FaceModelManager.getArcFaceSha256(),
            retinaConfidenceThreshold.toString(),
            arcFaceColorSpace,
            arcFaceNormalizationDivisor.toString(),
            executionProvider,
            nmsThreshold.toString(),
            preNmsTopK.toString(),
            maxFaces.toString(),
            alignmentMode
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(profile.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun toJson(): String = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("retinaConfidenceThreshold", retinaConfidenceThreshold.toDouble())
        put("similarityThreshold", similarityThreshold.toDouble())
        put("arcFaceColorSpace", arcFaceColorSpace)
        put("arcFaceNormalizationDivisor", arcFaceNormalizationDivisor.toDouble())
        put("executionProvider", executionProvider)
        put("nmsThreshold", nmsThreshold.toDouble())
        put("preNmsTopK", preNmsTopK)
        put("maxFaces", maxFaces)
        put("alignmentMode", alignmentMode)
    }.toString(2)

    companion object {
        const val SCHEMA_VERSION = 1
        private const val PREFS = "prime_calibration"
        private const val KEY_CONFIG = "config_json"

        fun fromJson(json: String): CalibrationConfig {
            val obj = JSONObject(json)
            require(obj.optInt("schemaVersion", -1) == SCHEMA_VERSION) {
                "Непідтримувана версія конфігурації калібрування."
            }
            return CalibrationConfig(
                retinaConfidenceThreshold = obj.getDouble("retinaConfidenceThreshold").toFloat(),
                similarityThreshold = obj.getDouble("similarityThreshold").toFloat(),
                arcFaceColorSpace = obj.getString("arcFaceColorSpace"),
                arcFaceNormalizationDivisor = obj.getDouble("arcFaceNormalizationDivisor").toFloat(),
                executionProvider = obj.getString("executionProvider"),
                nmsThreshold = obj.getDouble("nmsThreshold").toFloat(),
                preNmsTopK = obj.getInt("preNmsTopK"),
                maxFaces = obj.getInt("maxFaces"),
                alignmentMode = obj.getString("alignmentMode")
            ).validate()
        }

        fun load(context: Context): CalibrationConfig {
            val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_CONFIG, null) ?: return CalibrationConfig()
            return runCatching { fromJson(json) }.getOrDefault(CalibrationConfig())
        }

        fun save(context: Context, config: CalibrationConfig) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CONFIG, config.validate().toJson())
                .apply()
        }

        fun reset(context: Context): CalibrationConfig {
            val defaults = CalibrationConfig()
            save(context, defaults)
            return defaults
        }
    }
}
