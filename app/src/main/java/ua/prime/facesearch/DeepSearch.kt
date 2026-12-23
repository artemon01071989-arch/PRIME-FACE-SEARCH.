package ua.prime.facesearch

/**
 * Result type for deep web / archive sources.
 */
enum class DeepSourceType {
    COMMON_CRAWL,
    WAYBACK_MACHINE,
    GITHUB,
    GITLAB,
    HUGGING_FACE,
    KAGGLE,
    INTERNET_ARCHIVE,
    CENSYS,
    SHODAN,
    SITEMAP,
    DIRECT_LINK
}

/**
 * A deep search result.
 */
data class DeepSearchResult(
    val url: String,
    val title: String,
    val sourceName: String,
    val sourceType: DeepSourceType,
    val publishedDate: String? = null,
    val archivedCopy: String? = null,
    val indexedDate: String? = null,
    val fileType: String? = null,
    val isArchivedCopy: Boolean = false,
    val thumbnailUrl: String? = null
)

/**
 * Result status for a deep source.
 */
data class DeepSourceStatus(
    val sourceName: String,
    val status: SourceStatus,
    val resultCount: Int = 0,
    val errorMessage: String? = null,
    val requiresApiKey: Boolean = false
)

/**
 * Registry of deep web / archive search sources.
 * Each source either has a real API or is marked as a direct link.
 */
object DeepSearch {

    val sources: List<DeepSource> = listOf(
        DeepSource("Common Crawl CDX Index", DeepSourceType.COMMON_CRAWL,
            "https://index.commoncrawl.org/CC-MAIN-2025-05-index/",
            requiresApiKey = false),
        DeepSource("Wayback Machine CDX API", DeepSourceType.WAYBACK_MACHINE,
            "https://web.archive.org/cdx/search/cdx/",
            requiresApiKey = false),
        DeepSource("GitHub search", DeepSourceType.GITHUB,
            "https://api.github.com/search/",
            requiresApiKey = false),
        DeepSource("GitLab search", DeepSourceType.GITLAB,
            "https://gitlab.com/api/v4/search/",
            requiresApiKey = false),
        DeepSource("Hugging Face datasets", DeepSourceType.HUGGING_FACE,
            "https://huggingface.co/api/datasets",
            requiresApiKey = false),
        DeepSource("Kaggle datasets", DeepSourceType.KAGGLE,
            "https://www.kaggle.com/api/v1/datasets/list",
            requiresApiKey = false),
        DeepSource("Internet Archive", DeepSourceType.INTERNET_ARCHIVE,
            "https://archive.org/advancedsearch.php",
            requiresApiKey = false),
        DeepSource("Censys search", DeepSourceType.CENSYS,
            "https://search.censys.io/api/v2/",
            requiresApiKey = true),
        DeepSource("Shodan search", DeepSourceType.SHODAN,
            "https://api.shodan.io/",
            requiresApiKey = true),
        DeepSource("Sitemap parser", DeepSourceType.SITEMAP,
            "https://www.sitemaps.org/",
            requiresApiKey = false),
        DeepSource("Direct file links", DeepSourceType.DIRECT_LINK,
            "https://direct.links/",
            requiresApiKey = false)
    )

    /**
     * A deep web / archive search source definition.
     */
    data class DeepSource(
        val name: String,
        val type: DeepSourceType,
        val baseUrl: String,
        val requiresApiKey: Boolean
    )

    /**
     * Build a search URL for a deep source.
     * Real implementations would call the specific API; this returns the base URL
     * for direct-link sources and a query placeholder for APIs.
     */
    fun buildQueryUrl(source: DeepSource, query: String): String {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        return when (source.type) {
            DeepSourceType.COMMON_CRAWL -> "${source.baseUrl}?url=*&output=json&filter=statuscode:200&collapse=urlkey"
            DeepSourceType.WAYBACK_MACHINE -> "${source.baseUrl}?url=*&output=json&matchType=domain"
            DeepSourceType.GITHUB -> "https://api.github.com/search/code?q=$encoded"
            DeepSourceType.GITLAB -> "https://gitlab.com/api/v4/search?scope=blobs&search=$encoded"
            DeepSourceType.HUGGING_FACE -> "https://huggingface.co/api/datasets?search=$encoded"
            DeepSourceType.KAGGLE -> "https://www.kaggle.com/api/v1/datasets/list?search=$encoded"
            DeepSourceType.INTERNET_ARCHIVE -> "https://archive.org/advancedsearch.php?q=$encoded&fl[]=identifier&output=json"
            DeepSourceType.CENSYS -> "https://search.censys.io/api/v2/hosts/search?q=$encoded"
            DeepSourceType.SHODAN -> "https://api.shodan.io/shodan/host/search?q=$encoded"
            DeepSourceType.SITEMAP -> "${source.baseUrl}?url=$encoded"
            DeepSourceType.DIRECT_LINK -> "${source.baseUrl}?url=$encoded"
        }
    }

    /**
     * Filter a list of results by file type extension.
     */
    fun filterByExtension(results: List<DeepSearchResult>, extension: String): List<DeepSearchResult> =
        results.filter { it.fileType?.equals(extension, ignoreCase = true) == true }

    /**
     * Separate archived copies from live materials.
     */
    fun separateArchived(results: List<DeepSearchResult>): Pair<List<DeepSearchResult>, List<DeepSearchResult>> =
        results.partition { it.isArchivedCopy }

    /**
     * Deduplicate deep results by URL.
     */
    fun deduplicate(results: List<DeepSearchResult>): Pair<List<DeepSearchResult>, Int> {
        val seen = mutableSetOf<String>()
        val unique = mutableListOf<DeepSearchResult>()
        var removed = 0
        for (r in results) {
            val key = r.url.lowercase().trimEnd('/')
            if (key in seen) removed++ else { seen.add(key); unique.add(r) }
        }
        return unique to removed
    }
}
