package ua.prime.facesearch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import ua.prime.facesearch.pipeline.FacePipeline
import ua.prime.facesearch.pipeline.ScrfdDetection
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.pow
import kotlin.random.Random

/**
 * Analytical module for public image search results.
 * Detects faces in fetched images to assess visual utility.
 */
object PublicImageSearch {

    data class PublicSearchResult(
        val url: String,
        val pageUrl: String,
        val pageTitle: String,
        val source: String,
        val thumbnail: Bitmap?,
        val faces: List<ScrfdDetection>,
        val similarity: Double? = null,
        val faceCount: Int = faces.size
    )

    /**
     * Downloads real reverse-image candidates and compares their face embeddings
     * against the already-created reference embeddings on this Android device.
     * Only candidates above [threshold] are returned.
     */
    suspend fun compareCandidates(
        candidates: List<SearchResultItem>,
        referenceEmbeddings: List<FloatArray>,
        context: Context,
        threshold: Double = 0.50,
        maxCandidates: Int = 50
    ): List<PublicSearchResult> = withContext(Dispatchers.IO) {
        require(referenceEmbeddings.isNotEmpty()) { "На еталонному фото не знайдено біометричних векторів." }
        require(threshold in -1.0..1.0) { "Некоректний поріг біометричної схожості." }
        require(maxCandidates in 1..100) { "Кількість кандидатів має бути від 1 до 100." }

        candidates.asSequence()
            .filter { it.type == SearchResultType.PHOTO && it.url.startsWith("https://", ignoreCase = true) }
            .distinctBy { it.url.lowercase() }
            .take(maxCandidates)
            .mapNotNull { candidate ->
                var bitmap: Bitmap? = null
                try {
                    bitmap = downloadFaceBitmap(candidate.url)
                    val analysis = LocalFaceAnalyzer.analyze(context.applicationContext, bitmap)
                    if (analysis.faces.isEmpty()) {
                        null
                    } else {
                        val best = referenceEmbeddings.maxOf { reference ->
                            analysis.faces.maxOf { found ->
                                LocalFaceAnalyzer.cosineSimilarity(reference, found.embedding)
                            }
                        }
                        if (best < threshold) {
                            null
                        } else {
                            val scale = minOf(1.0, 480.0 / maxOf(bitmap.width, bitmap.height))
                            val preview = if (scale < 1.0) {
                                Bitmap.createScaledBitmap(
                                    bitmap,
                                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                                    true
                                )
                            } else {
                                bitmap.copy(Bitmap.Config.RGB_565, false)
                            }
                            PublicSearchResult(
                                url = candidate.url,
                                pageUrl = candidate.snippet.orEmpty(),
                                pageTitle = candidate.title,
                                source = candidate.source,
                                thumbnail = preview,
                                faces = analysis.faces.map { face ->
                                    ScrfdDetection(
                                        face.x,
                                        face.y,
                                        face.x + face.width,
                                        face.y + face.height,
                                        face.confidence,
                                        emptyList()
                                    )
                                },
                                similarity = best,
                                faceCount = analysis.faces.size
                            )
                        }
                    }
                } catch (_: Exception) {
                    null
                } finally {
                    bitmap?.takeIf { !it.isRecycled }?.recycle()
                }
            }
            .toList()
            .sortedByDescending { it.similarity ?: Double.NEGATIVE_INFINITY }
    }

    suspend fun searchAndAnalyze(query: String, context: Context): List<PublicSearchResult> {
        return withContext(Dispatchers.IO) {
            val results = mutableListOf<PublicSearchResult>()
            try {
                val searchUrl = "https://www.google.com/search?q=${java.net.URLEncoder.encode(query, "UTF-8")}&tbm=isch"
                val doc = Jsoup.connect(searchUrl)
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/91.0.4472.124 Safari/537.36")
                    .get()
                
                doc.select("div[data-ri]").take(10).forEach { element ->
                    val img = element.select("img").first() ?: return@forEach
                    val src = img.attr("src")
                    val pageUrl = element.select("a").attr("href")
                    
                    if (src.startsWith("http")) {
                        results.add(PublicSearchResult(
                            url = src,
                            pageUrl = if (pageUrl.startsWith("http")) pageUrl else "https://www.google.com$pageUrl",
                            pageTitle = "Знайдене зображення",
                            source = "Google Images",
                            thumbnail = null,
                            faces = emptyList()
                        ))
                    }
                }
            } catch (e: Exception) {
                // Log and continue
            }

            results.mapNotNull { item ->
                val bitmap = downloadWithRetry(item.url) ?: return@mapNotNull null
                try {
                    val analysis = LocalFaceAnalyzer.analyze(context, bitmap)
                    item.copy(
                        thumbnail = bitmap,
                        faces = analysis.faces.map { face ->
                            ScrfdDetection(
                                face.x,
                                face.y,
                                face.x + face.width,
                                face.y + face.height,
                                face.confidence,
                                emptyList()
                            )
                        }
                    )
                } catch (e: Exception) {
                    bitmap.recycle()
                    null
                }
            }
        }
    }

    private suspend fun downloadWithRetry(url: String): Bitmap? = withContext(Dispatchers.IO) {
        var attempt = 0
        val maxAttempts = 3
        while (attempt < maxAttempts) {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 30_000
                val responseCode = connection.responseCode
                if (responseCode == HttpURLConnection.HTTP_OK) {
                    return@withContext BitmapFactory.decodeStream(connection.inputStream)
                } else if (responseCode == 429) {
                    val retryAfter = connection.getHeaderField("Retry-After")?.toLongOrNull() ?: (2.0.pow(attempt.toDouble()).toLong() + Random.nextLong(0, 1000))
                    Thread.sleep(maxOf(0, retryAfter) * 1000)
                } else {
                    return@withContext null
                }
            } finally {
                connection.disconnect()
            }
            attempt++
        }
        null
    }
}
