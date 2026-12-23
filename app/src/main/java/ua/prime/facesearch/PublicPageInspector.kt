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

data class PublicPageMetadata(
    val finalUrl: String,
    val title: String,
    val description: String,
    val canonicalUrl: String,
    val contentType: String
)

/**
 * Fetches metadata from public HTTPS HTML pages only.
 *
 * DNS is resolved and validated before each request, then the validated
 * addresses are pinned into OkHttp's Dns implementation for that request.
 * Redirects are handled manually so every destination is revalidated.
 */
object PublicPageInspector {
    private const val MAX_REDIRECTS = 4
    private const val MAX_BODY_BYTES = 2 * 1024 * 1024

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
                .header("User-Agent", "PRIME-FACE-SEARCH/0.1 (public-page-metadata)")
                .header("Accept", "text/html")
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
                    contentType = contentType
                )
            }
        }
        throw IllegalStateException("Не вдалося отримати сторінку.")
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

        // Accept only global-unicast IPv6 (2000::/3), excluding special-purpose
        // transition/translation ranges that can encode or route to IPv4 targets.
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        val third = bytes[2].toInt() and 0xff
        val fourth = bytes[3].toInt() and 0xff
        if (first !in 0x20..0x3f) return false

        // Documentation (2001:db8::/32), protocol assignments (2001::/23),
        // 6to4 (2002::/16), and well-known NAT64 (64:ff9b::/96).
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
