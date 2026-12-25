package ua.prime.facesearch

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
            var activeTheme by remember { mutableStateOf(ThemeManager.getTheme(this@MainActivity)) }
            PrimeFaceSearchTheme(activeTheme) {
                PrimeFaceSearchApp(
                    selectedTheme = activeTheme,
                    onThemeChange = { theme ->
                        ThemeManager.setTheme(this@MainActivity, theme)
                        activeTheme = theme
                    }
                )
            }
        }
    }
}

@Composable
private fun PrimeFaceSearchApp(
    selectedTheme: AppTheme,
    onThemeChange: (AppTheme) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedSection by remember { mutableStateOf("home") }
    var notificationsEnabled by remember { mutableStateOf(ThemeManager.isNotificationsEnabled(context)) }

    // Photo/face state
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    var photoBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var isLoadingPhoto by remember { mutableStateOf(false) }
    var primaryPhotoRequestId by remember { mutableStateOf(0) }
    var analysis by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var isAnalyzing by remember { mutableStateOf(false) }
    var photoError by remember { mutableStateOf<String?>(null) }
    var comparison by remember { mutableStateOf<FaceComparisonReport?>(null) }
    var comparisonText by remember { mutableStateOf<String?>(null) }

    // Second photo for comparison
    var photo2Uri by remember { mutableStateOf<Uri?>(null) }
    var photo2Bitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var isLoadingPhoto2 by remember { mutableStateOf(false) }
    var secondaryPhotoRequestId by remember { mutableStateOf(0) }
    var analysis2 by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var isAnalyzing2 by remember { mutableStateOf(false) }
    var photo2Error by remember { mutableStateOf<String?>(null) }
    var isComparing by remember { mutableStateOf(false) }
    // Invalidates in-flight face operations whenever either selected photo changes.
    var faceOperationRequestId by remember { mutableStateOf(0) }

    // Model state
    var modelStatus by remember { mutableStateOf(FaceModelManager.status(context)) }
    var isDownloadingModels by remember { mutableStateOf(false) }
    var modelError by remember { mutableStateOf<String?>(null) }

    // Search state
    var searchQuery by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<AggregatedSearchResult?>(null) }
    var liveSearchStatuses by remember { mutableStateOf(SearchAggregator.sources.map { SourceStatusUpdate(it.name, SourceStatus.PENDING) }) }
    var liveSearchItems by remember { mutableStateOf(emptyList<SearchResultItem>()) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var astraResult by remember { mutableStateOf<AstraAi.AnalysisResult?>(null) }
    var paginator by remember { mutableStateOf<ResultPaginator?>(null) }
    var loadedPage by remember { mutableStateOf<PaginatedResult?>(null) }

    // Diagnostics state
    var deviceDiag by remember { mutableStateOf<DeviceDiagnostics?>(null) }
    var appDiag by remember { mutableStateOf<AppDiagnostics?>(null) }
    var diagnosticReport by remember { mutableStateOf<String?>(null) }
    var isExporting by remember { mutableStateOf(false) }

    // Gallery state
    val galleryManager = remember { GalleryManager(context) }
    var galleryItems by remember { mutableStateOf(galleryManager.items) }

    // History state
    val searchHistory = remember { SearchHistory() }
    var historyEntries by remember { mutableStateOf(searchHistory.entries) }

    // Install the models bundled in the APK automatically on first launch.
    // This is an offline asset copy into app-private storage, not a network download.
    LaunchedEffect(Unit) {
        if (!modelStatus.ready) {
            isDownloadingModels = true
            modelError = null
            try {
                modelStatus = withContext(Dispatchers.IO) {
                    FaceModelManager.installBundledModels(context)
                }
            } catch (error: Exception) {
                modelError = error.message ?: "Не вдалося підготувати вбудовані моделі."
            } finally {
                isDownloadingModels = false
            }
        }
    }

    // Decode selected media off the main thread so large/cloud-backed photos do not freeze
    // the Compose screen. Keep the URI visible and show an explicit loading state meanwhile.
    fun loadPrimaryPhoto(uri: Uri, failureMessage: String) {
        faceOperationRequestId += 1
        isAnalyzing = false
        isComparing = false
        comparisonText = null
        analysis = null
        analysis2 = null
        val requestId = primaryPhotoRequestId + 1
        primaryPhotoRequestId = requestId
        photoUri = uri
        photoBitmap = null
        isLoadingPhoto = true
        analysis = null
        photoError = null
        comparison = null
        scope.launch {
            try {
                val decoded = withContext(Dispatchers.IO) { decodeSelectedBitmap(context, uri) }
                if (primaryPhotoRequestId == requestId) {
                    photoBitmap = decoded
                } else {
                    // A newer picker result superseded this decode; never show stale media.
                    decoded.recycle()
                }
            } catch (e: Exception) {
                if (primaryPhotoRequestId == requestId) {
                    photoUri = null
                    photoBitmap = null
                    photoError = e.message?.takeIf { it.isNotBlank() } ?: failureMessage
                }
            } finally {
                if (primaryPhotoRequestId == requestId) isLoadingPhoto = false
            }
        }
    }

    fun loadSecondaryPhoto(uri: Uri) {
        faceOperationRequestId += 1
        isAnalyzing = false
        isComparing = false
        comparisonText = null
        analysis2 = null
        val requestId = secondaryPhotoRequestId + 1
        secondaryPhotoRequestId = requestId
        photo2Uri = uri
        photo2Bitmap = null
        isLoadingPhoto2 = true
        analysis2 = null
        photo2Error = null
        comparison = null
        scope.launch {
            try {
                val decoded = withContext(Dispatchers.IO) { decodeSelectedBitmap(context, uri) }
                if (secondaryPhotoRequestId == requestId) {
                    photo2Bitmap = decoded
                } else {
                    // Ignore a late result from an older secondary-photo selection.
                    decoded.recycle()
                }
            } catch (e: Exception) {
                if (secondaryPhotoRequestId == requestId) {
                    photo2Uri = null
                    photo2Bitmap = null
                    photo2Error = e.message?.takeIf { it.isNotBlank() } ?: "Не вдалося відкрити друге фото."
                }
            } finally {
                if (secondaryPhotoRequestId == requestId) isLoadingPhoto2 = false
            }
        }
    }

    // Photo picker
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) loadPrimaryPhoto(uri, "Помилка завантаження фото.")
    }

    // Google Photos / Android cloud media picker. Google Photos can expose backed-up
    // media through Android's cloud media provider when the user enables that setting.
    val googlePhotosPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) loadPrimaryPhoto(uri, "Не вдалося прочитати вибране фото. Спробуйте інший файл.")
    }

    // Google Drive is exposed through Android's Storage Access Framework provider.
    // The user chooses the account/file in the system UI; persist read permission.
    val drivePhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            loadPrimaryPhoto(uri, "Не вдалося прочитати фото з Google Диска. Спробуйте інший файл.")
        }
    }

    // Second photo picker
    val photoPicker2 = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) loadSecondaryPhoto(uri)
    }

    // Gallery import picker
    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val mimeType = context.contentResolver.getType(uri).orEmpty()
            val type = if (mimeType.startsWith("video/")) GalleryItemType.VIDEO else GalleryItemType.PHOTO
            val extension = if (type == GalleryItemType.VIDEO) "mp4" else "jpg"
            val name = "import_${System.currentTimeMillis()}.$extension"
            galleryManager.import(uri, name, type)
            galleryItems = galleryManager.items
        }
    }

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
            "home" to "🏠 ГОЛОВНА",
            "search" to "🔍 ПОШУК",
            "models" to "🤖 МОДЕЛІ",
            "results" to "📊 РЕЗУЛЬТАТИ",
            "gallery" to "📁 МАТЕРІАЛИ",
            "diagnostics" to "🔧 ДІАГНОСТИКА",
            "history" to "📜 ІСТОРІЯ",
            "settings" to "⚙️ НАЛАШТУВАННЯ"
        )

        // Large, touch-friendly navigation: two columns, four rows.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            sections.chunked(2).forEach { rowSections ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowSections.forEach { (key, label) ->
                        Button(
                            onClick = { selectedSection = key },
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (selectedSection == key) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                contentColor = if (selectedSection == key) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(label, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        when (selectedSection) {
            "home" -> FaceAnalysisSection(
                primaryUri = photoUri,
                secondaryUri = photo2Uri,
                primaryBitmap = photoBitmap,
                secondaryBitmap = photo2Bitmap,
                isLoadingPrimary = isLoadingPhoto,
                isLoadingSecondary = isLoadingPhoto2,
                primaryAnalysis = analysis,
                secondaryAnalysis = analysis2,
                comparisonText = comparisonText,
                modelStatus = modelStatus,
                isInstalling = isDownloadingModels,
                isAnalyzing = isAnalyzing,
                isComparing = isComparing,
                error = photoError ?: photo2Error ?: modelError,
                onPickPrimary = { googlePhotosPicker.launch(
                    androidx.activity.result.PickVisualMediaRequest(
                        ActivityResultContracts.PickVisualMedia.ImageOnly
                    )
                ) },
                onPickDrive = { drivePhotoPicker.launch(arrayOf("image/*")) },
                onPickSecondary = { photoPicker2.launch("image/*") },
                onInstallModels = {
                    isDownloadingModels = true
                    modelError = null
                    scope.launch {
                        try {
                            modelStatus = withContext(Dispatchers.IO) {
                                FaceModelManager.installBundledModels(context)
                            }
                        } catch (e: Exception) {
                            modelError = e.message ?: "Не вдалося встановити моделі."
                        } finally {
                            isDownloadingModels = false
                        }
                    }
                },
                onAnalyze = {
                    val bitmap = photoBitmap
                    when {
                        photoUri == null -> photoError = "Спочатку оберіть фото."
                        bitmap == null -> photoError = "Фото не вдалося декодувати. Оберіть його ще раз."
                        isAnalyzing -> Unit
                        else -> {
                            val operationId = faceOperationRequestId + 1
                            faceOperationRequestId = operationId
                            isAnalyzing = true
                            photoError = null
                            scope.launch {
                                try {
                                    if (!modelStatus.ready) {
                                        isDownloadingModels = true
                                        modelStatus = withContext(Dispatchers.IO) {
                                            FaceModelManager.installBundledModels(context)
                                        }
                                    }
                                    val result = withContext(Dispatchers.Default) {
                                        LocalFaceAnalyzer.analyze(context, bitmap)
                                    }
                                    if (faceOperationRequestId == operationId) {
                                        analysis = result
                                        if (result.faces.isEmpty()) {
                                            photoError = "YuNet не знайшла обличчя на цьому фото. Спробуйте чіткіше фото, де обличчя добре видно."
                                        }
                                    }
                                } catch (e: Exception) {
                                    if (faceOperationRequestId == operationId) {
                                        photoError = "${e::class.java.simpleName}: ${e.message ?: "Помилка аналізу фото."}"
                                        modelStatus = FaceModelManager.status(context)
                                    }
                                } finally {
                                    isDownloadingModels = false
                                    if (faceOperationRequestId == operationId) {
                                        isAnalyzing = false
                                    }
                                }
                            }
                        }
                    }
                },
                onCompare = {
                    val first = photoBitmap
                    val second = photo2Bitmap
                    when {
                        photoUri == null || photo2Uri == null ->
                            photoError = "Оберіть обидва фото для порівняння."
                        first == null || second == null ->
                            photoError = "Одне з фото не вдалося прочитати. Оберіть його повторно."
                        isComparing -> Unit
                        else -> {
                            val operationId = faceOperationRequestId + 1
                            faceOperationRequestId = operationId
                            isComparing = true
                            photoError = null
                            photo2Error = null
                            comparisonText = null
                            scope.launch {
                                try {
                                    if (!modelStatus.ready) {
                                        isDownloadingModels = true
                                        modelStatus = withContext(Dispatchers.IO) {
                                            FaceModelManager.installBundledModels(context)
                                        }
                                    }
                                    val pair = withContext(Dispatchers.Default) {
                                        val a = LocalFaceAnalyzer.analyze(context, first)
                                        val b = LocalFaceAnalyzer.analyze(context, second)
                                        check(a.faces.isNotEmpty()) { "На першому фото обличчя не знайдено." }
                                        check(b.faces.isNotEmpty()) { "На другому фото обличчя не знайдено." }
                                        val best = a.faces.flatMap { faceA ->
                                            b.faces.map { faceB ->
                                                LocalFaceAnalyzer.cosineSimilarity(faceA.embedding, faceB.embedding)
                                            }
                                        }.maxOrNull() ?: 0.0
                                        Triple(a, b, best)
                                    }
                                    if (faceOperationRequestId == operationId) {
                                        analysis = pair.first
                                        analysis2 = pair.second
                                        comparisonText = "Найкраща схожість: ${(pair.third.coerceIn(0.0, 1.0) * 100).toInt()}%"
                                    }
                                } catch (e: Exception) {
                                    if (faceOperationRequestId == operationId) {
                                        photoError = "${e::class.java.simpleName}: ${e.message ?: "Помилка порівняння."}"
                                        modelStatus = FaceModelManager.status(context)
                                    }
                                } finally {
                                    isDownloadingModels = false
                                    if (faceOperationRequestId == operationId) {
                                        isComparing = false
                                    }
                                }
                            }
                        }
                    }
                }
            )
            "search" -> SearchSection(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                isSearching = isSearching,
                result = searchResults,
                error = searchError,
                onSearch = {
                    if (searchQuery.isNotBlank()) {
                        val submittedQuery = searchQuery.trim()
                        isSearching = true
                        searchError = null
                        liveSearchStatuses = SearchAggregator.sources.map { SourceStatusUpdate(it.name, SourceStatus.PENDING) }
                        liveSearchItems = emptyList()
                        searchResults = AggregatedSearchResult(emptyList(), liveSearchStatuses, 0, 0)
                        astraResult = null
                        paginator = null
                        loadedPage = null
                        scope.launch {
                            try {
                                val run = SearchAggregator.searchAll(submittedQuery) { status, sourceItems ->
                                    withContext(Dispatchers.Main.immediate) {
                                        liveSearchStatuses = liveSearchStatuses.map { current ->
                                            if (current.sourceName == status.sourceName) status else current
                                        }
                                        liveSearchItems = SearchAggregator.deduplicate(liveSearchItems + sourceItems).first
                                        searchResults = AggregatedSearchResult(
                                            liveSearchItems, liveSearchStatuses, liveSearchItems.size, 0
                                        )
                                    }
                                }
                                liveSearchStatuses = run.statuses
                                val unique = run.items
                                val photos = unique.filter { it.type == SearchResultType.PHOTO }
                                val videos = unique.filter { it.type == SearchResultType.VIDEO }
                                val pag = ResultPaginator(photos, videos)
                                searchResults = AggregatedSearchResult(
                                    unique, run.statuses, unique.size, run.duplicatesRemoved
                                )
                                astraResult = AstraAi.analyze(unique)
                                paginator = pag
                                loadedPage = pag.loadNextPage()
                                searchHistory.add(SearchHistoryEntry(
                                    id = System.currentTimeMillis().toString(),
                                    query = submittedQuery,
                                    searchType = "unified",
                                    sourcesUsed = run.statuses.filter { it.status == SourceStatus.COMPLETED }.map { it.sourceName },
                                    resultCount = unique.size,
                                    status = if (run.statuses.any { it.status == SourceStatus.COMPLETED }) "completed" else "failed",
                                    timestampMillis = System.currentTimeMillis(),
                                    resultUrls = unique.map { it.url }
                                ))
                                historyEntries = searchHistory.entries
                                // Keep live source statuses and failure reasons visible after search.
                                // The Results tab remains available for the photo/video gallery.
                            } catch (e: Exception) {
                                searchError = e.message ?: "Помилка пошуку."
                            } finally {
                                isSearching = false
                            }
                        }
                    }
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
                }
            )
            "gallery" -> GallerySection(
                items = galleryItems,
                onImport = { galleryPicker.launch("*/*") },
                onRemove = { id -> galleryManager.remove(id); galleryItems = galleryManager.items }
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
            "history" -> HistorySectionFull(entries = historyEntries, onClear = { searchHistory.clear(); historyEntries = searchHistory.entries })
            "settings" -> SettingsSection(
                selectedTheme = selectedTheme,
                onThemeChange = onThemeChange,
                notificationsEnabled = notificationsEnabled,
                onNotificationsChange = { v -> notificationsEnabled = v; ThemeManager.setNotificationsEnabled(context, v) }
            )
        }
    }
}

private fun decodeSelectedBitmap(context: Context, uri: Uri): android.graphics.Bitmap {
    val resolver = context.contentResolver
    // Photo Picker / Google Photos may return cloud-backed content URIs and HEIC/HEIF.
    // Prefer ImageDecoder on Android 9+; it understands platform-supported still formats.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        try {
            val source = ImageDecoder.createSource(resolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val maxDimension = 2048
                val width = info.size.width
                val height = info.size.height
                val scale = minOf(1.0, maxDimension.toDouble() / maxOf(width, height))
                if (scale < 1.0) {
                    decoder.setTargetSize(
                        (width * scale).toInt().coerceAtLeast(1),
                        (height * scale).toInt().coerceAtLeast(1)
                    )
                }
                decoder.isMutableRequired = false
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (imageDecoderError: Exception) {
            // Fall through to BitmapFactory for providers/formats ImageDecoder cannot read.
        }
    }

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        ?: throw IllegalStateException("Системний провайдер не відкрив вибране фото. Перевірте доступ до файлу та спробуйте вибрати його ще раз.")
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        throw IllegalArgumentException("Файл не є підтримуваним растровим зображенням (JPEG, PNG або WebP).")
    }
    val maxDimension = 2048
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > maxDimension || bounds.outHeight / sampleSize > maxDimension) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
    }
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IllegalStateException("Не вдалося декодувати вибране фото. Спробуйте зберегти його на пристрій і вибрати знову.")
}

@Composable
private fun FaceAnalysisSection(
    primaryUri: Uri?,
    secondaryUri: Uri?,
    primaryBitmap: android.graphics.Bitmap?,
    secondaryBitmap: android.graphics.Bitmap?,
    isLoadingPrimary: Boolean,
    isLoadingSecondary: Boolean,
    primaryAnalysis: LocalFaceAnalysis?,
    secondaryAnalysis: LocalFaceAnalysis?,
    comparisonText: String?,
    modelStatus: FaceModelStatus,
    isInstalling: Boolean,
    isAnalyzing: Boolean,
    isComparing: Boolean,
    error: String?,
    onPickPrimary: () -> Unit,
    onPickDrive: () -> Unit,
    onPickSecondary: () -> Unit,
    onInstallModels: () -> Unit,
    onAnalyze: () -> Unit,
    onCompare: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("ЛОКАЛЬНИЙ АНАЛІЗ ОБЛИЧ", color = MaterialTheme.colorScheme.primary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text("YuNet знаходить обличчя, SFace створює ознаки для порівняння. Обробка фото виконується на пристрої.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f), fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Text("YuNet: ${if (modelStatus.yunetReady) "ГОТОВА" else "НЕ ВСТАНОВЛЕНА"}  ·  SFace: ${if (modelStatus.sfaceReady) "ГОТОВА" else "НЕ ВСТАНОВЛЕНА"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            if (!modelStatus.ready) {
                Button(onClick = onInstallModels, enabled = !isInstalling, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(if (isInstalling) "ВСТАНОВЛЕННЯ МОДЕЛЕЙ…" else "ВСТАНОВИТИ МОДЕЛІ")
                }
                if (isInstalling) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(12.dp))
            Text("ФОТО ДЛЯ АНАЛІЗУ", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Button(onClick = onPickPrimary, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(if (primaryUri == null) "ОБРАТИ З ФОТОПІКЕРА" else "ЗАМІНИТИ ФОТО")
            }
            Button(onClick = onPickDrive, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text("ВІДКРИТИ ФАЙЛ У GOOGLE ДИСКУ")
            }
            Text(
                "Фото: системний Photo Picker (Google Фото покаже хмарні матеріали, якщо доступний як провайдер). Диск: виберіть окремий файл у провайдері Google Drive. Це не повний перегляд хмарного акаунта.",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 11.sp
            )
            if (isLoadingPrimary) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text("ЗАВАНТАЖУЮ ПЕРШЕ ФОТО…", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
            }
            if (primaryUri != null) {
                if (primaryBitmap != null && !primaryBitmap.isRecycled) {
                    Image(
                        bitmap = primaryBitmap.asImageBitmap(),
                        contentDescription = "Перше вибране фото",
                        modifier = Modifier.fillMaxWidth().height(180.dp),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Text("Фото вибране, але не вдалося декодувати його для перегляду.", color = StatusRed, fontSize = 12.sp)
                }
            }
            Button(
                onClick = onAnalyze,
                enabled = !isLoadingPrimary && !isAnalyzing,
                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text(
                    when {
                        isLoadingPrimary -> "ЗАВАНТАЖУЮ ФОТО…"
                        isAnalyzing -> "АНАЛІЗУЮ ФОТО…"
                        primaryUri == null -> "ОБЕРІТЬ ФОТО ДЛЯ АНАЛІЗУ"
                        primaryBitmap == null -> "ФОТО НЕ ГОТОВЕ — ПЕРЕОБЕРІТЬ"
                        isInstalling -> "МОДЕЛІ ГОТУЮТЬСЯ — АНАЛІЗ ЗАПУСТИТЬСЯ ПІСЛЯ ПІДГОТОВКИ"
                        !modelStatus.ready -> "ПІДГОТУВАТИ МОДЕЛІ ТА ЗНАЙТИ ОБЛИЧЧЯ"
                        else -> "ЗНАЙТИ ОБЛИЧЧЯ (YuNet + SFace)"
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
            if (primaryUri == null) {
                Text("Спочатку оберіть фото, щоб активувати аналіз.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 12.sp)
            }
            primaryAnalysis?.let { result ->
                Text("На першому фото знайдено облич: ${result.faces.size}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                result.faces.forEach { face -> Text("Обличчя #${face.index} · впевненість YuNet: ${(face.confidence * 100).toInt()}%", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp) }
            }
            Spacer(Modifier.height(12.dp))
            Text("ПОРІВНЯТИ ДВА ФОТО", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Button(onClick = onPickSecondary, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (secondaryUri == null) "ОБРАТИ ДРУГЕ ФОТО" else "ЗАМІНИТИ ДРУГЕ ФОТО") }
            if (isLoadingSecondary) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text("ЗАВАНТАЖУЮ ДРУГЕ ФОТО…", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
            }
            if (secondaryUri != null) {
                if (secondaryBitmap != null && !secondaryBitmap.isRecycled) {
                    Image(
                        bitmap = secondaryBitmap.asImageBitmap(),
                        contentDescription = "Друге вибране фото",
                        modifier = Modifier.fillMaxWidth().height(180.dp),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Text("Друге фото вибране, але не вдалося декодувати його для перегляду.", color = StatusRed, fontSize = 12.sp)
                }
            }
            Button(onClick = onCompare, enabled = !isLoadingPrimary && !isLoadingSecondary && !isComparing, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(
                    when {
                        isLoadingPrimary || isLoadingSecondary -> "ЗАВАНТАЖЕННЯ ФОТО…"
                        isComparing -> "ПОРІВНЮЮ…"
                        primaryUri == null || secondaryUri == null -> "ОБЕРІТЬ ДВА ФОТО ДЛЯ ПОРІВНЯННЯ"
                        primaryBitmap == null || secondaryBitmap == null -> "ФОТО НЕ ГОТОВІ — ПЕРЕОБЕРІТЬ"
                        isInstalling -> "МОДЕЛІ ГОТУЮТЬСЯ — ПОРІВНЯННЯ ЗАПУСТИТЬСЯ ПІСЛЯ ПІДГОТОВКИ"
                        !modelStatus.ready -> "ПІДГОТУВАТИ МОДЕЛІ ТА ПОРІВНЯТИ"
                        else -> "ПОРІВНЯТИ СХОЖІСТЬ"
                    },
                    fontWeight = FontWeight.Bold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
            secondaryAnalysis?.let { Text("На другому фото знайдено облич: ${it.faces.size}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp) }
            comparisonText?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            error?.let { Text(it, color = StatusRed, fontSize = 12.sp) }
        }
    }
}

@Composable
private fun HomeSection() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("PRIME FACE SEARCH", color = MaterialTheme.colorScheme.primary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Text("Локальний пошук облич на основі YuNet та SFace. Усі дані обробляються на пристрої.", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(12.dp))
            listOf("• Імпорт фотографій", "• Виявлення облич через YuNet", "• SFace embeddings", "• Порівняння облич", "• Пошук у ${SearchAggregator.sources.size} відкритих джерелах", "• Deep Web index (Common Crawl, Wayback...)", "• AES-256-GCM шифрування", "• 8 тем оформлення", "• Центр діагностики").forEach {
                Text(it, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

@Composable
private fun SearchSection(
    query: String, onQueryChange: (String) -> Unit, isSearching: Boolean,
    result: AggregatedSearchResult?, error: String?, onSearch: () -> Unit
) {
    val context = LocalContext.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("ЄДИНИЙ ПОШУК", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Text("Пошук у ${SearchAggregator.sources.size} веб-, фото-, відео- та архівних джерелах паралельно.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 12.sp)
            Spacer(modifier = Modifier.height(8.dp))
            androidx.compose.material3.OutlinedTextField(
                value = query, onValueChange = onQueryChange,
                label = { Text("Пошуковий запит") },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = onSearch, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = query.isNotBlank() && !isSearching,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                Text(if (isSearching) "ШУКАЮ…" else "РОЗПОЧАТИ ПОШУК")
            }
            if (isSearching) { Spacer(modifier = Modifier.height(8.dp)); LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            error?.let { Spacer(modifier = Modifier.height(8.dp)); Text(it, color = StatusRed, fontSize = 13.sp) }
            result?.let { r ->
                Spacer(modifier = Modifier.height(12.dp))
                Text("Знайдено: ${r.totalFound} (дублікатів видалено: ${r.duplicatesRemoved})", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                val completedSources = r.sourceStatuses.count { it.status == SourceStatus.COMPLETED }
                val unavailableSources = r.sourceStatuses.count { it.status == SourceStatus.UNAVAILABLE }
                val failedSources = r.sourceStatuses.count { it.status == SourceStatus.ERROR }
                Text(
                    "Джерела: $completedSources працюють · $unavailableSources тимчасово недоступні · $failedSources технічних помилок",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    "Недоступні сайти можна відкрити вручну: натисніть на їхній рядок.",
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                    fontSize = 11.sp
                )
                r.sourceStatuses.forEach { sourceStatus ->
                    val statusText = when (sourceStatus.status) {
                        SourceStatus.PENDING -> "⏳ очікування"
                        SourceStatus.SEARCHING -> "🔄 пошук…"
                        SourceStatus.COMPLETED -> "✅ завершено (${sourceStatus.resultCount})"
                        SourceStatus.ERROR -> "❌ технічна помилка"
                        SourceStatus.UNAVAILABLE -> "⚠️ недоступне"
                    }
                    val color = when (sourceStatus.status) {
                        SourceStatus.COMPLETED -> StatusGreen
                        SourceStatus.ERROR -> StatusRed
                        SourceStatus.UNAVAILABLE -> StatusYellow
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    val source = SearchAggregator.sources.firstOrNull { it.name == sourceStatus.sourceName }
                    val canOpenManually = source != null && sourceStatus.status != SourceStatus.COMPLETED
                    Text(
                        "${sourceStatus.sourceName}: $statusText" + if (canOpenManually) "  ↗ ВІДКРИТИ" else "",
                        color = color,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = canOpenManually) {
                                val targetUrl = SearchAggregator.buildUrl(source!!, query)
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
                                }
                            }
                            .padding(vertical = 3.dp)
                    )
                    sourceStatus.errorMessage?.let { detail ->
                        Text("  $detail", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), fontSize = 10.sp)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Результати:", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                if (r.items.isEmpty()) {
                    Text("Реальних результатів не отримано. Перевірте статуси джерел вище або повторіть пошук пізніше.",
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 12.sp)
                }
                r.items.forEach { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background), shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).clickable {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url))) }
                        }) {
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
            Text("МОДЕЛІ YuNet / SFace", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Text("YuNet: ${if (modelStatus.yunetReady) "✅ готова" else "❌ відсутня"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Text("SFace: ${if (modelStatus.sfaceReady) "✅ готова" else "❌ відсутня"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
            Text("Розмір: ${modelStatus.totalBytes / 1024 / 1024} MB", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 12.sp)
            Spacer(modifier = Modifier.height(12.dp))
            if (isInstalling) {
                Text("Встановлення…", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                Button(onClick = onInstall, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !modelStatus.ready,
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
    onShowMore: () -> Unit
) {
    val context = LocalContext.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("РЕЗУЛЬТАТИ ПОШУКУ", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            if (searchResults == null) {
                Text("Немає результатів. Виконайте пошук у розділі «Пошук».", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 13.sp)
            } else {
                Text("Унікальних результатів: ${searchResults.items.size}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                val pageItems = searchResults.items.filter {
                    it.type == SearchResultType.PAGE || it.type == SearchResultType.PROFILE || it.type == SearchResultType.UNKNOWN
                }
                if (pageItems.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Вебсторінки:", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    pageItems.forEach { item ->
                        Text("• ${item.title} (${item.source})", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().clickable {
                                openSearchResult(context, item.url)
                            }.padding(vertical = 3.dp))
                        Text(item.url, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                            fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().clickable { openSearchResult(context, item.url) })
                    }
                }
                // Photo/video pagination
                loadedPage?.let { page ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Фото: ${page.displayedPhotoCount} / ${page.totalPhotos} | Відео: ${page.displayedVideoCount} / ${page.totalVideos}", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(4.dp))
                    // Found photos are shown as a compact, tappable thumbnail gallery.
                    Text("ФОТОГАЛЕРЕЯ", color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    page.photos.chunked(2).forEach { rowItems ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowItems.forEach { item ->
                                SearchResultTile(item = item, modifier = Modifier.weight(1f)) {
                                    openSearchResult(context, item.url)
                                }
                            }
                            if (rowItems.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                    if (page.photos.isEmpty()) {
                        Text("Фото за цим запитом не знайдено.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 12.sp)
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text("ВІДЕО", color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    page.videos.chunked(2).forEach { rowItems ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowItems.forEach { item ->
                                SearchResultTile(item = item, modifier = Modifier.weight(1f)) {
                                    openSearchResult(context, item.url)
                                }
                            }
                            if (rowItems.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                    if (page.videos.isEmpty()) {
                        Text("Відео за цим запитом не знайдено.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 12.sp)
                    }
                    val p = paginator
                    if (p?.hasMore() == true) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = onShowMore, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                            Text("ПОКАЗАТИ ДАЛІ  ·  +20 ФОТО / +10 ВІДЕО")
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


private fun openSearchResult(context: Context, rawUrl: String) {
    val uri = runCatching { Uri.parse(rawUrl.trim()) }.getOrNull()
    if (uri == null || (uri.scheme != "https" && uri.scheme != "http") || uri.host.isNullOrBlank()) {
        android.widget.Toast.makeText(context, "Посилання некоректне або не підтримується.", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (error: Exception) {
        android.widget.Toast.makeText(
            context,
            "Не вдалося відкрити посилання: ${error.message ?: error.javaClass.simpleName}",
            android.widget.Toast.LENGTH_LONG
        ).show()
    }
}

@Composable
private fun SearchResultTile(item: SearchResultItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val isPhoto = item.type == SearchResultType.PHOTO
    Card(
        modifier = modifier.padding(bottom = 8.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column {
            Box(
                modifier = Modifier.fillMaxWidth().aspectRatio(1.25f)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (isPhoto && !item.thumbnailUrl.isNullOrBlank()) {
                    coil.compose.SubcomposeAsyncImage(
                        model = item.thumbnailUrl,
                        contentDescription = item.title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        loading = {
                            Text("ЗАВАНТАЖЕННЯ", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 10.sp)
                        },
                        error = {
                            Text("МІНІАТЮРА НЕДОСТУПНА", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 10.sp)
                        }
                    )
                } else {
                    Text(
                        if (isPhoto) "ФОТО" else "▶ ВІДЕО",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)) {
                Text(item.title.ifBlank { if (isPhoto) "Зображення" else "Відео" },
                    color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(item.source, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                    fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("ВІДКРИТИ", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}

@Composable
private fun GallerySection(
    items: List<GalleryItem>, onImport: () -> Unit, onRemove: (String) -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("МОЇ МАТЕРІАЛИ", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = onImport, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                Text("ІМПОРТУВАТИ ФОТО/ВІДЕО")
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (items.isEmpty()) {
                Text("Галерея порожня. Імпортуйте фото або відео.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 13.sp)
            } else {
                Text("Елементів: ${items.size}", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                items.take(20).forEach { item ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.displayName, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${item.type} | ${item.sizeBytes / 1024} KB", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), fontSize = 10.sp)
                        }
                        Button(onClick = { onRemove(item.id) }, colors = ButtonDefaults.buttonColors(containerColor = StatusRed, contentColor = Color.White)) {
                            Text("✕", fontSize = 12.sp)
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
            Button(onClick = onRunDiagnostics, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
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
                Text("YuNet: ${if (a.yunetReady) "✅" else "❌"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("SFace: ${if (a.sfaceReady) "✅" else "❌"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("OpenCV: ${if (a.openCvAvailable) "✅" else "❌"}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("Проіндексовано фото: ${a.indexedPhotoCount}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("Проіндексовано облич: ${a.indexedFaceCount}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text("Пошукових джерел: ${a.searchSourceCount}", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                if (a.errors.isNotEmpty()) {
                    Text("Помилки:", color = StatusRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    a.errors.forEach { Text("  • $it", color = StatusRed, fontSize = 11.sp) }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onExport, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = device != null && app != null && !isExporting,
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
