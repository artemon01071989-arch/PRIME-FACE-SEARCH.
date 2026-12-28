package ua.prime.facesearch.pipeline

// Оновлено для передачі координат landmarks
data class FacePoint(val x: Double, val y: Double)
data class ScrfdDetection(
    val x1: Float, val y1: Float, val x2: Float, val y2: Float,
    val confidence: Float,
    val landmarks: List<FacePoint>
)

// FacePipeline.kt logic remains mostly same but ScrfdDetection is now used in UI
