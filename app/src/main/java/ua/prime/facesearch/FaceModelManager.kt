package ua.prime.facesearch

import android.content.Context
import android.util.Log
import java.io.File
import java.security.MessageDigest

data class FaceModelStatus(
    val scrfdReady: Boolean,
    val adaFaceReady: Boolean,
    val totalBytes: Long,
    val error: String? = null
) {
    val ready: Boolean get() = scrfdReady && adaFaceReady
}

/** Installs the verified SCRFD-10G detector and AdaFace IR-50 recognizer locally. */
object FaceModelManager {
    private const val TAG = "FaceModelManager"

    private data class ModelSpec(
        val assetName: String,
        val fileName: String,
        val sha256: String
    )

    // TODO: Встановіть реальні SHA-256 після того, як файли будуть в assets
    private val detector = ModelSpec(
        assetName = "det_10g.onnx",
        fileName = "det_10g.onnx",
        sha256 = "5838f7fe053675b1c7a08b633df49e7af5495cee0493c7dcf6697200b85b5b91" 
    )
    private val recognizer = ModelSpec(
        assetName = "adaface_ir_50.onnx",
        fileName = "adaface_ir_50.onnx",
        sha256 = "9c0ae385d7362323c92d218de598d32e52a9130b78faac6a8a924091aca62c0b"
    )

    fun status(context: Context): FaceModelStatus {
        val detectorFile = File(modelDirectory(context), detector.fileName)
        val recognizerFile = File(modelDirectory(context), recognizer.fileName)
        val detectorReady = verifiedFile(detectorFile, detector)
        val recognizerReady = verifiedFile(recognizerFile, recognizer)
        
        val errorMsg = when {
            !detectorReady -> "Модель SCRFD-10G (det_10g.onnx) відсутня або пошкоджена (неправильний SHA-256)."
            !recognizerReady -> "Модель AdaFace IR-50 (adaface_ir_50.onnx) відсутня або пошкоджена (неправильний SHA-256)."
            else -> null
        }

        return FaceModelStatus(
            scrfdReady = detectorReady,
            adaFaceReady = recognizerReady,
            totalBytes = (if (detectorReady) detectorFile.length() else 0L) +
                (if (recognizerReady) recognizerFile.length() else 0L),
            error = errorMsg
        )
    }

    @Synchronized
    fun installBundledModels(context: Context): FaceModelStatus {
        val directory = modelDirectory(context)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Не вдалося створити приватне сховище моделей.")
        }
        installOne(context, File(directory, detector.fileName), detector)
        installOne(context, File(directory, recognizer.fileName), recognizer)
        return status(context).also {
            if (!it.ready) {
                Log.e(TAG, "Помилка встановлення моделей: ${it.error}")
            }
        }
    }

    fun detectorFile(context: Context): File = File(modelDirectory(context), detector.fileName)
    fun recognizerFile(context: Context): File = File(modelDirectory(context), recognizer.fileName)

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
        val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
        
        if (actualSha256 != spec.sha256) {
            Log.e(TAG, "Цілісність моделі ${spec.fileName} НЕ пройшла перевірку!")
            Log.e(TAG, "Очікувано: ${spec.sha256}")
            Log.e(TAG, "Фактично: $actualSha256")
            return false
        }
        
        return true
    }
}
