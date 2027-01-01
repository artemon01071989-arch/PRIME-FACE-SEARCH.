package ua.prime.facesearch

import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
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
private val StatusGreen = Color(0xFF4CAF50)
private val StatusRed = Color(0xFFFF5252)
private val StatusYellow = Color(0xFFFFC107)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PrimeFaceSearchApp()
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

    // Photo/face state
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    var photoBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var analysis by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var isAnalyzing by remember { mutableStateOf(false) }
    var photoError by remember { mutableStateOf<String?>(null) }
    var comparison by remember { mutableStateOf<FaceComparisonReport?>(null) }

    // Second photo for comparison
    var photo2Uri by remember { mutableStateOf<Uri?>(null) }
    var photo2Bitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var analysis2 by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var isAnalyzing2 by remember { mutableStateOf(false) }
    var photo2Error by remember { mutableStateOf<String?>(null) }
    var isComparing by remember { mutableStateOf(false) }

    // Model state
    var modelStatus by remember { mutableStateOf(FaceModelManager.status(context)) }
    var isDownloadingModels by remember { mutableStateOf(false) }
    var modelError by remember { mutableStateOf<String?>(null) }

    // Install the ONNX assets on first app launch, not only after the user opens
    // the Models screen. Keep the status card in sync with the private app storage.
    LaunchedEffect(Unit) {
        isDownloadingModels = true
        modelError = null
        try {
            modelStatus = withContext(Dispatchers.IO) {
                FaceModelManager.installBundledModels(context.applicationContext)
            }
        } catch (e: Exception) {
            modelStatus = FaceModelManager.status(context)
            modelError = e.message ?: "Не вдалося встановити вбудовані моделі RetinaFace / ArcFace."
        } finally {
            isDownloadingModels = false
        }
    }

    // Search state
    var searchQuery by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<AggregatedSearchResult?>(null) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var astraResult by remember { mutableStateOf<AstraAi.AnalysisResult?>(null) }
    var paginator by remember { mutableStateOf<ResultPaginator?>(null) }
    var loadedPage by remember { mutableStateOf<PaginatedResult?>(null) }

    // Diagnostics state
    var deviceDiag by remember { mutableStateOf<DeviceDiagnostics?>(null) }
    var appDiag by remember { mutableStateOf<AppDiagnostics?>(null) }
    var diagnosticReport by remember { mutableStateOf<String?>(null) }
    var isExporting by remember { mutableStateOf(false) }

    // Calibration Lab keeps an editable draft separate from the currently applied settings.
    var calibrationConfig by remember { mutableStateOf(CalibrationConfig.load(context)) }
    var calibrationDraft by remember { mutableStateOf(calibrationConfig) }
    var calibrationMessage by remember { mutableStateOf<String?>(null) }

    // Gallery state
    val galleryManager = remember { GalleryManager(context) }
    var galleryItems by remember { mutableStateOf(galleryManager.items) }
    var galleryError by remember { mutableStateOf<String?>(null) }

    // History state
    val searchHistory = remember { SearchHistory() }
    var historyEntries by remember { mutableStateOf(searchHistory.entries) }

    // Photo picker
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            photoUri = uri
            photoBitmap = null
            analysis = null
            photoError = null
            comparison = null
            isAnalyzing = true
            scope.launch {
                try {
                    val bitmap = withContext(Dispatchers.IO) { decodeSelectedBitmap(context.applicationContext, uri) }
                    photoBitmap = bitmap
                } catch (e: OutOfMemoryError) {
                    photoUri = null
                    photoBitmap = null
                    photoError = "Недостатньо пам’яті для відкриття фото. Виберіть зображення меншого розміру."
                } catch (e: Exception) {
                    photoUri = null
                    photoBitmap = null
                    photoError = e.message ?: "Помилка завантаження фото."
                } finally {
                    isAnalyzing = false
                }
            }
        }
    }

    // Second photo picker

    val calibrationPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val json = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: throw IllegalStateException("Не вдалося відкрити JSON-файл.")
                    }
                    val imported = CalibrationConfig.fromJson(json)
                    val profileChanged = calibrationConfig.embeddingProfileId() != imported.embeddingProfileId()
                    CalibrationConfig.save(context, imported)
                    LocalFaceAnalyzer.resetPipeline()
                    calibrationConfig = imported
                    calibrationDraft = imported
                    calibrationMessage = if (profileChanged) {
                        "Конфігурацію застосовано. Профіль розпізнавання змінився — старі індексовані embedding несумісні; потрібна переіндексація."
                    } else {
                        "Конфігурацію перевірено та застосовано."
                    }
                } catch (e: Exception) {
                    calibrationMessage = "Імпорт не виконано: ${e.message ?: "некоректний файл"}"
                }
            }
        }
    }

    val photoPicker2 = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            photo2Uri = uri
            photo2Bitmap = null
            analysis2 = null
            photo2Error = null
            comparison = null
            isAnalyzing2 = true
            scope.launch {
                try {
                    val bitmap = withContext(Dispatchers.IO) { decodeSelectedBitmap(context.applicationContext, uri) }
                    photo2Bitmap = bitmap
                } catch (e: OutOfMemoryError) {
                    photo2Uri = null
                    photo2Bitmap = null
                    photo2Error = "Недостатньо пам’яті для відкриття другого фото. Виберіть менше зображення."
                } catch (e: Exception) {
                    photo2Uri = null
                    photo2Bitmap = null
                    photo2Error = e.message ?: "Помилка завантаження другого фото."
                } finally {
                    isAnalyzing2 = false
                }
            }
        }
    }

    // Gallery import picker: restrict selection to supported visual media.
    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            galleryError = null
            val mimeType = context.contentResolver.getType(uri).orEmpty().lowercase()
            val type = if (mimeType.startsWith("video/")) GalleryItemType.VIDEO else GalleryItemType.PHOTO
            val extension = when {
                mimeType.contains("png") -> "png"
                mimeType.contains("webp") -> "webp"
                mimeType.contains("quicktime") -> "mov"
                mimeType.contains("mp4") -> "mp4"
                else -> if (type == GalleryItemType.VIDEO) "mp4" else "jpg"
            }
            val name = "${if (type == GalleryItemType.VIDEO) "video" else "photo"}_${System.currentTimeMillis()}.$extension"
            val imported = galleryManager.import(uri, name, type)
            if (imported == null) {
                galleryError = "Не вдалося імпортувати файл. Перевірте доступ до фото/відео та вільне місце."
            } else {
                galleryItems = galleryManager.refresh()
            }
        }
    }

    PrimeFaceSearchTheme(selectedTheme) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text("PRIME FACE SEARCH", color = MaterialTheme.colorScheme.primary, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        Text("Локальний пошук облич · ${selectedTheme.displayName}", color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp, modifier = Modifier.padding(bottom = 16.dp))

        val sections = listOf(
            Triple("home", "⌂", "ГОЛОВНА"),
            Triple("face", "◉", "ОБЛИЧЧЯ"),
            Triple("search", "⌕", "ПОШУК"),
            Triple("models", "✦", "МОДЕЛІ"),
            Triple("calibration", "⚖", "КАЛІБРУВАННЯ"),
            Triple("results", "▤", "ЗНАЙДЕНЕ"),
            Triple("gallery", "▣", "МОЇ ФАЙЛИ"),
            Triple("diagnostics", "⌁", "ДІАГНОСТИКА"),
            Triple("history", "◷", "ІСТОРІЯ"),
            Triple("settings", "⚙", "НАЛАШТУВАННЯ")
        )

        // Large, equal-sized touch targets designed for a narrow phone display.
        sections.chunked(3).forEach { rowSections ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowSections.forEach { (key, icon, label) ->
                    val selected = selectedSection == key
                    Button(
                        onClick = { selectedSection = key },
                        modifier = Modifier.weight(1f).height(82.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 3.dp, vertical = 6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                            contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                        ),
                        border = androidx.compose.foundation.BorderStroke(
                            if (selected) 2.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                        ),
                        elevation = ButtonDefaults.buttonElevation(
                            defaultElevation = if (selected) 4.dp else 1.dp,
                            pressedElevation = 1.dp
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(icon, fontSize = 25.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                label,
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        Spacer(modifier = Modifier.height(16.dp))

        when (selectedSection) {
            "home" -> HomeSection()
            "face" -> FaceSearchScreen()
            "calibration-test" -> CalibrationTestScreen(
                baselineConfig = calibrationConfig,
                candidateConfig = calibrationDraft
            )
            "search" -> SearchSection(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                isSearching = isSearching,
                result = searchResults,
                error = searchError,
                onSearch = {
                    if (searchQuery.isNotBlank()) {
                        isSearching = true
                        searchError = null
                        searchResults = null
                        astraResult = null
                        paginator = null
                        loadedPage = null
                        scope.launch {
                            try {
                                val (foundItems, statuses) = SearchAggregator.search(searchQuery)
                                val (unique, removed) = SearchAggregator.deduplicate(foundItems)
                                val photos = unique.filter { it.type == SearchResultType.PHOTO }
                                val videos = unique.filter { it.type == SearchResultType.VIDEO }
                                val pag = ResultPaginator(photos, videos)
                                searchResults = AggregatedSearchResult(unique, statuses, unique.size, removed)
                                astraResult = AstraAi.analyze(unique)
                                paginator = pag
                                loadedPage = pag.loadNextPage()
                                searchHistory.add(SearchHistoryEntry(
                                    id = System.currentTimeMillis().toString(),
                                    query = searchQuery,
                                    searchType = "unified",
                                    sourcesUsed = SearchAggregator.sources.map { it.name },
                                    resultCount = unique.size,
                                    status = "completed",
                                    timestampMillis = System.currentTimeMillis(),
                                    resultUrls = unique.map { it.url }
                                ))
                                historyEntries = searchHistory.entries
                            } catch (e: Exception) {
                                searchError = e.message ?: "Помилка пошуку."
                            } finally {
                                isSearching = false
                            }
                        }
                    }
                },
                onOpen = { url ->
                    runCatching {
                        val target = Uri.parse(url)
                        require(target.scheme == "https" || target.scheme == "http")
                        context.startActivity(Intent(Intent.ACTION_VIEW, target))
                    }.onFailure { searchError = "Не вдалося відкрити посилання: ${it.message ?: "помилка"}" }
                }
            )
            "models" -> ModelsSection(modelStatus, isDownloadingModels, modelError, onInstall = {
                isDownloadingModels = true; modelError = null
                scope.launch {
                    try {
                        FaceModelManager.installBundledModels(context)
                        modelStatus = FaceModelManager.status(context)
                    } catch (e: Exception) { modelError = e.message ?: "Помилка встановлення моделей." }
                    finally { isDownloadingModels = false }
                }
            })
            "results" -> UnifiedResultsSection(
                searchResults = searchResults,
                astra = astraResult,
                paginator = paginator,
                loadedPage = loadedPage,
                onShowMore = {
                    paginator?.let { p ->
                        loadedPage = p.loadNextPage()
                    }
                },
                onOpen = { url ->
                    runCatching {
                        val target = Uri.parse(url)
                        require(target.scheme == "https" || target.scheme == "http")
                        context.startActivity(Intent(Intent.ACTION_VIEW, target))
                    }.onFailure { searchError = "Не вдалося відкрити посилання: ${it.message ?: "помилка"}" }
                }
            )
            "gallery" -> GallerySection(
                items = galleryItems,
                error = galleryError,
                onImport = { galleryPicker.launch(arrayOf("image/*", "video/*")) },
                onOpen = { item ->
                    runCatching {
                        val file = File(item.uri)
                        check(file.isFile && file.canRead()) { "Файл відсутній або недоступний." }
                        val contentUri = androidx.core.content.FileProvider.getUriForFile(
                            context, "${context.packageName}.fileprovider", file
                        )
                        val extensionMime = android.webkit.MimeTypeMap.getSingleton()
                            .getMimeTypeFromExtension(file.extension.lowercase())
                        val fallbackMime = if (item.type == GalleryItemType.VIDEO) "video/*" else "image/*"
                        val mime = extensionMime ?: fallbackMime
                        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(contentUri, mime)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(viewIntent, "Відкрити матеріал"))
                    }.onFailure { error ->
                        galleryError = "Не вдалося відкрити «${item.displayName}»: ${error.message ?: "немає сумісної програми"}"
                    }
                },
                onRemove = { id -> galleryManager.remove(id); galleryItems = galleryManager.refresh() }
            )
            "diagnostics" -> DiagnosticsSectionFull(
                context = context,
                device = deviceDiag,
                app = appDiag,
                report = diagnosticReport,
                isExporting = isExporting,
                onRunDiagnostics = {
                    deviceDiag = DiagnosticsManager.collectDevice(context)
                    appDiag = DiagnosticsManager.collectApp(context, null)
                },
                onExport = {
                    val d = deviceDiag; val a = appDiag
                    if (d != null && a != null) {
                        isExporting = true
                        val text = DiagnosticExporter.toText(d, a)
                        diagnosticReport = text
                        val file = DiagnosticExporter.exportToFile(context, text, "diagnostic_report.txt")
                        val intent = DiagnosticExporter.createShareIntent(context, file)
                        context.startActivity(Intent.createChooser(intent, "Поділитися звітом"))
                        isExporting = false
                    }
                }
            )
            "calibration" -> CalibrationSectionFull(
                config = calibrationDraft,
                message = calibrationMessage,
                onTest = { selectedSection = "calibration-test" },
                onConfigChange = { calibrationDraft = it },
                onSave = {
                    runCatching {
                        val profileChanged = calibrationConfig.embeddingProfileId() != calibrationDraft.embeddingProfileId()
                        CalibrationConfig.save(context, calibrationDraft)
                        LocalFaceAnalyzer.resetPipeline()
                        calibrationConfig = calibrationDraft
                        calibrationMessage = if (profileChanged) {
                            "Застосовано. Профіль embedding змінився — старий індекс не порівнюватиметься; потрібна переіндексація фото."
                        } else {
                            "Застосовано. ONNX-сесії буде перестворено під час наступного аналізу."
                        }
                    }.onFailure { calibrationMessage = "Не вдалося застосувати: ${it.message}" }
                },
                onReset = {
                    val profileChanged = calibrationConfig.embeddingProfileId() != CalibrationConfig().embeddingProfileId()
                    val defaults = CalibrationConfig.reset(context)
                    LocalFaceAnalyzer.resetPipeline()
                    calibrationConfig = defaults
                    calibrationDraft = defaults
                    calibrationMessage = if (profileChanged) {
                        "Початкові параметри відновлено. Профіль повернувся до стандартного; потрібна переіндексація фото."
                    } else {
                        "Повернуто початкові параметри."
                    }
                },
                onImport = { calibrationPicker.launch(arrayOf("application/json", "text/json", "*/*")) },
                onExport = {
                    val file = DiagnosticExporter.exportToFile(context, calibrationDraft.toJson(), "prime_calibration.json")
                    val sendIntent = DiagnosticExporter.createShareIntent(context, file)
                    context.startActivity(Intent.createChooser(sendIntent, "Експортувати конфігурацію"))
                }
            )
            "history" -> HistorySectionFull(entries = historyEntries, onClear = { searchHistory.clear(); historyEntries = searchHistory.entries })
            "settings" -> SettingsSection(
                selectedTheme = selectedTheme,
                onThemeChange = { t -> selectedTheme = t; ThemeManager.setTheme(context, t) },
                notificationsEnabled = notificationsEnabled,
                onNotificationsChange = { v -> notificationsEnabled = v; ThemeManager.setNotificationsEnabled(context, v) }
            )
        }
    }
    }
}

private fun decodeSelectedBitmap(context: Context, uri: Uri): android.graphics.Bitmap {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        ?: throw IllegalStateException("Не вдалося відкрити фото.")
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Вибраний файл не є коректним растровим зображенням." }

    // Bound decoded memory on mid-range devices: never create a full-resolution bitmap.
    val maxDimension = 1600
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > maxDimension || bounds.outHeight / sampleSize > maxDimension) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
    }
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IllegalStateException("Не вдалося декодувати вибране фото.")
}

@Composable
private fun HomeSection() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("PRIME FACE SEARCH", color = MaterialTheme.colorScheme.primary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Text("Локальний пошук облич на основі RetinaFace та ArcFace MobileFaceNet. Усі дані обробляються на пристрої.", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(12.dp))
            listOf("• Імпорт фотографій", "• Виявлення облич через RetinaFace", "• ArcFace MobileFaceNet embeddings", "• Порівняння облич", "• Реальний пошук у відкритих пошукових системах", "• Відкриття знайдених сторінок за посиланнями", "• AES-256-GCM шифрування", "• 8 тем оформлення", "• Центр діагностики").forEach {
                Text(it, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

@Composable
private fun SearchSection(
    query: String, onQueryChange: (String) -> Unit, isSearching: Boolean,
    result: AggregatedSearchResult?, error: String?, onSearch: () -> Unit,
    onOpen: (String) -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("ЄДИНИЙ ПОШУК", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Text("Пошук у доступних відкритих пошукових системах.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 12.sp)
            Spacer(modifier = Modifier.height(8.dp))
            androidx.compose.material3.OutlinedTextField(
                value = query, onValueChange = onQueryChange,
                label = { Text("Пошуковий запит") },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = onSearch, modifier = Modifier.fillMaxWidth(), enabled = query.isNotBlank() && !isSearching,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                Text(if (isSearching) "ШУКАЮ…" else "РОЗПОЧАТИ ПОШУК")
            }
            if (isSearching) { Spacer(modifier = Modifier.height(8.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            error?.let { Spacer(modifier = Modifier.height(8.dp)); Text(it, color = StatusRed, fontSize = 13.sp) }
            result?.let { r ->
                Spacer(modifier = Modifier.height(12.dp))
                Text("Знайдено: ${r.totalFound} (дублікатів видалено: ${r.duplicatesRemoved})", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Text("Статуси джерел:", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                r.sourceStatuses.forEach { s ->
                    val statusText = when (s.status) {
                        SourceStatus.PENDING -> "⏳ очікування"
                        SourceStatus.SEARCHING -> "🔄 пошук…"
                        SourceStatus.COMPLETED -> "✅ завершено (${s.resultCount})"
                        SourceStatus.ERROR -> "❌ помилка"
                        SourceStatus.UNAVAILABLE -> "⚠️ недоступне"
                    }
                    val color = when (s.status) {
                        SourceStatus.COMPLETED -> StatusGreen
                        SourceStatus.ERROR -> StatusRed
                        SourceStatus.UNAVAILABLE -> StatusYellow
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Text("${s.sourceName}: $statusText", color = color, fontSize = 11.sp, modifier = Modifier.padding(vertical = 1.dp))
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Результати:", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                r.items.take(20).forEach { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background), shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).clickable { onOpen(item.url) }) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(item.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.url, color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Джерело: ${item.source} | ${item.type}", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelsSection(
    modelStatus: FaceModelStatus, isInstalling: Boolean, error: String?, onInstall: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("МОДЕЛІ RetinaFace / ArcFace", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Text("RetinaFace: ${if (modelStatus.retinaFaceReady) "✅ готова" else "❌ відсутня"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Text("ArcFace: ${if (modelStatus.arcFaceReady) "✅ готова" else "❌ відсутня"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Text("Розмір: ${modelStatus.totalBytes / 1024 / 1024} MB", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 12.sp)
            Spacer(modifier = Modifier.height(12.dp))
            if (isInstalling) {
                Text("Встановлення…", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                Button(onClick = onInstall, modifier = Modifier.fillMaxWidth(), enabled = !modelStatus.ready,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                    Text(if (modelStatus.ready) "МОДЕЛІ ВСТАНОВЛЕНІ" else "ВСТАНОВИТИ МОДЕЛІ")
                }
            }
            error?.let { Spacer(modifier = Modifier.height(8.dp)); Text(it, color = StatusRed, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun UnifiedResultsSection(
    searchResults: AggregatedSearchResult?,
    astra: AstraAi.AnalysisResult?,
    paginator: ResultPaginator?,
    loadedPage: PaginatedResult?,
    onShowMore: () -> Unit,
    onOpen: (String) -> Unit
) {
    var selectedPhoto by remember { mutableStateOf<SearchResultItem?>(null) }

    selectedPhoto?.let { photo ->
        var photoLoadFailed by remember(photo.url) { mutableStateOf(false) }
        androidx.compose.ui.window.Dialog(onDismissRequest = { selectedPhoto = null }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        photo.title,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier.fillMaxWidth().height(360.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.background),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = photo.url,
                            contentDescription = photo.title,
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                            onError = { photoLoadFailed = true },
                            modifier = Modifier.fillMaxSize()
                        )
                        if (photoLoadFailed) {
                            Text(
                                "Сервер не дозволив показати фото всередині програми. Відкрийте оригінал.",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(16.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(photo.source, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 11.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = { onOpen(photo.url) },
                        modifier = Modifier.fillMaxWidth().height(50.dp)
                    ) { Text("ВІДКРИТИ ОРИГІНАЛ ФОТО") }
                    val pageUrl = photo.snippet?.takeIf {
                        it.startsWith("https://", true) || it.startsWith("http://", true)
                    }
                    if (pageUrl != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = { onOpen(pageUrl) },
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) { Text("ВІДКРИТИ СТОРІНКУ ДЖЕРЕЛА") }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = { selectedPhoto = null },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) { Text("ЗАКРИТИ ПЕРЕГЛЯД") }
                }
            }
        }
    }


    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("РЕЗУЛЬТАТИ ПОШУКУ", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            if (searchResults == null) {
                Text("Немає результатів. Виконайте пошук у розділі «Пошук».", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 13.sp)
            } else {
                Text("Унікальних результатів: ${searchResults.items.size}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                val webPages = searchResults.items.filter { it.type == SearchResultType.PAGE }
                if (webPages.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("ВЕБСТОРІНКИ: ${webPages.size}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    webPages.take(30).forEach { item ->
                        Column(
                            modifier = Modifier.fillMaxWidth().clickable { onOpen(item.url) }.padding(vertical = 5.dp)
                        ) {
                            Text(item.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(item.url, color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            item.snippet?.takeIf { it.isNotBlank() }?.let {
                                Text(it, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                // Photo/video pagination
                loadedPage?.let { page ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Фото: ${page.displayedPhotoCount} / ${page.totalPhotos} | Відео: ${page.displayedVideoCount} / ${page.totalVideos}", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(4.dp))
                    // Responsive three-column photo gallery; tap a tile to inspect the image.
                    Text("Фото:", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    page.photos.chunked(3).forEach { photoRow ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            photoRow.forEach { item ->
                                Column(
                                    modifier = Modifier.weight(1f).clickable { selectedPhoto = item },
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    AsyncImage(
                                        model = item.url,
                                        contentDescription = item.title,
                                        modifier = Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(7.dp))
                                    )
                                    Text(item.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(item.source, color = MaterialTheme.colorScheme.primary, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            repeat(3 - photoRow.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                    // Video results are shown as tappable gallery tiles with a play marker.
                    Text("Відео:", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    page.videos.chunked(2).forEach { videoRow ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            videoRow.forEach { item ->
                                Column(
                                    modifier = Modifier.weight(1f)
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable { onOpen(item.url) }
                                        .padding(8.dp)
                                ) {
                                    item.snippet?.takeIf { it.startsWith("https://", ignoreCase = true) }?.let { thumbnail ->
                                        AsyncImage(
                                            model = thumbnail,
                                            contentDescription = item.title,
                                            modifier = Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(5.dp))
                                        )
                                    }
                                    Text("▶ ВІДЕО", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text(item.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    Text(item.source, color = MaterialTheme.colorScheme.primary, fontSize = 9.sp)
                                }
                            }
                            repeat(2 - videoRow.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                    val p = paginator
                    if (p?.hasMore() == true) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = onShowMore, modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                            Text("ПОКАЗАТИ ЩЕ")
                        }
                    } else {
                        Text("Більше результатів немає.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), fontSize = 11.sp)
                    }
                } ?: run {
                    Text("Завантаження початкової сторінки…", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 12.sp)
                }
            }
            astra?.let { a ->
                Spacer(modifier = Modifier.height(12.dp))
                Text("ASTRA AI АНАЛІЗ", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(a.summary, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                if (a.contradictions.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Суперечності:", color = StatusRed, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    a.contradictions.forEach { Text("  • $it", color = StatusRed, fontSize = 11.sp) }
                }
                if (a.recommendations.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Рекомендації:", color = StatusYellow, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    a.recommendations.forEach { Text("  • $it", color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp) }
                }
                Text("Джерел: ${a.sourceBreakdown.size} | Типів: ${a.typeBreakdown.size}", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun GallerySection(
    items: List<GalleryItem>, error: String?, onImport: () -> Unit, onOpen: (GalleryItem) -> Unit, onRemove: (String) -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("МОЇ МАТЕРІАЛИ", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = onImport, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                Text("ІМПОРТУВАТИ ФОТО/ВІДЕО")
            }
            Spacer(modifier = Modifier.height(8.dp))
            error?.let { Text(it, color = StatusRed, fontSize = 12.sp) }
            if (items.isEmpty()) {
                Text("Галерея порожня. Імпортуйте фото або відео.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 13.sp)
            } else {
                Text("Елементів: ${items.size}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                items.take(20).forEach { item ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        if (item.type == GalleryItemType.PHOTO) {
                            AsyncImage(
                                model = File(item.uri),
                                contentDescription = item.displayName,
                                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(6.dp))
                            )
                        } else {
                            Text("▶", color = MaterialTheme.colorScheme.primary, fontSize = 22.sp, modifier = Modifier.padding(horizontal = 12.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.displayName, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${item.type} | ${item.sizeBytes / 1024} KB", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), fontSize = 10.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Button(onClick = { onOpen(item) }) { Text("ВІДКРИТИ", fontSize = 9.sp) }
                            Button(onClick = { onRemove(item.id) }, colors = ButtonDefaults.buttonColors(containerColor = StatusRed, contentColor = Color.White)) {
                                Text("✕", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsSectionFull(
    context: Context, device: DeviceDiagnostics?, app: AppDiagnostics?,
    report: String?, isExporting: Boolean, onRunDiagnostics: () -> Unit, onExport: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("ДІАГНОСТИКА", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = onRunDiagnostics, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                Text("ПОВНА ДІАГНОСТИКА")
            }
            device?.let { d ->
                Spacer(modifier = Modifier.height(12.dp))
                Text("ПРИСТРІЙ", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("Модель: ${d.deviceModel}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("Android: ${d.androidVersion} (API ${d.sdkInt})", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("RAM: ${d.usedRamMb} MB / ${d.totalRamMb} MB (вільно: ${d.availableRamMb} MB)", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("Сховище: ${d.freeStorageMb} MB вільно / ${d.totalStorageMb} MB", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("Thermal: ${d.thermalStatus}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("CPU: ${d.cpuInfo}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            }
            app?.let { a ->
                Spacer(modifier = Modifier.height(8.dp))
                Text("ПРОГРАМА", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("RetinaFace: ${if (a.retinaFaceReady) "✅" else "❌"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("ArcFace: ${if (a.arcFaceReady) "✅" else "❌"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("ONNX Runtime: ${if (a.onnxRuntimeAvailable) "✅" else "❌"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("Проіндексовано фото: ${a.indexedPhotoCount}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("Проіндексовано облич: ${a.indexedFaceCount}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("Пошукових джерел: ${a.searchSourceCount}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                if (a.errors.isNotEmpty()) {
                    Text("Помилки:", color = StatusRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    a.errors.forEach { Text("  • $it", color = StatusRed, fontSize = 11.sp) }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onExport, modifier = Modifier.fillMaxWidth(), enabled = device != null && app != null && !isExporting,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                Text(if (isExporting) "ЕКСПОРТУЮ…" else "НАДІСЛАТИ ДІАГНОСТИКУ В CHATGPT")
            }
            report?.let { r ->
                Spacer(modifier = Modifier.height(8.dp))
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background), shape = RoundedCornerShape(8.dp)) {
                    Text(r.take(500), color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp, modifier = Modifier.padding(8.dp))
                }
            }
        }
    }
}

@Composable
private fun HistorySectionFull(entries: List<SearchHistoryEntry>, onClear: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("ІСТОРІЯ ПОШУКІВ", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                if (entries.isNotEmpty()) {
                    Button(onClick = onClear, colors = ButtonDefaults.buttonColors(containerColor = StatusRed, contentColor = Color.White)) {
                        Text("ОЧИСТИТИ", fontSize = 10.sp)
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (entries.isEmpty()) {
                Text("Історія порожня.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 13.sp)
            } else {
                Text("Записів: ${entries.size}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                entries.take(20).forEach { entry ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background), shape = RoundedCornerShape(6.dp)) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text("${entry.formattedDate} — ${entry.searchType}", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text("Запит: ${entry.query}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Результатів: ${entry.resultCount} | Джерел: ${entry.sourcesUsed.size}", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 10.sp)
                            Text("Статус: ${entry.status}", color = if (entry.status == "completed") StatusGreen else StatusRed, fontSize = 10.sp)
                        }
                    }
                }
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
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("НАЛАШТУВАННЯ", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(12.dp))
            Text("Тема оформлення", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(8.dp))
            AppTheme.entries.forEach { theme ->
                Row(modifier = Modifier.fillMaxWidth().clickable { onThemeChange(theme) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (selectedTheme == theme) "●" else "○", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, modifier = Modifier.padding(end = 8.dp))
                    Text(theme.displayName, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text("Сповіщення", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth().clickable { onNotificationsChange(!notificationsEnabled) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (notificationsEnabled) "●" else "○", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, modifier = Modifier.padding(end = 8.dp))
                Text(if (notificationsEnabled) "Увімкнено" else "Вимкнено", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
            }
        }
    }
}


@Composable
private fun CalibrationSectionFull(
    config: CalibrationConfig,
    message: String?,
    onTest: () -> Unit,
    onConfigChange: (CalibrationConfig) -> Unit,
    onSave: () -> Unit,
    onReset: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("PRIME CALIBRATION LAB", color = MaterialTheme.colorScheme.primary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text("Зміни параметри, збережи їх і повтори аналіз без перевстановлення APK.", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)

            Text("RetinaFace confidence: ${"%.2f".format(config.retinaConfidenceThreshold)}")
            Slider(
                value = config.retinaConfidenceThreshold,
                onValueChange = { onConfigChange(config.copy(retinaConfidenceThreshold = it)) },
                valueRange = 0.01f..0.99f,
                steps = 97
            )

            Text("ArcFace similarity threshold: ${"%.2f".format(config.similarityThreshold)}")
            Slider(
                value = config.similarityThreshold,
                onValueChange = { onConfigChange(config.copy(similarityThreshold = it)) },
                valueRange = 0.0f..1.0f,
                steps = 99
            )

            Text("NMS threshold: ${"%.2f".format(config.nmsThreshold)}")
            Slider(
                value = config.nmsThreshold,
                onValueChange = { onConfigChange(config.copy(nmsThreshold = it)) },
                valueRange = 0.05f..0.95f,
                steps = 89
            )

            Text("Pre-NMS candidates: ${config.preNmsTopK}")
            Slider(
                value = config.preNmsTopK.toFloat(),
                onValueChange = { onConfigChange(config.copy(preNmsTopK = it.toInt().coerceIn(100, 10000))) },
                valueRange = 100f..10000f,
                steps = 98
            )

            Text("Maximum detected faces: ${config.maxFaces}")
            Slider(
                value = config.maxFaces.toFloat(),
                onValueChange = { onConfigChange(config.copy(maxFaces = it.toInt().coerceIn(1, 500))) },
                valueRange = 1f..500f,
                steps = 48
            )

            Text("ArcFace color space: ${config.arcFaceColorSpace}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onConfigChange(config.copy(arcFaceColorSpace = "RGB")) }) { Text("RGB") }
                Button(onClick = { onConfigChange(config.copy(arcFaceColorSpace = "BGR")) }) { Text("BGR") }
            }

            Text("Normalization divisor: ${config.arcFaceNormalizationDivisor}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onConfigChange(config.copy(arcFaceNormalizationDivisor = 127.5f)) }) { Text("127.5") }
                Button(onClick = { onConfigChange(config.copy(arcFaceNormalizationDivisor = 128.0f)) }) { Text("128") }
            }

            Text("ONNX execution provider: ${config.executionProvider}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onConfigChange(config.copy(executionProvider = "AUTO")) }) { Text("NNAPI → CPU") }
                Button(onClick = { onConfigChange(config.copy(executionProvider = "CPU")) }) { Text("CPU") }
            }

            Text("Alignment: 5-point similarity (перевірений режим; альтернативні алгоритми ще не реалізовані).", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f), fontSize = 11.sp)

            Button(onClick = onSave, modifier = Modifier.fillMaxWidth()) { Text("ЗБЕРЕГТИ Й ЗАСТОСУВАТИ") }
            Button(onClick = onTest, modifier = Modifier.fillMaxWidth()) { Text("ПЕРЕЙТИ ДО ТЕСТУВАННЯ ФОТО") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onReset, modifier = Modifier.weight(1f)) { Text("СКИНУТИ") }
                Button(onClick = onImport, modifier = Modifier.weight(1f)) { Text("ІМПОРТ JSON") }
                Button(onClick = onExport, modifier = Modifier.weight(1f)) { Text("ЕКСПОРТ JSON") }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp) }
        }
    }
}
