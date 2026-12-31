package ua.prime.facesearch

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * Queries real public HTML search endpoints. A result is emitted only when an
 * actual result link is parsed from the response; source URLs are never shown
 * as fabricated hits.
 */
object SearchAggregator {
    data class SearchSource(
        val name: String,
        val urlTemplate: String,
        val available: Boolean = true,
        val parser: String = name,
        val siteDomain: String? = null
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .callTimeout(22, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    // Social entries query public DuckDuckGo/Bing indexes with site: filters.
    private val webSources = listOf(
        SearchSource("DuckDuckGo", "https://html.duckduckgo.com/html/?q={query}"),
        SearchSource("Bing", "https://www.bing.com/search?q={query}"),
        SearchSource("Bing Images", "https://www.bing.com/images/search?q={query}"),
        SearchSource("Bing Videos", "https://www.bing.com/videos/search?q={query}")
    )
    private val socialDomains = listOf(
        "Reddit" to "reddit.com", "YouTube" to "youtube.com",
        "TikTok" to "tiktok.com", "Instagram" to "instagram.com",
        "Facebook" to "facebook.com", "LinkedIn" to "linkedin.com",
        "Telegram public pages" to "t.me", "Viber public pages" to "viber.com"
    )
    val sources: List<SearchSource> = webSources + socialDomains.flatMap { (name, domain) ->
        listOf(
            SearchSource("$name · DuckDuckGo", "https://html.duckduckgo.com/html/?q={query}", parser = "DuckDuckGo", siteDomain = domain),
            SearchSource("$name · Bing", "https://www.bing.com/search?q={query}", parser = "Bing", siteDomain = domain)
        )
    }
    private val requestSlots = Semaphore(5)

    data class SearchBatch(
        val items: List<SearchResultItem>,
        val statuses: List<SourceStatusUpdate>
    )

    suspend fun search(query: String): Pair<List<SearchResultItem>, List<SourceStatusUpdate>> {
        require(query.isNotBlank()) { "Введіть пошуковий запит." }
        return coroutineScope {
            sources.map { source ->
                async(Dispatchers.IO) {
                    requestSlots.withPermit {
                    try {
                        val scopedQuery = source.siteDomain?.let { "site:$it $query" } ?: query
                        val url = buildUrl(source, scopedQuery)
                        val request = Request.Builder()
                            .url(url)
                            .header("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
                            .header("Accept", "text/html,application/xhtml+xml")
                            .build()
                        executeWithRetry(request).use { response ->
                            if (!response.isSuccessful) {
                                val detail = when (response.code) {
                                    401, 403 -> "Доступ заборонено пошуковим сервісом (HTTP ${response.code})."
                                    404 -> "Кінцева точка пошуку недоступна (HTTP 404)."
                                    429 -> "Пошуковий сервіс обмежив частоту запитів (HTTP 429); повторіть пізніше."
                                    in 500..599 -> "Пошуковий сервіс тимчасово недоступний (HTTP ${response.code})."
                                    else -> "Пошуковий сервіс повернув HTTP ${response.code}."
                                }
                                throw IllegalStateException(detail)
                            }
                            val html = response.body?.string()
                                ?: throw IllegalStateException("Порожня відповідь пошукової системи.")
                            val document = Jsoup.parse(html, response.request.url.toString())
                            val parsed = when (source.parser) {
                                "DuckDuckGo" -> parseDuckDuckGo(document)
                                "Bing" -> parseBing(document)
                                "Bing Images" -> parseBingImages(document)
                                "Bing Videos" -> parseBingVideos(document)
                                else -> emptyList()
                            }
                            val items = parsed
                                .filter { item -> source.siteDomain?.let { isFromDomain(item.url, it) } ?: true }
                                .map { it.copy(source = source.name) }
                                .distinctBy { it.url.lowercase().trimEnd('/') }
                            SourceStatusUpdate(
                                sourceName = source.name,
                                status = if (items.isEmpty()) SourceStatus.UNAVAILABLE else SourceStatus.COMPLETED,
                                resultCount = items.size,
                                errorMessage = if (items.isEmpty()) "Пошукова система не повернула розпізнаних результатів або показала CAPTCHA." else null
                            ) to items
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        SourceStatusUpdate(
                            sourceName = source.name,
                            status = SourceStatus.ERROR,
                            resultCount = 0,
                            errorMessage = e.message ?: "Помилка запиту."
                        ) to emptyList()
                    }
                    }
                }
            }.awaitAll().let { batches ->
                batches.flatMap { it.second } to batches.map { it.first }
            }
        }
    }

    /**
     * Retries transient rate-limit and upstream failures. Retry-After is respected
     * when supplied; waits are bounded so one unavailable provider cannot stall a search.
     */
    private fun executeWithRetry(request: Request): okhttp3.Response {
        val retryableCodes = setOf(429, 500, 502, 503, 504)
        for (attempt in 0..2) {
            val response = client.newCall(request).execute()
            if (response.isSuccessful || response.code !in retryableCodes || attempt == 2) return response
            val waitMillis = retryAfterMillis(response.header("Retry-After")) ?: (750L shl attempt)
            response.close()
            try {
                Thread.sleep(waitMillis.coerceIn(250L, 15_000L))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw java.io.IOException("Очікування повторного запиту перервано.")
            }
        }
        throw java.io.IOException("Пошуковий сервіс не відповів після повторних спроб.")
    }

    internal fun retryAfterMillis(value: String?, nowMillis: Long = System.currentTimeMillis()): Long? {
        val header = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        header.toLongOrNull()?.let { seconds ->
            if (seconds <= 0L) return 0L
            // Compare before multiplying to avoid Long overflow on malformed headers.
            return if (seconds >= 15L) 15_000L else seconds * 1_000L
        }
        val date = runCatching {
            java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
                .apply { isLenient = false }
                .parse(header)
        }.getOrNull() ?: return null
        return (date.time - nowMillis).coerceAtLeast(0L).coerceAtMost(15_000L)
    }
    fun buildUrl(source: SearchSource, query: String): String {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        return source.urlTemplate.replace("{query}", encoded)
    }

    internal fun parseDuckDuckGo(document: org.jsoup.nodes.Document): List<SearchResultItem> =
        document.select(".result").mapNotNull { result ->
            val anchor = result.selectFirst("a.result__a") ?: return@mapNotNull null
            val rawHref = anchor.attr("abs:href").ifBlank { anchor.attr("href") }
            val url = normalizeResultUrl(rawHref) ?: return@mapNotNull null
            val title = anchor.text().trim().ifBlank { return@mapNotNull null }
            val snippet = result.selectFirst(".result__snippet")?.text()?.trim()
            SearchResultItem(url, title, "DuckDuckGo", SearchResultType.PAGE, snippet = snippet)
        }.take(20)

    internal fun parseBing(document: org.jsoup.nodes.Document): List<SearchResultItem> =
        document.select("li.b_algo").mapNotNull { result ->
            val anchor = result.selectFirst("h2 a") ?: return@mapNotNull null
            val url = normalizeResultUrl(anchor.attr("href")) ?: return@mapNotNull null
            val title = anchor.text().trim().ifBlank { return@mapNotNull null }
            val snippet = result.selectFirst("p")?.text()?.trim()
            SearchResultItem(url, title, "Bing", SearchResultType.PAGE, snippet = snippet)
        }.take(20)

    internal fun parseBingImages(document: org.jsoup.nodes.Document): List<SearchResultItem> =
        document.select("a.iusc").mapNotNull { anchor ->
            val metadata = runCatching { org.json.JSONObject(anchor.attr("m")) }.getOrNull()
                ?: return@mapNotNull null
            val imageUrl = normalizeResultUrl(metadata.optString("murl"))
                ?.takeIf { it.startsWith("https://", ignoreCase = true) }
                ?: return@mapNotNull null
            val title = metadata.optString("t").trim().ifBlank { anchor.attr("aria-label").trim() }
                .ifBlank { return@mapNotNull null }
            val pageUrl = normalizeResultUrl(metadata.optString("purl"))
            SearchResultItem(
                url = imageUrl,
                title = title,
                source = "Bing Images",
                type = SearchResultType.PHOTO,
                snippet = pageUrl
            )
        }.take(100)

    internal fun parseBingVideos(document: org.jsoup.nodes.Document): List<SearchResultItem> =
        document.select("a.mc_vtvc, a.mc_vtvc__link, .mc_vtvc a").mapNotNull { anchor ->
            val url = normalizeResultUrl(anchor.attr("href"), allowSearchHost = true) ?: return@mapNotNull null
            val title = sequenceOf(anchor.attr("aria-label"), anchor.attr("title"), anchor.text())
                .map { it.trim() }
                .firstOrNull { it.isNotBlank() }
                ?: return@mapNotNull null
            val thumbnail = anchor.selectFirst("img")?.let { image ->
                sequenceOf(image.attr("src"), image.attr("data-src"), image.attr("data-original"))
                    .mapNotNull { raw -> normalizeResultUrl(raw) }
                    .firstOrNull { it.startsWith("https://", ignoreCase = true) }
            }
            SearchResultItem(
                url = url,
                title = title,
                source = "Bing Videos",
                type = SearchResultType.VIDEO,
                snippet = thumbnail
            )
        }.take(50)

    internal fun isFromDomain(url: String, domain: String): Boolean {
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: return false
        val expected = domain.trim().trim('.').lowercase()
        return expected.isNotEmpty() && (host == expected || host.endsWith(".$expected"))
    }

    private fun normalizeResultUrl(
        raw: String,
        allowSearchHost: Boolean = false,
        redirectDepth: Int = 0
    ): String? {
        var value = raw.trim()
        if (value.startsWith("//")) value = "https:$value"
        if (!value.startsWith("https://", true) && !value.startsWith("http://", true)) return null
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null

        // DuckDuckGo wraps organic result links in /l/?uddg=<encoded destination>.
        // Unwrap the destination before filtering search-engine-owned URLs.
        if ((host == "duckduckgo.com" || host.endsWith(".duckduckgo.com")) &&
            uri.path == "/l/"
        ) {
            if (redirectDepth >= 2) return null
            val encodedTarget = uri.rawQuery.orEmpty()
                .split('&')
                .firstOrNull { it.substringBefore('=').equals("uddg", ignoreCase = true) }
                ?.substringAfter('=', missingDelimiterValue = "")
                ?.takeIf { it.isNotBlank() }
                ?: return null
            val target = runCatching { URLDecoder.decode(encodedTarget, "UTF-8") }.getOrNull()
                ?: return null
            return normalizeResultUrl(target, allowSearchHost = false, redirectDepth = redirectDepth + 1)
        }

        if (!allowSearchHost && (host == "duckduckgo.com" || host.endsWith(".duckduckgo.com") ||
            host == "bing.com" || host.endsWith(".bing.com"))) return null
        return uri.toASCIIString()
    }

    fun deduplicate(items: List<SearchResultItem>): Pair<List<SearchResultItem>, Int> {
        val seen = mutableSetOf<String>()
        val unique = mutableListOf<SearchResultItem>()
        var removed = 0
        for (item in items) {
            val key = item.url.lowercase().trimEnd('/')
            if (key in seen) removed++ else {
                seen.add(key)
                unique.add(item)
            }
        }
        return unique to removed
    }

    fun groupByType(items: List<SearchResultItem>): Map<SearchResultType, List<SearchResultItem>> =
        items.groupBy { it.type }

    fun findCrossSourceDuplicates(items: List<SearchResultItem>): Map<String, List<SearchResultItem>> =
        items.groupBy { it.url.lowercase().trimEnd('/') }.filter { it.value.size > 1 }
}
