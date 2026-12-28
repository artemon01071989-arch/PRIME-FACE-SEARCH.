package ua.prime.facesearch

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class TermSearchItem(
    val title: String,
    val url: String,
    val snippet: String,
    val engine: String
)

data class TermSearchResponse(
    val items: List<TermSearchItem>,
    val providers: List<String>,
    val total: Int
)

/**
 * Optional bridge to the user's separately installed TermSearch server.
 * The server remains local in Termux; no cloud account or paid API is used.
 */
object TermSearchClient {
    private const val DEFAULT_BASE_URL = "http://localhost:3000"
    private const val CONNECT_TIMEOUT_MS = 3_500
    private const val READ_TIMEOUT_MS = 15_000
    // Keep URL validation on java.net.URL.ref (the Java API name for a fragment).

    fun health(baseUrl: String = DEFAULT_BASE_URL): List<String> {
        val json = getJson(baseUrl, "/api/health")
        require(json.optString("status") == "ok") { "TermSearch повернув неочікуваний статус." }
        return json.optJSONArray("providers")?.let { array ->
            (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf(String::isNotBlank) }
        } ?: emptyList()
    }

    fun search(query: String, baseUrl: String = DEFAULT_BASE_URL): TermSearchResponse {
        require(query.isNotBlank()) { "Введіть пошуковий запит." }
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val json = getJson(baseUrl, "/api/search?q=$encoded&cat=web&lang=en-US&safe=1")
        val array = json.optJSONArray("results")
        val items = if (array == null) emptyList() else (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val url = item.optString("url")
            if (!url.startsWith("https://") && !url.startsWith("http://")) return@mapNotNull null
            TermSearchItem(
                title = item.optString("title").ifBlank { url },
                url = url,
                snippet = item.optString("snippet"),
                engine = item.optString("engine")
            )
        }.take(60)
        val providersArray = json.optJSONArray("providers")
        val providers = if (providersArray == null) emptyList() else
            (0 until providersArray.length()).mapNotNull { providersArray.optString(it).takeIf(String::isNotBlank) }
        return TermSearchResponse(items, providers, json.optInt("total", items.size))
    }

    private fun getJson(baseUrl: String, path: String): JSONObject {
        val normalized = baseUrl.trim().trimEnd('/')
        val base = URL(normalized)
        require(base.protocol == "http" && base.host.equals("localhost", ignoreCase = true) &&
            base.userInfo == null && base.query == null && base.ref == null) {
            "Для локального TermSearch використовуйте http://localhost:3000 (сервер працює лише на телефоні)."
        }
        val connection = (URL(normalized + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("TermSearch HTTP $code. Перевірте, чи запущений сервер.")
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return JSONObject(body)
        } finally {
            connection.disconnect()
        }
    }
}
