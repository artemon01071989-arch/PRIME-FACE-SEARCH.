package ua.prime.facesearch

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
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
import androidx.compose.ui.graphics.Color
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

    // Photo import state
    var selectedPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var selectedBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var analysisResult by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var isAnalyzing by remember { mutableStateOf(false) }
    var analysisError by remember { mutableStateOf<String?>(null) }

    // Model state
    var modelStatus by remember { mutableStateOf(FaceModelManager.status(context)) }
    var isDownloadingModels by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(0f) }
    var modelError by remember { mutableStateOf<String?>(null) }

    // Photo picker launcher
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedPhotoUri = uri
            analysisResult = null
            analysisError = null
            try {
                selectedBitmap = decodeSelectedBitmap(context, uri)
            } catch (e: Exception) {
                analysisError = e.message ?: "Не вдалося завантажити фото."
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

        // Navigation
        val sections = listOf(
            "home" to "🏠 ГОЛОВНА",
            "search" to "🔍 ПОШУК",
            "photos" to "📷 ФОТО",
            "models" to "🤖 МОДЕЛІ",
            "results" to "📊 РЕЗУЛЬТАТИ",
            "diagnostics" to "🔧 ДІАГНОСТИКА",
            "settings" to "⚙️ НАЛАШТУВАННЯ"
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            sections.take(4).forEach { (key, label) ->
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
            sections.drop(4).forEach { (key, label) ->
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
                selectedPhotoUri = selectedPhotoUri,
                selectedBitmap = selectedBitmap,
                analysisResult = analysisResult,
                isAnalyzing = isAnalyzing,
                analysisError = analysisError,
                onPickPhoto = { photoPicker.launch("image/*") },
                onAnalyze = {
                    val bitmap = selectedBitmap
                    if (bitmap != null) {
                        isAnalyzing = true
                        analysisError = null
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.Default) {
                                    LocalFaceAnalyzer.analyze(context, bitmap)
                                }
                                analysisResult = result
                            } catch (e: Exception) {
                                analysisError = e.message ?: "Помилка аналізу."
                            } finally {
                                isAnalyzing = false
                            }
                        }
                    }
                }
            )
            "photos" -> PhotosSection(selectedPhotoUri = selectedPhotoUri, onPickPhoto = { photoPicker.launch("image/*") })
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
                            FaceModelManager.ensureModels(context) { p -> downloadProgress = p }
                            modelStatus = FaceModelManager.status(context)
                        } catch (e: Exception) {
                            modelError = e.message ?: "Помилка завантаження моделей."
                        } finally {
                            isDownloadingModels = false
                        }
                    }
                }
            )
            "results" -> ResultsSection(analysisResult = analysisResult)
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
                "• Локальне порівняння облич",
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
    selectedPhotoUri: Uri?,
    selectedBitmap: android.graphics.Bitmap?,
    analysisResult: LocalFaceAnalysis?,
    isAnalyzing: Boolean,
    analysisError: String?,
    onPickPhoto: () -> Unit,
    onAnalyze: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("ПОШУК ОБЛИЧ", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = onPickPhoto,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
            ) {
                Text("ВИБРАТИ ФОТО")
            }

            selectedPhotoUri?.let { uri ->
                Spacer(modifier = Modifier.height(12.dp))
                AsyncImage(
                    model = uri,
                    contentDescription = "Вибране фото",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = onAnalyze,
                modifier = Modifier.fillMaxWidth(),
                enabled = selectedBitmap != null && !isAnalyzing,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onPrimary)
            ) {
                Text(if (isAnalyzing) "АНАЛІЗУЮ…" else "АНАЛІЗУВАТИ ОБЛИЧЧЯ")
            }

            if (isAnalyzing) {
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            analysisError?.let { err ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(err, color = Color(0xFFFF5252), fontSize = 13.sp)
            }

            analysisResult?.let { result ->
                Spacer(modifier = Modifier.height(12.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("Результат аналізу", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("Розмір: ${result.imageWidth}×${result.imageHeight}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                        Text("Знайдено облич: ${result.faces.size}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                        result.faces.forEachIndexed { i, face ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Обличчя ${i + 1}: x=${face.x.toInt()}, y=${face.y.toInt()}, " +
                                "w=${face.width.toInt()}, h=${face.height.toInt()}, " +
                                "confidence=${"%.2f".format(face.confidence)}",
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotosSection(selectedPhotoUri: Uri?, onPickPhoto: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("ФОТО", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = onPickPhoto,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
            ) {
                Text("ІМПОРТУВАТИ ФОТО")
            }
            selectedPhotoUri?.let { uri ->
                Spacer(modifier = Modifier.height(12.dp))
                AsyncImage(model = uri, contentDescription = "Фото", modifier = Modifier.fillMaxWidth().height(200.dp))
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
private fun ResultsSection(analysisResult: LocalFaceAnalysis?) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("РЕЗУЛЬТАТИ", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            if (analysisResult == null) {
                Text("Немає результатів. Проаналізуйте фото в розділі «Пошук».", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 13.sp)
            } else {
                Text("Облич знайдено: ${analysisResult.faces.size}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                analysisResult.faces.forEachIndexed { i, face ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("Обличчя ${i + 1}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Позиція: (${face.x.toInt()}, ${face.y.toInt()})", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                            Text("Розмір: ${face.width.toInt()}×${face.height.toInt()}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                            Text("Впевненість: ${"%.1f".format(face.confidence * 100)}%", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                            Text("Embedding: ${face.embedding.size} вимірів", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 11.sp)
                        }
                    }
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
            Text("YuNet: ${if (modelStatus.yunetReady) "✅" else "❌"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Text("SFace: ${if (modelStatus.sfaceReady) "✅" else "❌"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Text("OpenCV: перевіряється при аналізі", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 12.sp)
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
