package ua.prime.facesearch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class OnlineFaceMatch(
    val result: SearchResultItem,
    val similarity: Double,
    val matchedFaceIndex: Int,
    val detectedFaceCount: Int,
    /** Best available source image URL, preferring the page's original image over a search thumbnail. */
    val displayImageUrl: String,
    val embedding: FloatArray,
    val faceQuality: Float
)

data class OnlineFaceScanReport(
    val matches: List<OnlineFaceMatch>,
    val candidatesReceived: Int,
    val photoCandidates: Int,
    val candidatesScanned: Int,
    val candidatesWithFaces: Int,
    val candidatesWithoutFaces: Int,
    val downloadFailures: Int,
    val analysisFailures: Int,
    val belowThreshold: Int,
    val skippedPages: Int,
    val bestSimilarity: Double?,
    val downloadFailureReasons: List<String> = emptyList(),
    val analyzedCandidateUrls: List<String> = emptyList(),
    val noFaceCandidateUrls: List<String> = emptyList()
)

/**
 * Downloads candidate image thumbnails from public search results, detects faces
 * with the on-device RetinaFace pipeline, and compares ArcFace embeddings locally.
 * Google Lens only discovers candidates; it never decides whether a face matches.
 */
object OnlineFaceMatcher {
    private const val MAX_IMAGE_BYTES = 8 * 1024 * 1024
    private const val MAX_IMAGE_DIMENSION = 4096
    private const val ANALYSIS_MAX_DIMENSION = 1280
    private const val DEFAULT_THRESHOLD = 0.50

    fun scan(
        context: Context,
        candidates: List<SearchResultItem>,
        queryEmbeddings: List<FloatArray>,
        threshold: Double = DEFAULT_THRESHOLD,
    ): OnlineFaceScanReport {
        require(queryEmbeddings.isNotEmpty()) { "На еталонному фото не виявлено облич." }
        require(threshold in 0.0..1.0) { "Поріг схожості має бути в діапазоні [0, 1]." }

        val photos = candidates.filter {
            it.type == SearchResultType.PHOTO && it.url.startsWith("https://", ignoreCase = true)
        }
        val skippedPages = candidates.count { it.type != SearchResultType.PHOTO }
        val matches = mutableListOf<OnlineFaceMatch>()
        var scanned = 0
        var withFaces = 0
        var withoutFaces = 0
        var downloadFailures = 0
        var analysisFailures = 0
        var belowThreshold = 0
        var bestSimilarity: Double? = null
        val downloadFailureReasons = mutableListOf<String>()
        val analyzedCandidateUrls = mutableListOf<String>()
        val noFaceCandidateUrls = mutableListOf<String>()

        for (candidate in photos) {
            var bitmap: Bitmap? = null
            var downloadedSuccessfully = false
            try {
                // Google Lens thumbnails are often heavily compressed. Prefer the
                // original image advertised by the public source page, then fall back
                // to the Lens thumbnail if the page cannot expose one.
                val originalUrl = candidate.snippet?.let(::resolveOriginalImageUrl)
                val preferredImageUrl = originalUrl?.takeIf { it != candidate.url } ?: candidate.url
                val actualImageUrl = if (preferredImageUrl != candidate.url) {
                    try {
                        bitmap = downloadCandidateBitmap(preferredImageUrl)
                        preferredImageUrl
                    } catch (_: Exception) {
                        bitmap = downloadCandidateBitmap(candidate.url)
                        candidate.url
                    }
                } else {
                    bitmap = downloadCandidateBitmap(candidate.url)
                    candidate.url
                }
                downloadedSuccessfully = true
                scanned++
                val analysis = LocalFaceAnalyzer.analyze(context.applicationContext, bitmap)
                analyzedCandidateUrls += candidate.url
                if (analysis.faces.isEmpty()) {
                    noFaceCandidateUrls += candidate.url
                    withoutFaces++
                    continue
                }
                withFaces++
                val best = bestMatch(queryEmbeddings, analysis.faces.map { it.embedding })
                if (best == null) {
                    analysisFailures++
                    continue
                }
                if (bestSimilarity == null || best.similarity > bestSimilarity!!) bestSimilarity = best.similarity
                if (best.similarity >= threshold) {
                    matches += OnlineFaceMatch(
                        result = candidate,
                        similarity = best.similarity,
                        matchedFaceIndex = best.candidateFaceIndex,
                        detectedFaceCount = analysis.faces.size,
                        displayImageUrl = actualImageUrl,
                        embedding = analysis.faces[best.candidateFaceIndex - 1].embedding,
                        faceQuality = analysis.faces[best.candidateFaceIndex - 1].confidence
                    )
                } else {
                    belowThreshold++
                }
            } catch (e: OutOfMemoryError) {
                if (downloadedSuccessfully) analysisFailures++ else {
                    downloadFailures++
                    if (downloadFailureReasons.size < 3) downloadFailureReasons += "Недостатньо пам’яті під час завантаження/декодування фото."
                }
            } catch (e: Exception) {
                if (downloadedSuccessfully) analysisFailures++ else {
                    downloadFailures++
                    if (downloadFailureReasons.size < 3) {
                        val reason = e.message?.replace(Regex("https?://\\S+"), "[посилання]")?.take(180)
                        downloadFailureReasons += reason?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                    }
                }
            } finally {
                bitmap?.recycle()
            }
        }

        return OnlineFaceScanReport(
            matches = matches.sortedByDescending { it.similarity },
            candidatesReceived = candidates.size,
            photoCandidates = photos.size,
            candidatesScanned = scanned,
            candidatesWithFaces = withFaces,
            candidatesWithoutFaces = withoutFaces,
            downloadFailures = downloadFailures,
            analysisFailures = analysisFailures,
            belowThreshold = belowThreshold,
            skippedPages = skippedPages,
            bestSimilarity = bestSimilarity,
            downloadFailureReasons = downloadFailureReasons,
            analyzedCandidateUrls = analyzedCandidateUrls,
            noFaceCandidateUrls = noFaceCandidateUrls
        )
    }

    /**
     * Explain the actual stage reached by the online scan. A missing match is not
     * evidence of a negative biometric result when candidate images were not analyzed.
     */
    internal fun diagnosticMessage(report: OnlineFaceScanReport, threshold: Double = DEFAULT_THRESHOLD): String {
        val best = report.bestSimilarity?.let { "${(it * 100).toInt()}%" } ?: "не обчислена"
        val thresholdLabel = "${(threshold * 100).toInt()}%"
        val outcome = when {
            report.matches.isNotEmpty() ->
                "Знайдено потенційних біометричних кандидатів: ${report.matches.size}."
            report.photoCandidates == 0 ->
                "Google Lens не надав фотографій для біометричної перевірки; отримано лише сторінки або порожній результат."
            report.candidatesScanned == 0 ->
                "Жодне кандидатне фото не вдалося завантажити й проаналізувати. Це не означає, що збігів немає." +
                    report.downloadFailureReasons.firstOrNull()?.let { " Причина зразка помилки: $it" }.orEmpty()
            report.analysisFailures == report.candidatesScanned ->
                "Фото завантажені, але аналіз усіх кандидатів завершився помилкою. Біометричний висновок неможливий."
            report.candidatesWithFaces == 0 ->
                "На успішно проаналізованих кандидатних фото облич не виявлено. Перевірте якість мініатюр і роботу детектора."
            report.belowThreshold > 0 ->
                "Обличчя в кандидатах виявлені, але найкраща косинусна схожість нижча за поріг. Позитивний збіг не підтверджено."
            else ->
                "Кандидатні фото проаналізовані, але недостатньо даних для підтвердження біометричного збігу."
        }
        return "$outcome Найвища косинусна схожість: $best; поріг показу: $thresholdLabel. Це технічна оцінка, не ймовірність особи."
    }

    internal data class BestMatch(val similarity: Double, val candidateFaceIndex: Int)

    internal fun bestMatch(
        queryEmbeddings: List<FloatArray>,
        candidateEmbeddings: List<FloatArray>
    ): BestMatch? {
        var best: BestMatch? = null
        for (index in candidateEmbeddings.indices) {
            val candidate = candidateEmbeddings[index]
            for (query in queryEmbeddings) {
                if (query.size != candidate.size) continue
                val similarity = LocalFaceAnalyzer.cosineSimilarity(query, candidate)
                if (best == null || similarity > best!!.similarity) {
                    best = BestMatch(similarity, index + 1)
                }
            }
        }
        return best
    }


    /**
     * Resolve og:image / twitter:image from a public HTTPS source page.
     * The page is read with a strict byte cap; only HTTPS image URLs are accepted.
     */
    private fun resolveOriginalImageUrl(rawPageUrl: String): String? {
        return try {
            val page = URL(rawPageUrl)
            if (!page.protocol.equals("https", true) || page.host.isBlank() || page.userInfo != null) return null
            val connection = (page.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 5_000
                readTimeout = 7_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0 PRIME-FACE-SEARCH/1.0")
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
            }
            try {
                if (connection.responseCode !in 200..299) return null
                if (!connection.contentType.orEmpty().contains("html", true)) return null
                val html = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val out = StringBuilder()
                    val buffer = CharArray(4096)
                    while (out.length < 1_500_000) {
                        val count = reader.read(buffer, 0, minOf(buffer.size, 1_500_000 - out.length))
                        if (count < 0) break
                        out.append(buffer, 0, count)
                    }
                    out.toString()
                }
                val tags = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(html)
                for (tag in tags) {
                    val attrs = Regex("""([\w:-]+)\s*=\s*["']([^"']*)["']""")
                        .findAll(tag.value)
                        .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    val key = (attrs["property"] ?: attrs["name"] ?: "").lowercase()
                    if (key == "og:image" || key == "twitter:image") {
                        val raw = attrs["content"]?.replace("&amp;", "&")?.trim().orEmpty()
                        if (raw.isNotBlank()) {
                            val image = URL(page, raw)
                            if (image.protocol.equals("https", true) && image.host.isNotBlank() && image.userInfo == null) {
                                return image.toString()
                            }
                        }
                    }
                }
                null
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun downloadCandidateBitmap(rawUrl: String): Bitmap {
        var current = URL(rawUrl)
        require(current.protocol.equals("https", ignoreCase = true) && current.host.isNotBlank() && current.userInfo == null) {
            "Недозволене посилання на зображення."
        }
        var redirects = 0
        var downloaded: ByteArray? = null
        while (downloaded == null) {
            val connection = (current.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12_000
                readTimeout = 18_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "PRIME-FACE-SEARCH/1.0")
                setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            }
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("Посилання на фото перенаправляє без адреси.")
                    if (++redirects > 4) throw IOException("Забагато перенаправлень для фото.")
                    val next = URL(current, location)
                    require(next.protocol.equals("https", ignoreCase = true) && next.userInfo == null) {
                        "Перенаправлення на незахищене посилання відхилено."
                    }
                    current = next
                    continue
                }
                if (code !in 200..299) throw IOException("Сервер зображення відповів HTTP $code.")
                val contentType = connection.contentType.orEmpty().substringBefore(';').trim()
                if (contentType.isNotBlank() && !contentType.startsWith("image/", ignoreCase = true)) {
                    throw IOException("Результат не є файлом зображення.")
                }
                val output = ByteArrayOutputStream()
                connection.inputStream.use { input ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_IMAGE_BYTES) throw IOException("Зображення перевищує ліміт 8 МБ.")
                        output.write(buffer, 0, count)
                    }
                }
                downloaded = output.toByteArray()
            } finally {
                connection.disconnect()
            }
        }
        val bytes = downloaded ?: throw IOException("Не вдалося завантажити кандидатне фото.")

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Не вдалося декодувати мініатюру зображення." }
        require(bounds.outWidth <= MAX_IMAGE_DIMENSION && bounds.outHeight <= MAX_IMAGE_DIMENSION) {
            "Розмір зображення перевищує допустимі 4096 × 4096 пікселів."
        }
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > ANALYSIS_MAX_DIMENSION) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        )
        return bitmap ?: throw IOException("Не вдалося декодувати мініатюру зображення.")
    }
}
