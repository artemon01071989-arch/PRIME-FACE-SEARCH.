package ua.prime.facesearch

import java.net.URI

/**
 * Public photo discovery is deliberately separated from biometric analysis.
 *
 * This module only collects HTTPS image candidates and their source-page URLs
 * from the app's existing public search adapters. It does not download images,
 * detect/compare faces, infer identity, or claim that an image is licensed.
 */
enum class PhotoRightsStatus {
    /** The search adapter did not provide verifiable licence/permission metadata. */
    UNKNOWN
}

data class PublicPhotoCandidate(
    val imageUrl: String,
    val sourcePageUrl: String?,
    val title: String,
    val source: String,
    val rightsStatus: PhotoRightsStatus = PhotoRightsStatus.UNKNOWN
)

data class PublicPhotoSearchReport(
    val query: String,
    val candidates: List<PublicPhotoCandidate>,
    val sourceStatuses: List<SourceStatusUpdate>,
    val rejectedUnsafeResults: Int
)

object PublicPhotoSearch {
    /**
     * Searches supported public indexes for ordinary image results.
     *
     * Search coverage is limited to the configured providers and their indexes.
     * RightsStatus.UNKNOWN means users must open the source page and verify
     * permission/licensing before reuse. An image URL alone is not permission.
     */
    suspend fun search(query: String): PublicPhotoSearchReport {
        val normalizedQuery = query.trim()
        require(normalizedQuery.isNotEmpty()) { "Введіть запит для пошуку фотографій." }

        val (items, statuses) = SearchAggregator.search(normalizedQuery)
        var rejected = 0
        val candidates = items.asSequence()
            .filter { it.type == SearchResultType.PHOTO }
            .mapNotNull { item ->
                val imageUrl = safeHttpsUrl(item.url)
                if (imageUrl == null) {
                    rejected++
                    return@mapNotNull null
                }
                val pageUrl = item.snippet?.let(::safeHttpsUrl)
                PublicPhotoCandidate(
                    imageUrl = imageUrl,
                    sourcePageUrl = pageUrl,
                    title = item.title.ifBlank { "Без назви" },
                    source = item.source.ifBlank { "Невідоме джерело" }
                )
            }
            .distinctBy { it.imageUrl.lowercase().trimEnd('/') }
            .take(MAX_RESULTS)
            .toList()

        return PublicPhotoSearchReport(
            query = normalizedQuery,
            candidates = candidates,
            sourceStatuses = statuses,
            rejectedUnsafeResults = rejected
        )
    }

    internal fun safeHttpsUrl(raw: String): String? {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.host.isNullOrBlank() || uri.userInfo != null) return null
        if (uri.port !in listOf(-1, 443)) return null
        return uri.toASCIIString()
    }

    private const val MAX_RESULTS = 100
}
