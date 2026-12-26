package ua.prime.facesearch

import android.content.Context
import java.io.File
import java.security.MessageDigest

data class FaceModelStatus(
    val yunetReady: Boolean,
    val arcFaceReady: Boolean,
    val totalBytes: Long,
    val error: String? = null
) {
    val ready: Boolean get() = yunetReady && arcFaceReady
}

/**
 * YuNet and InsightFace ArcFace MobileFaceNet weights are packaged as APK assets.
 * They are copied into app-private storage and SHA-256 verified before OpenCV loads them.
 */
object FaceModelManager {
    private data class ModelSpec(
        val assetName: String,
        val fileName: String,
        val expectedBytes: Long?,
        val sha256: String
    )

    private val yunet = ModelSpec(
        assetName = "face_detection_yunet_2023mar.onnx",
        fileName = "face_detection_yunet_2023mar.onnx",
        expectedBytes = 232589L,
        sha256 = "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4"
    )
    private val arcFace = ModelSpec(
        assetName = "w600k_mbf.onnx",
        fileName = "w600k_mbf.onnx",
        expectedBytes = null,
        sha256 = "9cc6e4a75f0e2bf0b1aed94578f144d15175f357bdc05e815e5c4a02b319eb4f"
    )

    fun status(context: Context): FaceModelStatus {
        val dir = modelDirectory(context)
        val yFile = File(dir, yunet.fileName)
        val aFile = File(dir, arcFace.fileName)
        val y = verifiedFile(yFile, yunet)
        val a = verifiedFile(aFile, arcFace)
        return FaceModelStatus(
            yunetReady = y,
            arcFaceReady = a,
            totalBytes = (if (y) yFile.length() else 0L) + (if (a) aFile.length() else 0L),
            error = if (y && a) null else "Вбудовані моделі YuNet / ArcFace ще не скопійовані або не пройшли перевірку."
        )
    }

    @Synchronized
    fun installBundledModels(context: Context): FaceModelStatus {
        val directory = modelDirectory(context)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Не вдалося створити приватне сховище моделей.")
        }
        installOne(context, File(directory, yunet.fileName), yunet)
        installOne(context, File(directory, arcFace.fileName), arcFace)
        val result = status(context)
        check(result.ready) { result.error ?: "Перевірка вбудованих моделей не пройдена." }
        return result
    }

    fun yunetFile(context: Context): File = File(modelDirectory(context), yunet.fileName)
    fun arcFaceFile(context: Context): File = File(modelDirectory(context), arcFace.fileName)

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
                "Вбудована модель ${spec.fileName} пошкоджена або має неправильну контрольну суму SHA-256."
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
        if (!file.isFile || (spec.expectedBytes != null && file.length() != spec.expectedBytes)) return false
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
