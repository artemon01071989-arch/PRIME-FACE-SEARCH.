package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CalibrationConfigTest {
    @Test
    fun defaultsMatchCurrentProductionPipeline() {
        val config = CalibrationConfig()
        assertEquals(0.50f, config.retinaConfidenceThreshold, 0.0001f)
        assertEquals(0.50f, config.similarityThreshold, 0.0001f)
        assertEquals("RGB", config.arcFaceColorSpace)
        assertEquals(127.5f, config.arcFaceNormalizationDivisor, 0.0001f)
        assertEquals("AUTO", config.executionProvider)
        assertEquals(0.40f, config.nmsThreshold, 0.0001f)
        assertEquals(5000, config.preNmsTopK)
        assertEquals(100, config.maxFaces)
        config.validate()
    }

    @Test
    fun jsonRoundTripPreservesEverySetting() {
        val original = CalibrationConfig(
            retinaConfidenceThreshold = 0.32f,
            similarityThreshold = 0.61f,
            arcFaceColorSpace = "BGR",
            arcFaceNormalizationDivisor = 128.0f,
            executionProvider = "CPU",
            nmsThreshold = 0.35f,
            preNmsTopK = 4200,
            maxFaces = 75
        )
        val restored = CalibrationConfig.fromJson(original.toJson())
        assertEquals(original, restored)
    }

    @Test
    fun defaultEmbeddingProfileKeepsOriginalModelFingerprint() {
        assertEquals(FaceModelManager.getArcFaceSha256(), CalibrationConfig().embeddingProfileId())
    }

    @Test
    fun similarityThresholdDoesNotInvalidateExistingEmbeddings() {
        val changedDecisionThreshold = CalibrationConfig(similarityThreshold = 0.72f)
        assertEquals(CalibrationConfig().embeddingProfileId(), changedDecisionThreshold.embeddingProfileId())
    }

    @Test
    fun preprocessingChangeCreatesDifferentEmbeddingProfile() {
        val changedPreprocessing = CalibrationConfig(arcFaceColorSpace = "BGR")
        assertEquals(false, CalibrationConfig().embeddingProfileId() == changedPreprocessing.embeddingProfileId())
    }

    @Test
    fun rejectsUnsupportedAlignmentMode() {
        val invalid = CalibrationConfig(alignmentMode = "ALTERNATE")
        assertThrows(IllegalArgumentException::class.java) { invalid.validate() }
    }

    @Test
    fun rejectsOutOfRangeDetectorThreshold() {
        val invalid = CalibrationConfig(retinaConfidenceThreshold = 1.5f)
        assertThrows(IllegalArgumentException::class.java) { invalid.validate() }
    }

    @Test
    fun rejectsUnknownExecutionProvider() {
        val invalid = CalibrationConfig(executionProvider = "GPU")
        assertThrows(IllegalArgumentException::class.java) { invalid.validate() }
    }
}
