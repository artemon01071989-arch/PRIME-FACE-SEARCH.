package ua.prime.facesearch

data class WebFaceCandidate(
    val imageUrl: String,
    val pageUrl: String?,
    val matchType: String,
    val faceCount: Int,
    val similarity: Double
)
