package ua.prime.facesearch

import java.util.Date

/**
 * Type of a search result item.
 */
enum class SearchResultType { PHOTO, VIDEO, PAGE, PROFILE, UNKNOWN }

/**
 * Status of a single search source during a unified search.
 */
enum class SourceStatus { PENDING, SEARCHING, COMPLETED, ERROR, UNAVAILABLE }

/**
 * A single result returned by one search source.
 */
data class SearchResultItem(
    val url: String,
    val title: String,
    val source: String,
    val type: SearchResultType,
    val publishedDate: String? = null,
    val checkedAtMillis: Long = System.currentTimeMillis(),
    val snippet: String? = null,
    /** Direct image thumbnail URL, distinct from the page/landing URL opened by the user. */
    val thumbnailUrl: String? = null
)

/**
 * Status update for one search source.
 */
data class SourceStatusUpdate(
    val sourceName: String,
    val status: SourceStatus,
    val resultCount: Int = 0,
    val errorMessage: String? = null
)

/**
 * Aggregate search result after deduplication.
 */
data class AggregatedSearchResult(
    val items: List<SearchResultItem>,
    val sourceStatuses: List<SourceStatusUpdate>,
    val totalFound: Int,
    val duplicatesRemoved: Int
)
