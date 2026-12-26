package ua.prime.facesearch

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import java.io.File

/**
 * System diagnostics data.
 */
data class DeviceDiagnostics(
    val deviceModel: String,
    val androidVersion: String,
    val sdkInt: Int,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val usedRamMb: Long,
    val freeStorageMb: Long,
    val totalStorageMb: Long,
    val thermalStatus: String,
    val cpuInfo: String
)

/**
 * App-level diagnostics.
 */
data class AppDiagnostics(
    val retinaFaceReady: Boolean,
    val arcFaceReady: Boolean,
    val onnxRuntimeAvailable: Boolean,
    val indexedPhotoCount: Int,
    val indexedFaceCount: Int,
    val searchSourceCount: Int,
    val errors: List<String>
) {
    @Deprecated("Use retinaFaceReady")
    val yunetReady: Boolean get() = retinaFaceReady
    @Deprecated("Use arcFaceReady")
    val sfaceReady: Boolean get() = arcFaceReady
    @Deprecated("Use onnxRuntimeAvailable")
    val openCvAvailable: Boolean get() = onnxRuntimeAvailable
}

/**
 * Collects real device and app diagnostics. Does not fabricate unavailable metrics.
 */
object DiagnosticsManager {

    fun collectDevice(context: Context): DeviceDiagnostics {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val statFs = StatFs(Environment.getDataDirectory().path)
        val totalStorage = statFs.totalBytes / (1024 * 1024)
        val freeStorage = statFs.availableBytes / (1024 * 1024)

        val thermalStatus = try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            "Thermal status: ${pm.currentThermalStatus}"
        } catch (e: Exception) {
            "Термальні дані недоступні на цьому пристрої"
        }

        return DeviceDiagnostics(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidVersion = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            totalRamMb = memInfo.totalMem / (1024 * 1024),
            availableRamMb = memInfo.availMem / (1024 * 1024),
            usedRamMb = (memInfo.totalMem - memInfo.availMem) / (1024 * 1024),
            freeStorageMb = freeStorage,
            totalStorageMb = totalStorage,
            thermalStatus = thermalStatus,
            cpuInfo = Build.HARDWARE
        )
    }

    fun collectApp(context: Context, library: PhotoLibrary?): AppDiagnostics {
        val modelStatus = FaceModelManager.status(context)
        val errors = mutableListOf<String>()
        if (!modelStatus.retinaFaceReady) errors.add("RetinaFace модель відсутня")
        if (!modelStatus.arcFaceReady) errors.add("ArcFace модель відсутня")

        return AppDiagnostics(
            retinaFaceReady = modelStatus.retinaFaceReady,
            arcFaceReady = modelStatus.arcFaceReady,
            onnxRuntimeAvailable = try { ai.onnxruntime.OrtEnvironment.getEnvironment(); true } catch (e: Exception) { false },
            indexedPhotoCount = library?.indexedPhotos()?.size ?: 0,
            indexedFaceCount = library?.photos?.sumOf { it.faceCount } ?: 0,
            searchSourceCount = SearchAggregator.sources.size,
            errors = errors
        )
    }
}
