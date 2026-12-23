package ua.prime.facesearch

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val PrimeBlack = Color(0xFF0A0A0A)
private val PrimePanel = Color(0xFF141414)
private val PrimeGold = Color(0xFFE9B949)
private val PrimeText = Color(0xFFF4F4F4)
private val PrimeMuted = Color(0xFFB7B7B7)
private val BoundingBoxColor = Color(0xFF00FF41)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current
            val theme = ThemeManager.getTheme(context)
            PrimeFaceSearchTheme(theme) {
                PrimeFaceSearchApp()
            }
        }
    }
}

@Composable
private fun PrimeFaceSearchApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedSection by remember { mutableStateOf("home") }
    var selectedTheme by remember { mutableStateOf(ThemeManager.getTheme(context)) }
    var notificationsEnabled by remember { mutableStateOf(ThemeManager.isNotificationsEnabled(context)) }

    // Photo 1 state
    var photo1Uri by remember { mutableStateOf<Uri?>(null) }
    var photo1Bitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var analysis1 by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var isAnalyzing1 by remember { mutableStateOf(false) }
    var error1 by remember { mutableStateOf<String?>(null) }

    // Photo 2 state (for comparison)
    var photo2Uri by remember { mutableStateOf<Uri?>(null) }
    var photo2Bitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var analysis2 by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var isAnalyzing2 by remember { mutableStateOf(false) }
    var error2 by remember { mutableStateOf<String?>(null) }

    var similarityScore by remember { mutableStateOf<Double?>(null) }

    // Model state
    var modelStatus by remember { mutableStateOf(FaceModelManager.status(context)) }
    var isDownloadingModels by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(0f) }
    var modelError by remember { mutableStateOf<String?>(null) }

    // Photo picker launchers
    val photoPicker1 = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            photo1Uri = uri
            analysis1 = null
            error1 = null
            similarityScore = null
            try {
                photo1Bitmap = decodeSelectedBitmap(context, uri)
            } catch (e: Exception) {
                error1 = e.message ?: "Не вдалося завантажити фото."
            }
        }
    }

    val photoPicker2 = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            photo2Uri = uri
            analysis2 = null
            error2 = null
            similarityScore = null
            try {
                photo2Bitmap = decodeSelectedBitmap(context, uri)
            } catch (e: Exception) {
                error2 = e.message ?: "Не вдалося завантажити фото."
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            "PRIME FACE SEARCH",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Text(
            "Локальний пошук облич · ${selectedTheme.displayName}",
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
            fontSize = 12.sp,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        val sections = listOf(
            "home" to "🏠 ГОЛОВНА",
            "search" to "🔍 ПОШУК",
            "models" to "🤖 МОДЕЛІ",
            "results" to "📊 РЕЗУЛЬТАТИ",
            "diagnostics" to "🔧 ДІАГНОСТИКА",
            "settings" to "⚙️ НАЛАШТУВАННЯ"
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            sections.take(3).forEach { (key, label) ->
                Button(
                    onClick = { selectedSection = key },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (selectedSection == key) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surface,
                        contentColor = if (selectedSection == key) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurface
                    ),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(label, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            sections.drop(3).forEach { (key, label) ->
                Button(
                    onClick = { selectedSection = key },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (selectedSection == key) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surface,
                        contentColor = if (selectedSection == key) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurface
                    ),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(label, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        when (selectedSection) {
            "home" -> HomeSection()
            "search" -> SearchSection(
                photo1Uri = photo1Uri,
                photo1Bitmap = photo1Bitmap,
                analysis1 = analysis1,
                photo2Uri = photo2Uri,
                photo2Bitmap = photo2Bitmap,
                analysis2 = analysis2,
                isAnalyzing1 = isAnalyzing1,
                isAnalyzing2 = isAnalyzing2,
                error1 = error1,
                error2 = error2,
                similarityScore = similarityScore,
                onPickPhoto1 = { photoPicker1.launch("image/*") },
                onPickPhoto2 = { photoPicker2.launch("image/*") },
                onAnalyze1 = {
                    val bitmap = photo1Bitmap
                    if (bitmap != null) {
                        isAnalyzing1 = true
                        error1 = null
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.Default) {
                                    LocalFaceAnalyzer.analyze(context, bitmap)
                                }
                                analysis1 = result
                            } catch (e: Exception) {
                                error1 = e.message ?: "Помилка аналізу."
                            } finally {
                                isAnalyzing1 = false
                            }
                        }
                    }
                },
                onAnalyze2 = {
                    val bitmap = photo2Bitmap
                    if (bitmap != null) {
                        isAnalyzing2 = true
                        error2 = null
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.Default) {
                                    LocalFaceAnalyzer.analyze(context, bitmap)
                                }
                                analysis2 = result
                            } catch (e: Exception) {
                                error2 = e.message ?: "Помилка аналізу."
                            } finally {
                                isAnalyzing2 = false
                            }
                        }
                    }
                },
                onCompare = {
                    val a = analysis1
                    val b = analysis2
                    if (a != null && b != null && a.faces.isNotEmpty() && b.faces.isNotEmpty()) {
                        similarityScore = LocalFaceAnalyzer.cosineSimilarity(
                            a.faces.first().embedding,
                            b.faces.first().embedding
                        )
                    }
                }
            )
            "models" -> ModelsSection(
                modelStatus = modelStatus,
                isDownloading = isDownloadingModels,
                progress = downloadProgress,
                error = modelError,
                onDownload = {
                    isDownloadingModels = true
                    modelError = null
                    downloadProgress = 0f
                    scope.launch {
                        try {
                            FaceModelManager.ensureModels(context) { _, downloaded, total ->
                                downloadProgress = if (total > 0) downloaded.toFloat() / total.toFloat() else 0f
                            }
                            modelStatus = FaceModelManager.status(context)
                        } catch (e: Exception) {
                            modelError = e.message ?: "Помилка завантаження моделей."
                        } finally {
                            isDownloadingModels = false
                        }
                    }
                }
            )
            "results" -> ResultsSection(analysis1 = analysis1, analysis2 = analysis2, similarity = similarityScore)
            "diagnostics" -> DiagnosticsSection(context = context)
            "settings" -> SettingsSection(
                selectedTheme = selectedTheme,
                onThemeChange = { t ->
                    selectedTheme = t
                    ThemeManager.setTheme(context, t)
                },
                notificationsEnabled = notificationsEnabled,
                onNotificationsChange = { v ->
                    notificationsEnabled = v
                    ThemeManager.setNotificationsEnabled(context, v)
                }
            )
        }
    }
}

private fun decodeSelectedBitmap(context: Context, uri: Uri): android.graphics.Bitmap {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        ?: throw IllegalStateException("Не вдалося відкрити вибране фото.")
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        throw IllegalArgumentException("Файл не є коректним растровим зображенням.")
    }
    val maxDimension = 2048
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > maxDimension ||
        bounds.outHeight / sampleSize > maxDimension
    ) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
    }
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IllegalStateException("Не вдалося декодувати вибране фото.")
}

@Composable
private fun HomeSection() {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("PRIME FACE SEARCH", color = MaterialTheme.colorScheme.primary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "Локальний пошук облич на основі YuNet та SFace. " +
                "Усі дані обробляються на пристрої. Жодні біометричні вектори не передаються на сервер.",
                color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            listOf(
                "• Імпорт фотографій з галереї",
                "• Виявлення облич через YuNet",
                "• Генерація SFace embeddings",
                "• Локальне порівняння облич (cosine similarity)",
                "• Відображення bounding box облич",
                "• Шифрування AES-256-GCM + Android Keystore",
                "• 8 тем оформлення"
            ).forEach { item ->
                Text(item, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

@Composable
private fun SearchSection(
    photo1Uri: Uri?,
    photo1Bitmap: android.graphics.Bitmap?,
    analysis1: LocalFaceAnalysis?,
    photo2Uri: Uri?,
    photo2Bitmap: android.graphics.Bitmap?,
    analysis2: LocalFaceAnalysis?,
    isAnalyzing1: Boolean,
    isAnalyzing2: Boolean,
    error1: String?,
    error2: String?,
    similarityScore: Double?,
    onPickPhoto1: () -> Unit,
    onPickPhoto2: () -> Unit,
    onAnalyze1: () -> Unit,
    onAnalyze2: () -> Unit,
    onCompare: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Photo 1
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("ФОТО 1", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onPickPhoto1,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) { Text("ВИБРАТИ ФОТО 1") }

                photo1Uri?.let { uri ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(modifier = Modifier.fillMaxWidth().height(200.dp)) {
                        AsyncImage(model = uri, contentDescription = "Фото 1", modifier = Modifier.fillMaxSize())
                        analysis1?.let { result ->
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val scaleX = size.width / result.imageWidth.toFloat()
                                val scaleY = size.height / result.imageHeight.toFloat()
                                result.faces.forEach { face ->
                                    drawRect(
                                        color = BoundingBoxColor,
                                        topLeft = Offset(face.x * scaleX, face.y * scaleY),
                                        size = Size(face.width * scaleX, face.height * scaleY),
                                        style = Stroke(width = 3f)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onAnalyze1,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = photo1Bitmap != null && !isAnalyzing1,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) { Text(if (isAnalyzing1) "АНАЛІЗУЮ…" else "АНАЛІЗУВАТИ ФОТО 1") }

                if (isAnalyzing1) {
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                error1?.let { Spacer(modifier = Modifier.height(4.dp)); Text(it, color = Color(0xFFFF5252), fontSize = 12.sp) }
                analysis1?.let { r ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Облич: ${r.faces.size} | ${r.imageWidth}×${r.imageHeight}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                }
            }
        }

        // Photo 2
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("ФОТО 2 (для порівняння)", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onPickPhoto2,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) { Text("ВИБРАТИ ФОТО 2") }

                photo2Uri?.let { uri ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(modifier = Modifier.fillMaxWidth().height(200.dp)) {
                        AsyncImage(model = uri, contentDescription = "Фото 2", modifier = Modifier.fillMaxSize())
                        analysis2?.let { result ->
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val scaleX = size.width / result.imageWidth.toFloat()
                                val scaleY = size.height / result.imageHeight.toFloat()
                                result.faces.forEach { face ->
                                    drawRect(
                                        color = BoundingBoxColor,
                                        topLeft = Offset(face.x * scaleX, face.y * scaleY),
                                        size = Size(face.width * scaleX, face.height * scaleY),
                                        style = Stroke(width = 3f)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onAnalyze2,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = photo2Bitmap != null && !isAnalyzing2,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) { Text(if (isAnalyzing2) "АНАЛІЗУЮ…" else "АНАЛІЗУВАТИ ФОТО 2") }

                if (isAnalyzing2) {
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                error2?.let { Spacer(modifier = Modifier.height(4.dp)); Text(it, color = Color(0xFFFF5252), fontSize = 12.sp) }
                analysis2?.let { r ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Облич: ${r.faces.size} | ${r.imageWidth}×${r.imageHeight}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                }
            }
        }

        // Comparison
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("ПОРІВНЯННЯ", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onCompare,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = analysis1 != null && analysis2 != null &&
                            analysis1!!.faces.isNotEmpty() && analysis2!!.faces.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) { Text("ПОРІВНЯТИ ОБЛИЧЧЯ") }

                similarityScore?.let { score ->
                    Spacer(modifier = Modifier.height(12.dp))
                    val percent = (score * 100).toInt()
                    val label = when {
                        percent >= 80 -> "Висока схожість"
                        percent >= 60 -> "Середня схожість"
                        percent >= 40 -> "Низька схожість"
                        else -> "Схожість не виявлена"
                    }
                    Text("Коефіцієнт схожості: $percent%", color = MaterialTheme.colorScheme.primary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { score.toFloat() }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun ModelsSection(
    modelStatus: FaceModelStatus,
    isDownloading: Boolean,
    progress: Float,
    error: String?,
    onDownload: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("МОДЕЛІ YuNet / SFace", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Text("YuNet: ${if (modelStatus.yunetReady) "✅ готова" else "❌ відсутня"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Text("SFace: ${if (modelStatus.sfaceReady) "✅ готова" else "❌ відсутня"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Text("Загальний розмір: ${modelStatus.totalBytes / 1024 / 1024} MB", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 12.sp)
            Spacer(modifier = Modifier.height(12.dp))

            if (isDownloading) {
                Text("Завантаження: ${(progress * 100).toInt()}%", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            } else {
                Button(
                    onClick = onDownload,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !modelStatus.ready,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text(if (modelStatus.ready) "МОДЕЛІ ЗАВАНТАЖЕНІ" else "ЗАВАНТАЖИТИ МОДЕЛІ")
                }
            }

            error?.let { err ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(err, color = Color(0xFFFF5252), fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun ResultsSection(analysis1: LocalFaceAnalysis?, analysis2: LocalFaceAnalysis?, similarity: Double?) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("РЕЗУЛЬТАТИ", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            if (analysis1 == null && analysis2 == null) {
                Text("Немає результатів. Проаналізуйте фото в розділі «Пошук».", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 13.sp)
            } else {
                analysis1?.let { r ->
                    Text("Фото 1: ${r.faces.size} облич | ${r.imageWidth}×${r.imageHeight}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                    r.faces.forEachIndexed { i, face ->
                        Text("  Обличчя ${i + 1}: conf=${"%.2f".format(face.confidence)}, embedding=${face.embedding.size}d", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), fontSize = 11.sp)
                    }
                }
                analysis2?.let { r ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Фото 2: ${r.faces.size} облич | ${r.imageWidth}×${r.imageHeight}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                    r.faces.forEachIndexed { i, face ->
                        Text("  Обличчя ${i + 1}: conf=${"%.2f".format(face.confidence)}, embedding=${face.embedding.size}d", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), fontSize = 11.sp)
                    }
                }
                similarity?.let { score ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Схожість: ${"%.1f".format(score * 100)}%", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsSection(context: Context) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("ДІАГНОСТИКА", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            val modelStatus = FaceModelManager.status(context)
            Text("YuNet: ${if (modelStatus.yunetReady) "✅ готова" else "❌ відсутня"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Text("SFace: ${if (modelStatus.sfaceReady) "✅ готова" else "❌ відсутня"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Text("OpenCV: ініціалізується при аналізі", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 12.sp)
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { /* Full diagnostics */ },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
            ) {
                Text("ПОВНА ДІАГНОСТИКА")
            }
        }
    }
}

@Composable
private fun SettingsSection(
    selectedTheme: AppTheme,
    onThemeChange: (AppTheme) -> Unit,
    notificationsEnabled: Boolean,
    onNotificationsChange: (Boolean) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("НАЛАШТУВАННЯ", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(12.dp))

            Text("Тема оформлення", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(8.dp))
            AppTheme.entries.forEach { theme ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onThemeChange(theme) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (selectedTheme == theme) "●" else "○",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 16.sp,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    Text(theme.displayName, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text("Сповіщення", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNotificationsChange(!notificationsEnabled) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (notificationsEnabled) "●" else "○",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 16.sp,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    if (notificationsEnabled) "Увімкнено" else "Вимкнено",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp
                )
            }
        }
    }
}
