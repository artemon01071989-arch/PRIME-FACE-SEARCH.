package ua.prime.facesearch

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class FaceModelStatus(
    val yunetReady: Boolean,
    val sfaceReady: Boolean,
    val totalBytes: Long
) {
    val ready: Boolean get() = yunetReady && sfaceReady
}

object FaceModelManager {
    private data class ModelSpec(
        val fileName: String,
        val url: String,
        val expectedBytes: Long,
        val sha256: String
    )

    private val yunet = ModelSpec(
        fileName = "face_detection_yunet_2023mar.onnx",
        url = "https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/face_detection_yunet/face_detection_yunet_2023mar.onnx",
        expectedBytes = 232589L,
        sha256 = "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4"
    )

    private val sface = ModelSpec(
        fileName = "face_recognition_sface_2021dec_int8bq.onnx",
        url = "https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/face_recognition_sface/face_recognition_sface_2021dec_int8bq.onnx",
        expectedBytes = 10667852L,
        sha256 = "fb143eea07838aa532d1c95df5f69899974ea0140e1fba05e94204be13ed74ee"
    )

    fun status(context: Context): FaceModelStatus {
        val dir = modelDirectory(context)
        val y = verifiedFile(File(dir, yunet.fileName), yunet)
        val s = verifiedFile(File(dir, sface.fileName), sface)
        return FaceModelStatus(y, s, (if (y) yunet.expectedBytes else 0L) + (if (s) sface.expectedBytes else 0L))
    }

    fun ensureModels(
        context: Context,
        onProgress: (modelName: String, downloaded: Long, total: Long) -> Unit = { _, _, _ -> }
    ): FaceModelStatus {
        val directory = modelDirectory(context)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Не вдалося створити приватну папку моделей.")
        }
        downloadIfNeeded(File(directory, yunet.fileName), yunet, onProgress)
        downloadIfNeeded(File(directory, sface.fileName), sface, onProgress)
        return status(context)
    }

    fun yunetFile(context: Context): File = File(modelDirectory(context), yunet.fileName)
    fun sfaceFile(context: Context): File = File(modelDirectory(context), sface.fileName)

    private fun modelDirectory(context: Context): File = File(context.filesDir, "face_models")

    private fun verifiedFile(file: File, spec: ModelSpec): Boolean {
        if (!file.isFile || file.length() != spec.expectedBytes) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == spec.sha256
    }

    private fun downloadIfNeeded(
        destination: File,
        spec: ModelSpec,
        onProgress: (String, Long, Long) -> Unit
    ) {
        if (verifiedFile(destination, spec)) return
        destination.delete()
        val temporary = File(destination.parentFile, destination.name + ".part")
        temporary.delete()
        val allowedHosts = setOf("raw.githubusercontent.com", "media.githubusercontent.com", "objects.githubusercontent.com", "github.com")
        var currentUrl = spec.url
        var connection: HttpURLConnection? = null
        try {
            repeat(5) { redirectIndex ->
                val url = URL(currentUrl)
                require(url.protocol == "https" && url.host in allowedHosts) {
                    "Модель перенаправлено на неперевірений сервер."
                }
                connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "PRIME-FACE-SEARCH/0.1")
                }
                val code = connection!!.responseCode
                if (code in 300..399) {
                    val location = connection!!.getHeaderField("Location")
                        ?: throw IllegalStateException("Сервер моделі повернув порожнє перенаправлення.")
                    if (redirectIndex == 4) throw IllegalStateException("Забагато перенаправлень під час завантаження моделі.")
                    currentUrl = URL(url, location).toString()
                    connection!!.disconnect()
                    connection = null
                } else {
                    if (code !in 200..299) throw IllegalStateException("Не вдалося завантажити модель: HTTP $code.")
                    val digest = MessageDigest.getInstance("SHA-256")
                    var written = 0L
                    connection!!.inputStream.buffered().use { input ->
                        temporary.outputStream().buffered().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                written += count
                                if (written > spec.expectedBytes) {
                                    throw IllegalStateException("Файл моделі більший за очікуваний розмір.")
                                }
                                digest.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                                onProgress(spec.fileName, written, spec.expectedBytes)
                            }
                        }
                    }
                    if (written != spec.expectedBytes) {
                        throw IllegalStateException("Завантажено неповний файл моделі ($written байт).")
                    }
                    val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                    if (actualHash != spec.sha256) {
                        throw IllegalStateException("Контрольна сума моделі не збігається.")
                    }
                    if (!temporary.renameTo(destination)) {
                        destination.outputStream().use { output -> temporary.inputStream().use { it.copyTo(output) } }
                        temporary.delete()
                    }
                    return
                }
            }
            throw IllegalStateException("Не вдалося отримати модель.")
        } catch (error: Exception) {
            temporary.delete()
            throw error
        } finally {
            connection?.disconnect()
        }
    }
}
