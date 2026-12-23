package ua.prime.facesearch

import android.content.Context
import java.io.File
import java.security.MessageDigest

data class FaceModelStatus(
    val yunetReady: Boolean,
    val sfaceReady: Boolean,
    val totalBytes: Long,
    val error: String? = null
) {
    val ready: Boolean get() = yunetReady && sfaceReady
}

/**
 * Models are shipped inside the APK assets. No runtime network access or download UI.
 * The first launch copies the packaged assets into app-private storage because OpenCV
 * FaceDetectorYN / FaceRecognizerSF require filesystem paths.
 */
object FaceModelManager {
    private data class ModelSpec(
        val assetName: String,
        val fileName: String,
        val expectedBytes: Long,
        val sha256: String
    )

    private val yunet = ModelSpec(
        assetName = "face_detection_yunet_2023mar.onnx",
        fileName = "face_detection_yunet_2023mar.onnx",
        expectedBytes = 232589L,
        sha256 = "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4"
    )
    private val sface = ModelSpec(
        assetName = "face_recognition_sface_2021dec_int8bq.onnx",
        fileName = "face_recognition_sface_2021dec_int8bq.onnx",
        expectedBytes = 10667852L,
        sha256 = "fb143eea07838aa532d1c95df5f69899974ea0140e1fba05e94204be13ed74ee"
    )

    fun status(context: Context): FaceModelStatus {
        val dir = modelDirectory(context)
        val y = verifiedFile(File(dir, yunet.fileName), yunet)
        val s = verifiedFile(File(dir, sface.fileName), sface)
        return FaceModelStatus(
            yunetReady = y,
            sfaceReady = s,
            totalBytes = (if (y) yunet.expectedBytes else 0L) + (if (s) sface.expectedBytes else 0L),
            error = if (y && s) null else "Вбудовані моделі ще не скопійовані або не пройшли перевірку."
        )
    }

    @Synchronized
    fun installBundledModels(context: Context): FaceModelStatus {
        val directory = modelDirectory(context)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Не вдалося створити приватне сховище моделей.")
        }
        installOne(context, File(directory, yunet.fileName), yunet)
        installOne(context, File(directory, sface.fileName), sface)
        val result = status(context)
        check(result.ready) { result.error ?: "Перевірка вбудованих моделей не пройдена." }
        return result
    }

    fun yunetFile(context: Context): File = File(modelDirectory(context), yunet.fileName)
    fun sfaceFile(context: Context): File = File(modelDirectory(context), sface.fileName)

    private fun modelDirectory(context: Context) = File(context.filesDir, "face_models")

    private fun installOne(context: Context, destination: File, spec: ModelSpec) {
        if (verifiedFile(destination, spec)) return
        val temporary = File(destination.parentFile, destination.name + ".tmp")
        temporary.delete()
        try {
            context.assets.open(spec.assetName).use { input ->
                temporary.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            check(verifiedFile(temporary, spec)) {
                "Вбудована модель ${spec.fileName} пошкоджена або має неправильну контрольну суму."
            }
            if (destination.exists() && !destination.delete()) {
                throw IllegalStateException("Не вдалося замінити файл моделі ${spec.fileName}.")
            }
            if (!temporary.renameTo(destination)) {
                throw IllegalStateException("Не вдалося встановити модель ${spec.fileName}.")
            }
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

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
}
