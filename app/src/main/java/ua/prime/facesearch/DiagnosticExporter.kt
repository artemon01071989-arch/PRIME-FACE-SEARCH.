package ua.prime.facesearch

import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.io.File

/**
 * Exports diagnostic reports as TXT or JSON and shares via Android Share Sheet.
 * Does NOT include photos, embeddings, passwords, tokens, or private data.
 */
object DiagnosticExporter {

    fun toText(device: DeviceDiagnostics, app: AppDiagnostics): String {
        return buildString {
            appendLine("=== PRIME FACE SEARCH — ДІАГНОСТИЧНИЙ ЗВІТ ===")
            appendLine("Дата: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(java.util.Date())}")
            appendLine()
            appendLine("--- ПРИСТРІЙ ---")
            appendLine("Модель: ${device.deviceModel}")
            appendLine("Android: ${device.androidVersion} (API ${device.sdkInt})")
            appendLine("RAM: ${device.usedRamMb} MB використано / ${device.totalRamMb} MB всього")
            appendLine("Доступно RAM: ${device.availableRamMb} MB")
            appendLine("Сховище: ${device.freeStorageMb} MB вільно / ${device.totalStorageMb} MB всього")
            appendLine("Thermal: ${device.thermalStatus}")
            appendLine("CPU: ${device.cpuInfo}")
            appendLine()
            appendLine("--- ПРОГРАМА ---")
            appendLine("RetinaFace: ${if (app.retinaFaceReady) "готова" else "відсутня"}")
            appendLine("ArcFace: ${if (app.arcFaceReady) "готова" else "відсутня"}")
            appendLine("ONNX Runtime: ${if (app.onnxRuntimeAvailable) "доступний" else "недоступний"}")
            appendLine("Проіндексовано фото: ${app.indexedPhotoCount}")
            appendLine("Проіндексовано облич: ${app.indexedFaceCount}")
            appendLine("Пошукових джерел: ${app.searchSourceCount}")
            if (app.errors.isNotEmpty()) {
                appendLine("Помилки:")
                app.errors.forEach { appendLine("  - $it") }
            }
            appendLine()
            appendLine("=== КІНЕЦЬ ЗВІТУ ===")
        }
    }

    fun toJson(device: DeviceDiagnostics, app: AppDiagnostics): String {
        val json = JSONObject()
        val deviceJson = JSONObject()
        deviceJson.put("model", device.deviceModel)
        deviceJson.put("androidVersion", device.androidVersion)
        deviceJson.put("sdkInt", device.sdkInt)
        deviceJson.put("totalRamMb", device.totalRamMb)
        deviceJson.put("availableRamMb", device.availableRamMb)
        deviceJson.put("usedRamMb", device.usedRamMb)
        deviceJson.put("freeStorageMb", device.freeStorageMb)
        deviceJson.put("totalStorageMb", device.totalStorageMb)
        deviceJson.put("thermalStatus", device.thermalStatus)
        deviceJson.put("cpu", device.cpuInfo)
        json.put("device", deviceJson)

        val appJson = JSONObject()
        appJson.put("retinaFaceReady", app.retinaFaceReady)
        appJson.put("arcFaceReady", app.arcFaceReady)
        appJson.put("onnxRuntimeAvailable", app.onnxRuntimeAvailable)
        appJson.put("indexedPhotoCount", app.indexedPhotoCount)
        appJson.put("indexedFaceCount", app.indexedFaceCount)
        appJson.put("searchSourceCount", app.searchSourceCount)
        appJson.put("errors", org.json.JSONArray(app.errors))
        json.put("app", appJson)

        json.put("timestamp", System.currentTimeMillis())
        return json.toString(2)
    }

    fun exportToFile(context: Context, content: String, fileName: String): File {
        val file = File(context.cacheDir, fileName)
        file.writeText(content)
        return file
    }

    fun createShareIntent(context: Context, file: File): Intent {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = if (file.name.endsWith(".json")) "application/json" else "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "PRIME FACE SEARCH — Діагностичний звіт")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
