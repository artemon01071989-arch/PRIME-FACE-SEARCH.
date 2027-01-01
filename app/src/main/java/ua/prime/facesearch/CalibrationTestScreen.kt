package ua.prime.facesearch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import kotlin.math.max

private data class CalibrationPhaseResult(
    val faceCount: Int,
    val averageConfidence: Double?,
    val elapsedMillis: Long,
    val pairSimilarities: List<Double>
)

private data class CalibrationComparisonResult(
    val timestampMillis: Long,
    val photoCount: Int,
    val baseline: CalibrationPhaseResult,
    val candidate: CalibrationPhaseResult,
    val baselineProfile: String,
    val candidateProfile: String,
    val baselineThreshold: Double,
    val candidateThreshold: Double
)

private object CalibrationHistoryStore {
    private const val PREFS = "prime_calibration_history"
    private const val KEY = "runs"
    private const val LIMIT = 20

    fun load(context: Context): List<CalibrationComparisonResult> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { index -> fromJson(array.getJSONObject(index)) }
        }.getOrDefault(emptyList())
    }

    fun add(context: Context, result: CalibrationComparisonResult) {
        val existing = load(context).toMutableList()
        existing.add(0, result)
        val array = JSONArray()
        existing.take(LIMIT).forEach { array.put(toJson(it)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    private fun phaseJson(value: CalibrationPhaseResult) = JSONObject().apply {
        put("faceCount", value.faceCount)
        put("averageConfidence", value.averageConfidence ?: JSONObject.NULL)
        put("elapsedMillis", value.elapsedMillis)
        put("pairSimilarities", JSONArray().apply { value.pairSimilarities.forEach { put(it) } })
    }

    private fun toJson(value: CalibrationComparisonResult) = JSONObject().apply {
        put("timestampMillis", value.timestampMillis)
        put("photoCount", value.photoCount)
        put("baseline", phaseJson(value.baseline))
        put("candidate", phaseJson(value.candidate))
        put("baselineProfile", value.baselineProfile)
        put("candidateProfile", value.candidateProfile)
        put("baselineThreshold", value.baselineThreshold)
        put("candidateThreshold", value.candidateThreshold)
    }

    private fun phaseFromJson(obj: JSONObject) = CalibrationPhaseResult(
        faceCount = obj.getInt("faceCount"),
        averageConfidence = if (obj.isNull("averageConfidence")) null else obj.getDouble("averageConfidence"),
        elapsedMillis = obj.getLong("elapsedMillis"),
        pairSimilarities = obj.getJSONArray("pairSimilarities").let { array ->
            (0 until array.length()).map { array.getDouble(it) }
        }
    )

    private fun fromJson(obj: JSONObject) = CalibrationComparisonResult(
        timestampMillis = obj.getLong("timestampMillis"),
        photoCount = obj.getInt("photoCount"),
        baseline = phaseFromJson(obj.getJSONObject("baseline")),
        candidate = phaseFromJson(obj.getJSONObject("candidate")),
        baselineProfile = obj.getString("baselineProfile"),
        candidateProfile = obj.getString("candidateProfile"),
        baselineThreshold = obj.getDouble("baselineThreshold"),
        candidateThreshold = obj.getDouble("candidateThreshold")
    )
}

@Composable
fun CalibrationTestScreen(
    baselineConfig: CalibrationConfig,
    candidateConfig: CalibrationConfig
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var latest by remember { mutableStateOf<CalibrationComparisonResult?>(null) }
    var history by remember { mutableStateOf(CalibrationHistoryStore.load(context)) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val chosen = uris.take(8)
            chosen.forEach { uri ->
                try {
                    context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) { }
            }
            selectedUris = chosen
            latest = null
            message = if (uris.size > 8) "Відібрано перші 8 фото для контрольованого тесту." else null
        }
    }

    fun runComparison() {
        if (selectedUris.size < 2) {
            message = "Для A/B-порівняння виберіть щонайменше 2 фото."
            return
        }
        if (running) return
        running = true
        message = "Перевіряємо моделі та виконуємо локальний A/B-тест. Не закривайте застосунок…"
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    check(FaceModelManager.status(context.applicationContext).ready) {
                        "Моделі RetinaFace / ArcFace не готові. Спочатку встановіть моделі."
                    }
                    val baseline = analyzeCalibrationSet(context.applicationContext, selectedUris, baselineConfig)
                    val candidate = analyzeCalibrationSet(context.applicationContext, selectedUris, candidateConfig)
                    CalibrationComparisonResult(
                        timestampMillis = System.currentTimeMillis(),
                        photoCount = selectedUris.size,
                        baseline = baseline,
                        candidate = candidate,
                        baselineProfile = baselineConfig.embeddingProfileId(),
                        candidateProfile = candidateConfig.embeddingProfileId(),
                        baselineThreshold = baselineConfig.similarityThreshold.toDouble(),
                        candidateThreshold = candidateConfig.similarityThreshold.toDouble()
                    )
                }
                latest = result
                CalibrationHistoryStore.add(context, result)
                history = CalibrationHistoryStore.load(context)
                message = "A/B-тест завершено. Параметри застосунку не змінювалися."
            } catch (e: OutOfMemoryError) {
                message = "Недостатньо пам’яті. Зменште кількість або розмір фото й повторіть тест."
            } catch (e: Exception) {
                message = "Тест не завершено: ${e.message ?: "невідома помилка"}"
            } finally {
                LocalFaceAnalyzer.resetPipeline()
                running = false
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("PRIME CALIBRATION LAB · A/B TEST", color = MaterialTheme.colorScheme.primary, fontSize = 17.sp)
            Text(
                "Однаковий набір локальних фото аналізується двічі. Для осмисленої cosine similarity вибирайте фото тієї самої людини, бажано по одному обличчю на фото: порівнюється перше виявлене обличчя. Фото не завантажуються в інтернет.",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 12.sp
            )
            Text("A — активний профіль: ${baselineConfig.embeddingProfileId().take(12)}…", fontSize = 11.sp)
            Text("B — чернетка: ${candidateConfig.embeddingProfileId().take(12)}…", fontSize = 11.sp)
            if (baselineConfig.embeddingProfileId() != candidateConfig.embeddingProfileId()) {
                Text(
                    "Профілі preprocessing різні. Порівняння показує технічну різницю, але вектори A і B не змішуються.",
                    color = MaterialTheme.colorScheme.tertiary,
                    fontSize = 11.sp
                )
            }
            Button(onClick = { picker.launch(arrayOf("image/*")) }, enabled = !running, modifier = Modifier.fillMaxWidth()) {
                Text("ВИБРАТИ КОНТРОЛЬНІ ФОТО")
            }
            Text("Вибрано: ${selectedUris.size} / 8. Потрібно щонайменше 2 фото.", fontSize = 12.sp)
            Button(onClick = { runComparison() }, enabled = !running && selectedUris.size >= 2, modifier = Modifier.fillMaxWidth()) {
                Text(if (running) "ТЕСТУВАННЯ…" else "ЗАПУСТИТИ A/B-ПОРІВНЯННЯ")
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 11.sp) }
            latest?.let { result ->
                Spacer(Modifier.height(8.dp))
                Text("ОСТАННІЙ РЕЗУЛЬТАТ", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                Text("Фото в наборі: ${result.photoCount}", fontSize = 12.sp)
                PhaseSummary("A · Активні параметри", result.baseline, result.baselineThreshold)
                PhaseSummary("B · Чернетка", result.candidate, result.candidateThreshold)
                Text(
                    "Різниця B − A: обличчя ${result.candidate.faceCount - result.baseline.faceCount}; час ${result.candidate.elapsedMillis - result.baseline.elapsedMillis} мс.",
                    fontSize = 12.sp
                )
                Text(
                    "Порівняння схожості виконується лише всередині кожного профілю. Це технічні оцінки, не підтвердження особи.",
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    fontSize = 10.sp
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("ІСТОРІЯ A/B-ТЕСТІВ", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                if (history.isNotEmpty()) {
                    Button(onClick = {
                        CalibrationHistoryStore.clear(context)
                        history = emptyList()
                    }, enabled = !running) { Text("ОЧИСТИТИ") }
                }
            }
            if (history.isEmpty()) {
                Text("Збережених тестів поки немає.", fontSize = 11.sp)
            } else {
                history.take(10).forEach { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(DateFormat.getDateTimeInstance().format(Date(item.timestampMillis)), fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                            Text(
                                "${item.photoCount} фото · Обличчя A/B: ${item.baseline.faceCount}/${item.candidate.faceCount} · Час A/B: ${item.baseline.elapsedMillis}/${item.candidate.elapsedMillis} мс",
                                fontSize = 11.sp
                            )
                            Text("Профілі: ${item.baselineProfile.take(8)}… / ${item.candidateProfile.take(8)}…", fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhaseSummary(title: String, result: CalibrationPhaseResult, threshold: Double) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
            Text("Виявлено облич: ${result.faceCount}", fontSize = 11.sp)
            Text("Середня впевненість RetinaFace: ${result.averageConfidence?.let { "%.3f".format(it) } ?: "—"}", fontSize = 11.sp)
            Text("Час аналізу: ${result.elapsedMillis} мс", fontSize = 11.sp)
            Text(
                "Середня cosine similarity між фото: ${result.pairSimilarities.takeIf { it.isNotEmpty() }?.average()?.let { "%.3f".format(it) } ?: "недостатньо облич"}",
                fontSize = 11.sp
            )
            Text("Пар вище порога ${"%.2f".format(threshold)}: ${result.pairSimilarities.count { it >= threshold }} / ${result.pairSimilarities.size}", fontSize = 11.sp)
        }
    }
}

private fun analyzeCalibrationSet(
    context: Context,
    uris: List<Uri>,
    config: CalibrationConfig
): CalibrationPhaseResult {
    config.validate()
    LocalFaceAnalyzer.resetPipeline()
    val start = SystemClock.elapsedRealtime()
    val confidences = mutableListOf<Float>()
    val firstFaceEmbeddings = mutableListOf<FloatArray>()
    var faceCount = 0
    var analyzedPhotos = 0
    try {
        uris.forEach { uri ->
            val bitmap = decodeCalibrationBitmap(context, uri)
            try {
                val analysis = LocalFaceAnalyzer.analyze(context, bitmap, config)
                analyzedPhotos++
                faceCount += analysis.faces.size
                confidences += analysis.faces.map { it.confidence }
                analysis.faces.firstOrNull()?.let { firstFaceEmbeddings += it.embedding }
            } finally {
                bitmap.recycle()
            }
        }
        check(analyzedPhotos > 0) { "Жодне фото не вдалося проаналізувати." }
        val pairScores = mutableListOf<Double>()
        for (i in firstFaceEmbeddings.indices) {
            for (j in i + 1 until firstFaceEmbeddings.size) {
                pairScores += LocalFaceAnalyzer.cosineSimilarity(firstFaceEmbeddings[i], firstFaceEmbeddings[j])
            }
        }
        return CalibrationPhaseResult(
            faceCount = faceCount,
            averageConfidence = confidences.takeIf { it.isNotEmpty() }?.map { it.toDouble() }?.average(),
            elapsedMillis = max(0L, SystemClock.elapsedRealtime() - start),
            pairSimilarities = pairScores
        )
    } finally {
        LocalFaceAnalyzer.resetPipeline()
    }
}

private fun decodeCalibrationBitmap(context: Context, uri: Uri): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        ?: throw IllegalStateException("Не вдалося відкрити одне з фото.")
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Один із файлів не є коректним зображенням." }
    var sample = 1
    val limit = 1280
    while (bounds.outWidth / sample > limit || bounds.outHeight / sample > limit) sample *= 2
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IllegalStateException("Не вдалося декодувати одне з фото.")
}
