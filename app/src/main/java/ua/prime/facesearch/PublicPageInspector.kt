package ua.prime.facesearch

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit

enum class PublicMediaType { IMAGE, VIDEO }

data class PublicMediaLink(
    val url: String,
    val type: PublicMediaType,
    val thumbnailUrl: String = "",
    val title: String = ""
)

data class PublicPageMetadata(
    val finalUrl: String,
    val title: String,
    val description: String,
    val canonicalUrl: String,
    val contentType: String,
    val media: List<PublicMediaLink> = emptyList()
) {
    val images: List<PublicMediaLink> get() = media.filter { it.type == PublicMediaType.IMAGE }
    val videos: List<PublicMediaLink> get() = media.filter { it.type == PublicMediaType.VIDEO }
}

/**
 * Fetches metadata and discovers media references on public HTTPS HTML pages.
 * It does not bypass authentication, robots rules, paywalls, or access controls.
 * DNS is resolved and validated before each request, then pinned into OkHttp.
 */
object PublicPageInspector {
    private const val MAX_REDIRECTS = 4
    private const val MAX_BODY_BYTES = 2 * 1024 * 1024
    private const val MAX_DISCOVERED_IMAGES = 100
    private const val MAX_DISCOVERED_VIDEOS = 30
    private const val MAX_MEDIA_DOWNLOAD_BYTES = 15 * 1024 * 1024

    fun inspect(input: String): PublicPageMetadata {
        var current = validatePublicHttpsUrl(input)
        repeat(MAX_REDIRECTS + 1) { redirectCount ->
            val uri = current
            val dnsHost = uri.host.removePrefix("[").removeSuffix("]")
            val pinnedAddresses = resolvePublicAddresses(dnsHost)
            val client = OkHttpClient.Builder()
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        require(hostname.equals(dnsHost, ignoreCase = true)) {
                            "Спроба звернення до неперевіреного домену."
                        }
                        return pinnedAddresses
                    }
                })
                .proxy(Proxy.NO_PROXY)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .build()

            val request = Request.Builder()
                .url(uri.toASCIIString())
                .header("User-Agent", "PRIME-FACE-SEARCH/0.2 (public-page-media-discovery)")
                .header("Accept", "text/html,application/xhtml+xml")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (response.code in 300..399) {
                    if (redirectCount == MAX_REDIRECTS) {
                        throw IllegalStateException("Забагато перенаправлень.")
                    }
                    val location = response.header("Location")
                        ?: throw IllegalStateException("Сервер повернув перенаправлення без адреси.")
                    current = validatePublicHttpsUrl(uri.resolve(location).toString())
                    return@repeat
                }

                if (!response.isSuccessful) {
                    throw IllegalStateException("Сайт відповів кодом HTTP ${response.code}.")
                }

                val body = response.body ?: throw IllegalStateException("Сайт повернув порожню відповідь.")
                val mediaType = body.contentType()
                val contentType = mediaType?.toString().orEmpty()
                if (!mediaType?.subtype.equals("html", ignoreCase = true) &&
                    !mediaType?.subtype.equals("xhtml+xml", ignoreCase = true)
                ) {
                    throw IllegalStateException(
                        "Посилання веде не на HTML-сторінку (тип: ${contentType.ifBlank { "невідомий" }})."
                    )
                }
                val declaredLength = body.contentLength()
                if (declaredLength > MAX_BODY_BYTES) {
                    throw IllegalStateException("HTML-сторінка завелика для безпечного аналізу.")
                }

                val bytes = body.byteStream().use { stream ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_BODY_BYTES) {
                            throw IllegalStateException("HTML-сторінка перевищує ліміт 2 МБ.")
                        }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
                val charset = mediaType?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                val document = Jsoup.parse(String(bytes, charset), uri.toString())
                val finalUrl = response.request.url.toString()
                return PublicPageMetadata(
                    finalUrl = finalUrl,
                    title = document.title().trim(),
                    description = document.selectFirst("meta[name=description]")?.attr("content")?.trim().orEmpty(),
                    canonicalUrl = document.selectFirst("link[rel=canonical]")?.absUrl("href").orEmpty(),
                    contentType = contentType,
                    media = extractPublicMedia(document)
                )
            }
        }
        throw IllegalStateException("Не вдалося отримати сторінку.")
    }

    /**
     * Downloads one explicitly discovered public media URL with the same HTTPS,
     * DNS pinning and redirect validation used for page inspection.
     * Returns bytes and the server-declared content type; callers must still
     * decode/validate the media before displaying or persisting it.
     */
    fun downloadPublicMedia(input: String): Pair<ByteArray, String> {
        var current = validatePublicHttpsUrl(input)
        repeat(MAX_REDIRECTS + 1) { redirectCount ->
            val uri = current
            val dnsHost = uri.host.removePrefix("[").removeSuffix("]")
            val pinnedAddresses = resolvePublicAddresses(dnsHost)
            val client = OkHttpClient.Builder()
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        require(hostname.equals(dnsHost, ignoreCase = true)) {
                            "Спроба звернення до неперевіреного домену."
                        }
                        return pinnedAddresses
                    }
                })
                .proxy(Proxy.NO_PROXY)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(25, TimeUnit.SECONDS)
                .build()

            val request = Request.Builder()
                .url(uri.toASCIIString())
                .header("User-Agent", "PRIME-FACE-SEARCH/0.2 (public-media-fetch)")
                .header("Accept", "image/jpeg,image/png,image/webp,video/mp4,video/webm")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (response.code in 300..399) {
                    if (redirectCount == MAX_REDIRECTS) throw IllegalStateException("Забагато перенаправлень медіафайлу.")
                    val location = response.header("Location")
                        ?: throw IllegalStateException("Перенаправлення медіафайлу не містить адреси.")
                    current = validatePublicHttpsUrl(uri.resolve(location).toString())
                    return@repeat
                }
                if (!response.isSuccessful) throw IllegalStateException("Медіасервер відповів HTTP ${response.code}.")
                val body = response.body ?: throw IllegalStateException("Медіафайл порожній.")
                val type = body.contentType()?.let { "${it.type}/${it.subtype}".lowercase() }.orEmpty()
                require(type in setOf("image/jpeg", "image/png", "image/webp", "video/mp4", "video/webm")) {
                    "Непідтримуваний тип медіафайлу: ${type.ifBlank { "невідомий" }}."
                }
                val declaredLength = body.contentLength()
                require(declaredLength == -1L || declaredLength in 0..MAX_MEDIA_DOWNLOAD_BYTES.toLong()) {
                    "Медіафайл перевищує ліміт 15 МБ."
                }
                val output = ByteArrayOutputStream()
                body.byteStream().use { stream ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_MEDIA_DOWNLOAD_BYTES) { "Медіафайл перевищує ліміт 15 МБ." }
                        output.write(buffer, 0, count)
                    }
                }
                return output.toByteArray() to type
            }
        }
        throw IllegalStateException("Не вдалося завантажити медіафайл.")
    }

    internal fun extractPublicMedia(document: org.jsoup.nodes.Document): List<PublicMediaLink> {
        val images = linkedMapOf<String, PublicMediaLink>()
        val videos = linkedMapOf<String, PublicMediaLink>()
        fun safeAbsolute(raw: String): String? {
            if (raw.isBlank() || raw.startsWith("data:", true) || raw.startsWith("blob:", true)) return null
            val absolute = runCatching { URI(document.baseUri()).resolve(raw.trim()).normalize() }.getOrNull()
                ?: return null
            if (!absolute.scheme.equals("https", true) || absolute.host.isNullOrBlank() ||
                absolute.userInfo != null || absolute.port !in listOf(-1, 443)
            ) return null
            return absolute.toASCIIString()
        }
        fun addImage(raw: String, title: String = "") {
            val url = safeAbsolute(raw) ?: return
            if (images.size < MAX_DISCOVERED_IMAGES) images.putIfAbsent(
                url, PublicMediaLink(url, PublicMediaType.IMAGE, title = title)
            )
        }
        fun addVideo(raw: String, thumbnail: String = "", title: String = "") {
            val url = safeAbsolute(raw) ?: return
            if (videos.size < MAX_DISCOVERED_VIDEOS) videos.putIfAbsent(
                url, PublicMediaLink(url, PublicMediaType.VIDEO, safeAbsolute(thumbnail).orEmpty(), title)
            )
        }

        document.select("meta[property=og:image], meta[name=twitter:image], meta[property=og:image:url]")
            .forEach { addImage(it.attr("content")) }
        document.select("meta[property=og:video], meta[property=og:video:url], meta[name=twitter:player:stream]")
            .forEach { addVideo(it.attr("content"), title = document.title()) }
        document.select("img[src], img[data-src], img[data-original], img[srcset], source[srcset]")
            .forEach { element ->
                val raw = sequenceOf(element.attr("src"), element.attr("data-src"), element.attr("data-original"))
                    .firstOrNull { it.isNotBlank() }
                if (raw != null) addImage(raw, element.attr("alt"))
                element.attr("srcset").split(",").map { it.trim().substringBefore(' ').trim() }
                    .filter { it.isNotBlank() }.forEach { addImage(it, element.attr("alt")) }
            }
        document.select("video[src], video[poster], video source[src], source[type^=video]")
            .forEach { element ->
                val src = element.attr("src")
                if (src.isNotBlank()) addVideo(src, element.attr("poster"), element.attr("title"))
                else if (element.tagName() == "video") {
                    val poster = safeAbsolute(element.attr("poster"))
                    if (poster != null) addImage(poster, element.attr("title"))
                }
            }
        return images.values.toList() + videos.values.toList()
    }

    private fun validatePublicHttpsUrl(value: String): URI {
        val uri = runCatching { URI(value.trim()).normalize() }
            .getOrElse { throw IllegalArgumentException("Некоректне посилання.") }
        require(uri.scheme.equals("https", ignoreCase = true)) {
            "Для захищеного аналізу дозволені лише HTTPS-посилання."
        }
        val host = uri.host?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("У посиланні немає коректного домену.")
        require(uri.userInfo == null) { "Посилання з логіном або паролем не підтримуються." }
        require(uri.port == -1 || uri.port == 443) { "Дозволено лише стандартний HTTPS-порт 443." }
        require(uri.rawAuthority?.contains("%") != true) { "Некоректне кодування домену." }
        return uri
    }

    private fun resolvePublicAddresses(host: String): List<InetAddress> {
        val addresses = runCatching { InetAddress.getAllByName(host).toList() }
            .getOrElse { throw IllegalStateException("Не вдалося визначити адресу сайту.") }
        if (addresses.isEmpty() || addresses.any { !isGloballyRoutable(it) }) {
            throw IllegalArgumentException("Доступ до локальних, приватних або зарезервованих мережевих адрес заборонено.")
        }
        return addresses
    }

    internal fun isGloballyRoutable(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) return false

        val bytes = address.address
        if (address is Inet4Address) {
            val a = bytes[0].toInt() and 0xff
            val b = bytes[1].toInt() and 0xff
            return when {
                a == 0 || a == 10 || a == 127 -> false
                a == 100 && b in 64..127 -> false
                a == 169 && b == 254 -> false
                a == 172 && b in 16..31 -> false
                a == 192 && b == 0 -> false
                a == 192 && b == 88 && (bytes[2].toInt() and 0xff) == 99 -> false
                a == 192 && b == 168 -> false
                a == 198 && b in 18..19 -> false
                a == 198 && b == 51 -> false
                a == 203 && b == 0 -> false
                a >= 224 -> false
                else -> true
            }
        }

        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        val third = bytes[2].toInt() and 0xff
        val fourth = bytes[3].toInt() and 0xff
        if (first !in 0x20..0x3f) return false
        if (first == 0x20 && second == 0x01) {
            if (third == 0x0d && fourth == 0xb8) return false
            if (third == 0x00 && fourth <= 0x01) return false
        }
        if (first == 0x20 && second == 0x02) return false
        if (first == 0x00 && second == 0x64 && third == 0xff && fourth == 0x9b) return false
        if (first == 0x00 && second == 0x64 && third == 0xff && fourth == 0x9b &&
            (bytes[4].toInt() and 0xff) == 0x00 && (bytes[5].toInt() and 0xff) == 0x01
        ) return false
        return true
    }
}
