package ua.prime.facesearch

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.net.URLEncoder

/**
 * Aggregates search results from multiple public search engines in parallel.
 *
 * Each source is queried independently; failures in one source do not
 * block others. Results are deduplicated by URL.
 */
object SearchAggregator {

    data class SearchSource(
        val name: String,
        val urlTemplate: String,
        val available: Boolean = true
    )

    val sources = listOf(
        SearchSource("Google", "https://www.google.com/search?q={query}"),
        SearchSource("Bing", "https://www.bing.com/search?q={query}"),
        SearchSource("Yahoo", "https://search.yahoo.com/search?p={query}"),
        SearchSource("DuckDuckGo", "https://duckduckgo.com/?q={query}"),
        SearchSource("Brave", "https://search.brave.com/search?q={query}"),
        SearchSource("Yandex", "https://yandex.com/search/?text={query}"),
        SearchSource("Baidu", "https://www.baidu.com/s?wd={query}"),
        SearchSource("Mojeek", "https://www.mojeek.com/search?q={query}"),
        SearchSource("Qwant", "https://www.qwant.com/?q={query}"),
        SearchSource("Startpage", "https://www.startpage.com/sp/search?query={query}"),
        SearchSource("Ecosia", "https://www.ecosia.org/search?q={query}"),
        SearchSource("Swisscows", "https://swisscows.com/en/web?query={query}"),
        SearchSource("Yep", "https://yep.com/web?q={query}"),
        SearchSource("MetaGer", "https://metager.org/meta/meta.ger3?eingabe={query}")
    )

    /**
     * Build the search URL for a given source and query.
     */
    fun buildUrl(source: SearchSource, query: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        return source.urlTemplate.replace("{query}", encoded)
    }

    /**
     * Deduplicate a list of search results by URL (case-insensitive).
     */
    fun deduplicate(items: List<SearchResultItem>): Pair<List<SearchResultItem>, Int> {
        val seen = mutableSetOf<String>()
        val unique = mutableListOf<SearchResultItem>()
        var removed = 0
        for (item in items) {
            val key = item.url.lowercase().trimEnd('/')
            if (key in seen) {
                removed++
            } else {
                seen.add(key)
                unique.add(item)
            }
        }
        return unique to removed
    }

    /**
     * Group results by type.
     */
    fun groupByType(items: List<SearchResultItem>): Map<SearchResultType, List<SearchResultItem>> =
        items.groupBy { it.type }

    /**
     * Detect duplicate pages found by different sources.
     * Returns list of (item, list of sources that found it).
     */
    fun findCrossSourceDuplicates(items: List<SearchResultItem>): Map<String, List<SearchResultItem>> {
        return items.groupBy { it.url.lowercase().trimEnd('/') }
            .filter { it.value.size > 1 }
    }
}
