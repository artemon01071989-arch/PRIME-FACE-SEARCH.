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

    // TermSearch is an optional Termux companion bound to loopback only.
    // Short timeouts keep ordinary image search responsive when it is not installed/running.
    private val termSearchClient = OkHttpClient.Builder()
        .connectTimeout(700, TimeUnit.MILLISECONDS)
        .readTimeout(1800, TimeUnit.MILLISECONDS)
        .callTimeout(2500, TimeUnit.MILLISECONDS)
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

    suspend fun search(query: String): Pair<List<SearchResultItem>, List<SourceStatusUpdate>> =
        searchSources(query, sources)

    /**
     * Dedicated no-paid-key image search path. This queries public Bing Images, Google Images, and Yahoo Images HTML pages;
     * Downloaded candidates are ranked locally by whole-image average-hash similarity.
     * This is not face detection, biometric matching, or person identification.
     */
    suspend fun searchImages(query: String): Pair<List<SearchResultItem>, List<SourceStatusUpdate>> {
        // Bing may throttle automated HTML requests. Try two independent public
        // HTML image-search pages; neither requires an API key.
        val imageSources = listOf(
            webSources.first { it.parser == "Bing Images" },
            SearchSource(
                name = "Google Images",
                urlTemplate = "https://www.google.com/search?tbm=isch&q={query}",
                parser = "Google Images"
            ),
            SearchSource(
                name = "Yahoo Images",
                urlTemplate = "https://images.search.yahoo.com/search/images?p={query}",
                parser = "Yahoo Images"
            ),
            SearchSource(
                name = "TermSearch · Termux",
                urlTemplate = "http://127.0.0.1:3000/api/search?q={query}&cat=images",
                parser = "TermSearch"
            )
        )
        return searchSources(query, imageSources)
    }

    private suspend fun searchSources(
        query: String,
        selectedSources: List<SearchSource>
    ): Pair<List<SearchResultItem>, List<SourceStatusUpdate>> {
        require(query.isNotBlank()) { "Введіть пошуковий запит." }
        return coroutineScope {
            selectedSources.map { source ->
                async(Dispatchers.IO) {
                    requestSlots.withPermit {
                    try {
                        val scopedQuery = source.siteDomain?.let { "site:$it $query" } ?: query
                        val url = buildUrl(source, scopedQuery)
                        val request = Request.Builder()
                            .url(url)
                            .header("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
                            .header("Accept", if (source.parser == "TermSearch") "application/json" else "text/html,application/xhtml+xml")
                            .build()
                        val sourceClient = if (source.parser == "TermSearch") termSearchClient else client
                        sourceClient.newCall(request).execute().use { response ->
                            if (!response.isSuccessful) {
                                throw IllegalStateException("HTTP ${response.code}")
                            }
                            val responseBody = response.body?.string()
                                ?: throw IllegalStateException("Порожня відповідь пошукової системи.")
                            val parsed = if (source.parser == "TermSearch") {
                                parseTermSearch(responseBody)
                            } else {
                                val document = Jsoup.parse(responseBody, response.request.url.toString())
                                when (source.parser) {
                                "DuckDuckGo" -> parseDuckDuckGo(document)
                                "Bing" -> parseBing(document)
                                "Bing Images" -> parseBingImages(document)
                                "Google Images" -> parseGoogleImages(document)
                                "Yahoo Images" -> parseYahooImages(document)
                                "Bing Videos" -> parseBingVideos(document)
                                else -> emptyList()
                                }
                            }
                            val items = parsed
                                .filter { item -> source.siteDomain?.let { isFromDomain(item.url, it) } ?: true }
                                .map { it.copy(source = source.name) }
                                .distinctBy { it.url.lowercase().trimEnd('/') }
                            val challenge = if (items.isEmpty() && source.parser != "TermSearch") challengeMessage(document) else null
                            SourceStatusUpdate(
                                sourceName = source.name,
                                status = when {
                                    items.isNotEmpty() -> SourceStatus.COMPLETED
                                    challenge != null -> SourceStatus.ERROR
                                    else -> SourceStatus.UNAVAILABLE
                                },
                                resultCount = items.size,
                                errorMessage = challenge ?: if (items.isEmpty()) "Пошукова система не повернула результатів у підтримуваному форматі." else null
                            ) to items
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        SourceStatusUpdate(
                            sourceName = source.name,
                            status = SourceStatus.ERROR,
                            resultCount = 0,
                            errorMessage = "${e.javaClass.simpleName}: ${e.message ?: "Помилка запиту."}"
                        ) to emptyList()
                    }
                    }
                }
            }.awaitAll().let { batches ->
                batches.flatMap { it.second } to batches.map { it.first }
            }
        }
    }

    internal fun challengeMessage(document: org.jsoup.nodes.Document): String? {
        val text = (document.title() + " " + document.body()?.text().orEmpty()).lowercase()
        return when {
            "captcha" in text || "verify you are human" in text || "prove you are not a robot" in text ->
                "Пошуковик показав CAPTCHA. Спробуйте пізніше або відкрийте пошук у браузері."
            "unusual traffic" in text || "automated requests" in text || "robot check" in text ->
                "Пошуковик тимчасово обмежив автоматичні запити. Повторіть спробу пізніше."
            else -> null
        }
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


    /**
     * Parses TermSearch's /api/search JSON response for its images category.
     * Only HTTPS image thumbnails/originals are accepted; page URLs are retained
     * separately as snippets. This is keyword image search, not face recognition.
     */
    internal fun parseTermSearch(json: String): List<SearchResultItem> {
        val payload = runCatching { org.json.JSONObject(json) }.getOrNull()
            ?: return emptyList()
        val results = payload.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { index ->
            val item = results.optJSONObject(index) ?: return@mapNotNull null
            val pageUrl = item.optString("url").takeIf { it.isNotBlank() }
            val imageUrl = sequenceOf(
                item.optString("thumbnail_src"),
                item.optString("thumbnail"),
                item.optString("image_url"),
                item.optString("imageUrl"),
                item.optString("img_src")
            ).firstOrNull { candidate ->
                isSafeHttpsUrl(candidate)
            } ?: pageUrl?.takeIf { candidate ->
                isSafeHttpsUrl(candidate) &&
                    candidate.substringBefore('?').substringBefore('#')
                        .substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif")
            } ?: return@mapNotNull null
            SearchResultItem(
                url = imageUrl,
                title = item.optString("title").ifBlank { "Зображення з TermSearch" },
                source = "TermSearch · Termux",
                type = SearchResultType.PHOTO,
                publishedDate = item.optString("publishedDate").takeIf { it.isNotBlank() && it != "null" },
                snippet = pageUrl?.takeIf { isSafeHttpsUrl(it) }
            )
        }.distinctBy { it.url.lowercase() }.take(30)
    }

    private fun isSafeHttpsUrl(raw: String): Boolean {
        val uri = runCatching { java.net.URI(raw.trim()) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() && uri.userInfo == null
    }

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
        }.take(30)

    internal fun parseGoogleImages(document: org.jsoup.nodes.Document): List<SearchResultItem> =
        document.select("a[href*='imgurl=']").mapNotNull { anchor ->
            val rawHref = anchor.attr("href")
            val query = rawHref.substringAfter('?', missingDelimiterValue = "")
            if (query.isBlank()) return@mapNotNull null
            fun parameter(name: String): String? = query.split('&').firstOrNull {
                it.substringBefore('=').equals(name, ignoreCase = true)
            }?.substringAfter('=', missingDelimiterValue = "")?.takeIf { it.isNotBlank() }
                ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            val imageUrl = normalizeResultUrl(parameter("imgurl").orEmpty())
                ?.takeIf { it.startsWith("https://", ignoreCase = true) }
                ?: return@mapNotNull null
            val pageUrl = normalizeResultUrl(parameter("imgrefurl").orEmpty())
            val title = anchor.selectFirst("img")?.attr("alt")?.trim()
                ?.ifBlank { null }
                ?: anchor.attr("aria-label").trim().ifBlank { "Публічне зображення" }
            SearchResultItem(
                url = imageUrl,
                title = title,
                source = "Google Images",
                type = SearchResultType.PHOTO,
                snippet = pageUrl
            )
        }.distinctBy { it.url.lowercase() }.take(30)

    /**
     * Yahoo Images exposes original image and source-page URLs in imgurl/imgrefurl
     * query parameters on its public HTML result links. No API key is used.
     */
    internal fun parseYahooImages(document: org.jsoup.nodes.Document): List<SearchResultItem> =
        document.select("a[href*='imgurl=']").mapNotNull { anchor ->
            val rawHref = anchor.attr("abs:href").ifBlank { anchor.attr("href") }
            val query = rawHref.substringAfter('?', missingDelimiterValue = "")
                .substringBefore('#')
            if (query.isBlank()) return@mapNotNull null

            fun parameter(vararg names: String): String? {
                val entry = query.split('&', ';').firstOrNull { part ->
                    val key = part.substringBefore('=', missingDelimiterValue = "")
                    names.any { it.equals(key, ignoreCase = true) }
                } ?: return null
                val encoded = entry.substringAfter('=', missingDelimiterValue = "")
                return runCatching { URLDecoder.decode(encoded, "UTF-8") }
                    .getOrNull()?.takeIf { it.isNotBlank() }
            }

            val imageUrl = normalizeResultUrl(parameter("imgurl").orEmpty())
                ?.takeIf { it.startsWith("https://", ignoreCase = true) }
                ?: return@mapNotNull null
            val pageUrl = normalizeResultUrl(
                parameter("imgrefurl", "rurl", "purl").orEmpty()
            )?.takeIf { it.startsWith("https://", ignoreCase = true) }
            val title = anchor.selectFirst("img")?.attr("alt")?.trim()
                ?.ifBlank { null }
                ?: anchor.attr("aria-label").trim().ifBlank { "Публічне зображення" }

            SearchResultItem(
                url = imageUrl,
                title = title,
                source = "Yahoo Images",
                type = SearchResultType.PHOTO,
                snippet = pageUrl
            )
        }.distinctBy { it.url.lowercase() }.take(30)

    internal fun parseBingVideos(document: org.jsoup.nodes.Document): List<SearchResultItem> =
        document.select("a.mc_vtvc, a.mc_vtvc__link, .mc_vtvc a").mapNotNull { anchor ->
            val url = normalizeResultUrl(anchor.attr("href"), allowSearchHost = true) ?: return@mapNotNull null
            val title = sequenceOf(anchor.attr("aria-label"), anchor.attr("title"), anchor.text())
                .map { it.trim() }
                .firstOrNull { it.isNotBlank() }
                ?: return@mapNotNull null
            SearchResultItem(
                url = url,
                title = title,
                source = "Bing Videos",
                type = SearchResultType.VIDEO,
                snippet = anchor.selectFirst("img")?.attr("alt")
            )
        }.take(20)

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
