package ua.prime.facesearch

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * DuckDuckGo's public image-index adapter.
 *
 * The endpoint requires a short-lived vqd token obtained from the search page.
 * This adapter returns indexed image candidates and source-page links only;
 * it does not perform face identification or infer who appears in an image.
 */
internal object DuckDuckGoImageSearch {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .callTimeout(22, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val tokenPatterns = listOf(
        Regex("""vqd=['"]?([^'"&]+)"""),
        Regex("""vqd=([0-9-]+)""")
    )

    /** Obtains a fresh token before calling the image JSON endpoint. */
    fun buildUrl(query: String): String {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val tokenRequest = Request.Builder()
            .url("https://duckduckgo.com/?q=$encoded&iax=images&ia=images")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml")
            .build()

        val token = client.newCall(tokenRequest).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("DuckDuckGo token request failed: HTTP ${response.code}")
            }
            val html = response.body?.string()
                ?: throw IllegalStateException("DuckDuckGo returned an empty token page.")
            tokenPatterns.firstNotNullOfOrNull { pattern ->
                pattern.find(html)?.groupValues?.getOrNull(1)
            } ?: throw IllegalStateException("DuckDuckGo did not provide an image-search token.")
        }

        return "https://duckduckgo.com/i.js?q=$encoded&o=json&vqd=${URLEncoder.encode(token, "UTF-8")}&f=,,,,,&p=1"
    }

    /** Parses the JSON result schema into ordinary public image candidates. */
    internal fun parse(json: String): List<SearchResultItem> {
        val root = JSONObject(json)
        val results = root.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { index ->
            val item = results.optJSONObject(index) ?: return@mapNotNull null
            val imageUrl = safeHttps(item.optString("image").ifBlank { item.optString("url") })
                ?: return@mapNotNull null
            val title = item.optString("title").trim().ifBlank { "DuckDuckGo image result" }
            val sourcePage = safeHttps(item.optString("url"))
            SearchResultItem(
                url = imageUrl,
                title = title,
                source = "DuckDuckGo Images",
                type = SearchResultType.PHOTO,
                snippet = sourcePage
            )
        }.distinctBy { it.url.lowercase().trimEnd('/') }.take(100)
    }

    private fun safeHttps(raw: String): String? {
        if (raw.isBlank()) return null
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.host.isNullOrBlank() || uri.userInfo != null || uri.port !in listOf(-1, 443)) return null
        return uri.toASCIIString()
    }

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"
}
