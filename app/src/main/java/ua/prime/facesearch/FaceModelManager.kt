package ua.prime.facesearch

import android.content.Context
import java.io.File
import java.security.MessageDigest

data class FaceModelStatus(
    val retinaFaceReady: Boolean,
    val arcFaceReady: Boolean,
    val totalBytes: Long,
    val error: String? = null
) {
    val ready: Boolean get() = retinaFaceReady && arcFaceReady
}

/** Installs verified RetinaFace MobileNet and InsightFace ArcFace ONNX assets locally. */
object FaceModelManager {
    private data class ModelSpec(
        val assetName: String,
        val fileName: String,
        val sha256: String
    )

    private val retinaFace = ModelSpec(
        assetName = "retinaface_mv1_0.25.onnx",
        fileName = "retinaface_mv1_0.25.onnx",
        sha256 = "b7a7acab55e104dce6f32cdfff929bd83946da5cd869b9e2e9bdffafd1b7e4a5"
    )
    private val arcFace = ModelSpec(
        assetName = "w600k_mbf.onnx",
        fileName = "w600k_mbf.onnx",
        sha256 = "9cc6e4a75f0e2bf0b1aed94578f144d15175f357bdc05e815e5c4a02b319eb4f"
    )

    fun status(context: Context): FaceModelStatus {
        val detector = File(modelDirectory(context), retinaFace.fileName)
        val recognizer = File(modelDirectory(context), arcFace.fileName)
        val detectorReady = verifiedFile(detector, retinaFace)
        val recognizerReady = verifiedFile(recognizer, arcFace)
        return FaceModelStatus(
            retinaFaceReady = detectorReady,
            arcFaceReady = recognizerReady,
            totalBytes = (if (detectorReady) detector.length() else 0L) +
                (if (recognizerReady) recognizer.length() else 0L),
            error = if (detectorReady && recognizerReady) null
                else "Вбудовані моделі RetinaFace / ArcFace ще не встановлені або не пройшли SHA-256 перевірку."
        )
    }

    @Synchronized
    fun installBundledModels(context: Context): FaceModelStatus {
        val directory = modelDirectory(context)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Не вдалося створити приватне сховище моделей.")
        }
        installOne(context, File(directory, retinaFace.fileName), retinaFace)
        installOne(context, File(directory, arcFace.fileName), arcFace)
        return status(context).also {
            check(it.ready) { it.error ?: "Перевірка ONNX-моделей не пройдена." }
        }
    }

    fun retinaFaceFile(context: Context): File = File(modelDirectory(context), retinaFace.fileName)
    fun arcFaceFile(context: Context): File = File(modelDirectory(context), arcFace.fileName)

    /** SHA-256 pinned for the ArcFace ONNX file and verified during installation. */
    fun getArcFaceSha256(): String = arcFace.sha256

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
                "Модель ${spec.fileName} пошкоджена або має неправильну SHA-256."
            }
            if (destination.exists() && !destination.delete()) {
                throw IllegalStateException("Не вдалося замінити файл моделі ${spec.fileName}.")
            }
            check(temporary.renameTo(destination)) {
                "Не вдалося встановити модель ${spec.fileName}."
            }
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

    private fun verifiedFile(file: File, spec: ModelSpec): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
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
