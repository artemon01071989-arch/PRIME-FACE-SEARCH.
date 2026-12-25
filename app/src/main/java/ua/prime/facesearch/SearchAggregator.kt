package ua.prime.facesearch

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Real HTML search adapters. Sources that require an API key or return a
 * challenge page are reported as unavailable instead of fake successes.
 */
object SearchAggregator {
 
    // Avoid opening 31 simultaneous connections from a mobile device; bounded concurrency
    // reduces connection resets and rate-limit spikes while keeping sources independent.
    private val sourceConcurrency = Semaphore(permits = 6)

    data class SearchSource(
        val name: String,
        val urlTemplate: String,
        val type: SearchResultType = SearchResultType.PAGE
    )

    data class SearchRunResult(
        val items: List<SearchResultItem>,
        val statuses: List<SourceStatusUpdate>,
        val duplicatesRemoved: Int
    )

    // Broad source coverage: general web, image and video indexes.
    // Availability is determined by the live response on every search.
    val sources = listOf(
        SearchSource("Google Web", "https://www.google.com/search?q={query}"),
        SearchSource("Bing Web", "https://www.bing.com/search?q={query}"),
        SearchSource("DuckDuckGo HTML", "https://html.duckduckgo.com/html/?q={query}"),
        SearchSource("Brave Search", "https://search.brave.com/search?q={query}"),
        SearchSource("Yahoo Search", "https://search.yahoo.com/search?p={query}"),
        SearchSource("Mojeek", "https://www.mojeek.com/search?q={query}"),
        SearchSource("Qwant", "https://www.qwant.com/?q={query}&t=web"),
        SearchSource("Ecosia", "https://www.ecosia.org/search?q={query}"),
        SearchSource("Startpage", "https://www.startpage.com/sp/search?query={query}"),
        SearchSource("Swisscows", "https://swisscows.com/en/web?query={query}"),
        SearchSource("MetaGer", "https://metager.org/meta/meta.ger3?eingabe={query}"),
        SearchSource("Yep", "https://yep.com/web?q={query}"),
        SearchSource("Yandex", "https://yandex.com/search/?text={query}"),
        SearchSource("Baidu", "https://www.baidu.com/s?wd={query}"),
        SearchSource("AOL Search", "https://search.aol.com/aol/search?q={query}"),
        SearchSource("Naver Search", "https://search.naver.com/search.naver?query={query}"),
        SearchSource("Sogou Search", "https://www.sogou.com/web?query={query}"),
        SearchSource("Seznam Search", "https://search.seznam.cz/?q={query}"),
        SearchSource("SearXNG (searx.be)", "https://searx.be/search?q={query}"),
        SearchSource("SearXNG (sapti.me)", "https://search.sapti.me/search?q={query}"),
        SearchSource("Google Images", "https://www.google.com/search?tbm=isch&q={query}", SearchResultType.PHOTO),
        SearchSource("Bing Images", "https://www.bing.com/images/search?q={query}", SearchResultType.PHOTO),
        SearchSource("DuckDuckGo Images", "https://duckduckgo.com/?q={query}&iax=images&ia=images", SearchResultType.PHOTO),
        SearchSource("Google Videos", "https://www.google.com/search?tbm=vid&q={query}", SearchResultType.VIDEO),
        SearchSource("Bing Videos", "https://www.bing.com/videos/search?q={query}", SearchResultType.VIDEO),
        SearchSource("YouTube", "https://www.youtube.com/results?search_query={query}", SearchResultType.VIDEO),
        SearchSource("Openverse Images", "https://api.openverse.org/v1/images/?q={query}&page_size=20", SearchResultType.PHOTO),
        SearchSource("Wikimedia Commons", "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch={query}&gsrnamespace=6&gsrlimit=20&prop=imageinfo&iiprop=url&iiurlwidth=640&format=json&origin=*", SearchResultType.PHOTO),
        SearchSource("Internet Archive API", "https://archive.org/advancedsearch.php?q={query}&fl[]=identifier,title,mediatype&rows=20&page=1&output=json"),
        SearchSource("GDELT News", "https://api.gdeltproject.org/api/v2/doc/doc?query={query}&mode=ArtList&format=json&maxrecords=20"),
        SearchSource("Crossref Works", "https://api.crossref.org/works?query.bibliographic={query}&rows=20")
    )

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun buildUrl(source: SearchSource, query: String): String {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        return source.urlTemplate.replace("{query}", encoded)
    }

    // Backward-compatible entry point used by MainActivity.
    suspend fun search(query: String): Pair<List<SearchResultItem>, List<SourceStatusUpdate>> {
        val result = searchAll(query)
        return result.items to result.statuses
    }

    // Parser compatibility for deterministic unit tests.
    internal fun parseDuckDuckGo(doc: org.jsoup.nodes.Document): List<SearchResultItem> =
        extractResults(doc, SearchSource("DuckDuckGo HTML", "https://html.duckduckgo.com/html/?q={query}"), "")

    internal fun parseBing(doc: org.jsoup.nodes.Document): List<SearchResultItem> =
        extractResults(doc, SearchSource("Bing Web", "https://www.bing.com/search?q={query}"), "")

    internal fun parseBingImages(doc: org.jsoup.nodes.Document): List<SearchResultItem> =
        extractResults(doc, SearchSource("Bing Images", "https://www.bing.com/images/search?q={query}", SearchResultType.PHOTO), "")

    internal fun parseBingVideos(doc: org.jsoup.nodes.Document): List<SearchResultItem> =
        extractResults(doc, SearchSource("YouTube", "https://www.youtube.com/results?search_query={query}", SearchResultType.VIDEO), "")

    suspend fun searchAll(
        query: String,
        onSourceUpdate: suspend (SourceStatusUpdate, List<SearchResultItem>) -> Unit = { _, _ -> }
    ): SearchRunResult = coroutineScope {
        require(query.isNotBlank()) { "Введіть пошуковий запит." }
        val outcomes = sources.map { source ->
            async(Dispatchers.IO) {
                val outcome = try {
                    sourceConcurrency.withPermit {
                        onSourceUpdate(SourceStatusUpdate(source.name, SourceStatus.SEARCHING), emptyList())
                        withTimeout(18_000) { searchSource(source, query) }
                    }
                } catch (e: TimeoutCancellationException) {
                    SourceSearchOutcome(emptyList(), SourceStatusUpdate(source.name, SourceStatus.UNAVAILABLE, 0,
                        "Перевищено час очікування. Спробуйте відкрити джерело окремо."))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: UnknownHostException) {
                    SourceSearchOutcome(emptyList(), SourceStatusUpdate(source.name, SourceStatus.UNAVAILABLE, 0,
                        "Джерело не відповідає через DNS або мережеве з'єднання."))
                } catch (e: SocketTimeoutException) {
                    SourceSearchOutcome(emptyList(), SourceStatusUpdate(source.name, SourceStatus.UNAVAILABLE, 0,
                        "Джерело не відповіло вчасно."))
                } catch (e: SSLException) {
                    SourceSearchOutcome(emptyList(), SourceStatusUpdate(source.name, SourceStatus.UNAVAILABLE, 0,
                        "Не вдалося встановити захищене TLS-з'єднання."))
                } catch (e: IOException) {
                    SourceSearchOutcome(emptyList(), SourceStatusUpdate(source.name, SourceStatus.UNAVAILABLE, 0,
                        "Мережеве з'єднання відхилене або перерване."))
                } catch (e: Exception) {
                    SourceSearchOutcome(emptyList(), SourceStatusUpdate(source.name, SourceStatus.ERROR, 0,
                        e.message?.take(180) ?: "Помилка обробки відповіді."))
                }
                onSourceUpdate(outcome.status, outcome.items)
                outcome
            }
        }.awaitAll()
        val raw = outcomes.flatMap { it.items }
        val (unique, removed) = deduplicate(raw)
        SearchRunResult(unique, outcomes.map { it.status }, removed)
    }
    /**
     * Kept for compatibility with tests/callers. Search engines already apply the
     * query server-side; title-token filtering is unsafe for multilingual results,
     * shortened titles and opaque archive URLs, so this intentionally preserves
     * all valid external links extracted by the source adapter.
     */
    internal fun filterRelevant(items: List<SearchResultItem>, query: String): List<SearchResultItem> =
        items

    private data class SourceSearchOutcome(
        val items: List<SearchResultItem>,
        val status: SourceStatusUpdate
    )

    private fun searchSource(source: SearchSource, query: String): SourceSearchOutcome {
        val url = buildUrl(source, query)
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/122.0 Mobile Safari/537.36")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "uk-UA,uk;q=0.9,en;q=0.8")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val status = if (response.code in setOf(401, 403, 404, 410, 429, 451))
                    SourceStatus.UNAVAILABLE else SourceStatus.ERROR
                val explanation = when (response.code) {
                    401, 403 -> "Сайт заборонив автоматизований запит; відкрийте його в браузері."
                    404, 410 -> "Пошуковий endpoint більше недоступний."
                    429 -> "Сайт обмежив частоту запитів. Повторіть пізніше."
                    451 -> "Сайт обмежив доступ у цьому регіоні."
                    in 500..599 -> "Помилка на стороні сервера пошуку."
                    else -> "HTTP ${response.code}: джерело не повернуло результат."
                }
                return SourceSearchOutcome(emptyList(), SourceStatusUpdate(
                    source.name, status, 0, explanation
                ))
            }
            val html = response.body?.string().orEmpty()
            if (html.isBlank()) return SourceSearchOutcome(emptyList(),
                SourceStatusUpdate(source.name, SourceStatus.UNAVAILABLE, 0, "Порожня відповідь"))

            val apiResults = extractApiResults(source, html)
            if (apiResults != null) {
                val finalStatus = if (apiResults.isEmpty()) SourceStatus.UNAVAILABLE else SourceStatus.COMPLETED
                val message = if (apiResults.isEmpty()) "API не повернув розпізнаваних результатів." else null
                return SourceSearchOutcome(apiResults, SourceStatusUpdate(source.name, finalStatus, apiResults.size, message))
            }

            val doc = Jsoup.parse(html, response.request.url.toString())
            val extracted = extractResults(doc, source, query)
            val finalStatus = if (extracted.isEmpty()) SourceStatus.UNAVAILABLE else SourceStatus.COMPLETED
            val message = if (extracted.isEmpty()) "Сторінка не повернула розпізнаваних результатів (можливий JS/CAPTCHA)." else null
            return SourceSearchOutcome(extracted, SourceStatusUpdate(source.name, finalStatus, extracted.size, message))
        }
    }

    /** Parse stable public JSON endpoints without scraping their HTML shells. */
    internal fun extractApiResults(source: SearchSource, body: String): List<SearchResultItem>? {
        return when (source.name) {
            "Openverse Images" -> {
                val rows = org.json.JSONObject(body).optJSONArray("results") ?: return emptyList()
                (0 until rows.length()).mapNotNull { index ->
                    val item = rows.optJSONObject(index) ?: return@mapNotNull null
                    val url = item.optString("foreign_landing_url").ifBlank { item.optString("url") }
                    if (!url.startsWith("https://") && !url.startsWith("http://")) return@mapNotNull null
                    SearchResultItem(url, item.optString("title").ifBlank { "Openverse image" }.take(240),
                        source.name, SearchResultType.PHOTO,
                        snippet = item.optString("creator").takeIf { it.isNotBlank() },
                        thumbnailUrl = item.optString("thumbnail").takeIf { it.startsWith("https://") || it.startsWith("http://") })
                }
            }
            "Wikimedia Commons" -> {
                val pages = org.json.JSONObject(body).optJSONObject("query")?.optJSONObject("pages")
                    ?: return emptyList()
                val keys = pages.keys()
                buildList {
                    while (keys.hasNext()) {
                        val page = pages.optJSONObject(keys.next()) ?: continue
                        val url = page.optString("fullurl").ifBlank {
                            "https://commons.wikimedia.org/wiki/" + URLEncoder.encode(page.optString("title"), "UTF-8")
                        }
                        if (url.startsWith("https://")) {
                            val imageInfo = page.optJSONArray("imageinfo")?.optJSONObject(0)
                            val thumbnail = imageInfo?.optString("thumburl")?.takeIf {
                                it.startsWith("https://") || it.startsWith("http://")
                            }
                            add(SearchResultItem(url, page.optString("title").removePrefix("File:").take(240),
                                source.name, SearchResultType.PHOTO, thumbnailUrl = thumbnail))
                        }
                    }
                }
            }
            "Internet Archive API" -> {
                val docs = org.json.JSONObject(body).optJSONObject("response")?.optJSONArray("docs")
                    ?: return emptyList()
                (0 until docs.length()).mapNotNull { index ->
                    val item = docs.optJSONObject(index) ?: return@mapNotNull null
                    val id = item.optString("identifier")
                    if (id.isBlank()) return@mapNotNull null
                    val type = if (item.optString("mediatype") == "movies") SearchResultType.VIDEO else SearchResultType.PAGE
                    SearchResultItem("https://archive.org/details/$id",
                        item.optString("title").ifBlank { id }.take(240), source.name, type)
                }
            }
            "GDELT News" -> {
                val rows = org.json.JSONObject(body).optJSONArray("articles") ?: return emptyList()
                (0 until rows.length()).mapNotNull { index ->
                    val item = rows.optJSONObject(index) ?: return@mapNotNull null
                    val url = item.optString("url")
                    if (!url.startsWith("https://") && !url.startsWith("http://")) return@mapNotNull null
                    SearchResultItem(url, item.optString("title").ifBlank { "News article" }.take(240),
                        source.name, SearchResultType.PAGE, item.optString("domain").takeIf { it.isNotBlank() })
                }
            }
            "Crossref Works" -> {
                val rows = org.json.JSONObject(body).optJSONObject("message")?.optJSONArray("items")
                    ?: return emptyList()
                (0 until rows.length()).mapNotNull { index ->
                    val item = rows.optJSONObject(index) ?: return@mapNotNull null
                    val url = item.optString("URL")
                    if (!url.startsWith("https://") && !url.startsWith("http://")) return@mapNotNull null
                    val title = item.optJSONArray("title")?.optString(0).orEmpty()
                    SearchResultItem(url, title.ifBlank { "Research publication" }.take(240),
                        source.name, SearchResultType.PAGE, item.optString("publisher").takeIf { it.isNotBlank() })
                }
            }
            else -> null
        }
    }

    internal fun extractResults(doc: org.jsoup.nodes.Document, source: SearchSource, query: String): List<SearchResultItem> {
        if (source.type == SearchResultType.PHOTO) {
            val imageResults = doc.select("a.iusc").mapNotNull { anchor ->
                val metadata = anchor.attr("m")
                val imageUrl = Regex(""""murl"\s*:\s*"([^"]+)"""")
                    .find(metadata)?.groupValues?.getOrNull(1)?.replace("\\/", "/")
                val title = Regex(""""t"\s*:\s*"([^"]+)"""")
                    .find(metadata)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                    ?: anchor.text().trim()
                val valid = runCatching { java.net.URI(imageUrl) }.getOrNull()
                if (valid?.scheme !in setOf("http", "https") || valid?.host.isNullOrBlank()) null
                else SearchResultItem(valid.toString(), title.ifBlank { "Зображення" }.take(240),
                    source.name, SearchResultType.PHOTO, thumbnailUrl = valid.toString())
            }
            if (imageResults.isNotEmpty()) return imageResults.distinctBy { it.url }

            // Google/DDG image HTML does not use Bing's iusc metadata.
            // Recover image URLs from lazy-loaded img elements and retain an
            // external landing link when the surrounding anchor provides one.
            val htmlImageResults = doc.select("img[src], img[data-src], img[data-iurl], img[data-original]").mapNotNull { image ->
                val rawImageUrl = listOf("data-iurl", "data-src", "data-original", "src")
                    .firstNotNullOfOrNull { key -> image.attr(key).takeIf { it.isNotBlank() } }
                    ?.let { if (it.startsWith("//")) "https:$it" else it }
                    ?: return@mapNotNull null
                val imageUri = runCatching { java.net.URI(rawImageUrl) }.getOrNull()
                    ?.takeIf { it.scheme in setOf("http", "https") && !it.host.isNullOrBlank() }
                    ?: return@mapNotNull null
                val anchor = image.parents().firstOrNull { it.tagName() == "a" }
                val landing = anchor?.absUrl("href")?.takeIf { candidate ->
                    val uri = runCatching { java.net.URI(candidate) }.getOrNull()
                    uri != null && uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() &&
                        !uri.host.equals("google.com", true) &&
                        !uri.host.equals("www.google.com", true) &&
                        !uri.host.equals("duckduckgo.com", true) &&
                        !uri.host.equals("www.duckduckgo.com", true)
                }
                val title = image.attr("alt").ifBlank { image.attr("title") }
                    .ifBlank { anchor?.text()?.trim().orEmpty() }.replace(Regex("\\s+"), " ").trim()
                val normalizedTitle = title.lowercase()
                val genericUiLabels = setOf(
                    "logo", "icon", "menu", "search", "settings", "close", "back", "next",
                    "previous", "profile", "account", "avatar", "home", "facebook", "instagram",
                    "youtube", "twitter", "x", "google", "duckduckgo", "bing"
                )
                val path = imageUri.path.orEmpty().lowercase()
                val width = image.attr("width").toIntOrNull()
                val height = image.attr("height").toIntOrNull()
                val obviouslyTiny = (width != null && width < 64) || (height != null && height < 64)
                val obviousUiAsset = path.contains("favicon") || path.contains("sprite") ||
                    path.contains("tracking") || path.contains("pixel") ||
                    path.substringAfterLast('/').let { it == "logo.png" || it == "logo.svg" || it == "icon.png" || it == "icon.svg" }
                // A result needs a descriptive label or a real external landing page.
                // This excludes unlabeled navigation images and common UI assets.
                if (title.isBlank() || normalizedTitle in genericUiLabels || obviouslyTiny || obviousUiAsset ||
                    (landing == null && title.length < 4)) return@mapNotNull null
                SearchResultItem(
                    url = landing ?: imageUri.toString(),
                    title = title.take(240),
                    source = source.name,
                    type = SearchResultType.PHOTO,
                    thumbnailUrl = imageUri.toString()
                )
            }.distinctBy { it.url.lowercase().trimEnd('/') }
            if (htmlImageResults.isNotEmpty()) return htmlImageResults
        }

        val anchors = linkedSetOf<org.jsoup.nodes.Element>()
        // Only parse links inside recognizable search-result structures. The old
        // page-wide fallback accepted navigation, footer, privacy and recommendation
        // links as if they were answers to the user's query.
        doc.select(
            "a.result__a, a[data-testid=result-title-a], a:has(h3), a:has(h2), " +
            "a.heading-serpresult, .web-result a[href], .result a[href], " +
            "li.b_algo h2 a[href], .g a[href], a.ob, a#video-title, a[href*='/watch?v=']"
        ).forEach { anchors.add(it) }

        val ownHosts = setOf(
            "google.com", "bing.com", "duckduckgo.com", "brave.com", "search.yahoo.com",
            "mojeek.com", "qwant.com", "ecosia.org", "startpage.com", "swisscows.com",
            "metager.org", "yep.com", "yandex.com", "baidu.com", "youtube.com", "archive.org",
            "search.aol.com", "naver.com", "sogou.com", "seznam.cz", "searx.be", "sapti.me"
        )
        return anchors.mapNotNull { anchor ->
            val href = anchor.absUrl("href").trim()
            val title = anchor.text().replace(Regex("\\s+"), " ").trim()
            val uri = runCatching { java.net.URI(href) }.getOrNull()
            val host = uri?.host?.lowercase()?.removePrefix("www.")
            val ownSearchPage = ownHosts.any { host == it || host?.endsWith(".$it") == true }
            val allowedMediaTarget =
                (source.name == "YouTube" && host == "youtube.com" && uri?.path?.startsWith("/watch") == true) ||
                (source.name == "Internet Archive API" && host == "archive.org" && uri?.path?.startsWith("/details/") == true)
            if (uri?.scheme !in setOf("http", "https") || host.isNullOrBlank() ||
                (ownSearchPage && !allowedMediaTarget)) return@mapNotNull null
            // Preserve sparse/old results: missing or short titles are not grounds to discard a valid URL.
            val displayTitle = title.ifBlank { uri.path?.trim('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: host }
            val snippet = anchor.parent()?.text()?.replace(Regex("\\s+"), " ")?.trim()
                ?.takeIf { it.length > title.length + 8 }?.take(300)
            SearchResultItem(
                url = uri.toString(),
                title = displayTitle.take(240),
                source = source.name,
                type = source.type,
                snippet = snippet
            )
        }.distinctBy { it.url.lowercase().trimEnd('/') }
    }

    fun deduplicate(items: List<SearchResultItem>): Pair<List<SearchResultItem>, Int> {
        val seen = mutableSetOf<String>()
        val unique = mutableListOf<SearchResultItem>()
        var removed = 0
        for (item in items) {
            val key = item.url.lowercase().trimEnd('/')
            if (key in seen) removed++ else { seen.add(key); unique.add(item) }
        }
        return unique to removed
    }

    fun groupByType(items: List<SearchResultItem>): Map<SearchResultType, List<SearchResultItem>> =
        items.groupBy { it.type }

    fun findCrossSourceDuplicates(items: List<SearchResultItem>): Map<String, List<SearchResultItem>> =
        items.groupBy { it.url.lowercase().trimEnd('/') }.filter { it.value.size > 1 }
}
