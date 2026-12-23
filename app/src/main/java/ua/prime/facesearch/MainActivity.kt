package ua.prime.facesearch

import android.content.Intent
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PrimeBlack = Color(0xFF101010)
private val PrimePanel = Color(0xFF202020)
private val PrimeGold = Color(0xFFE9B949)
private val PrimeText = Color(0xFFF4F4F4)
private val PrimeMuted = Color(0xFFB7B7B7)

private data class SearchProvider(val name: String, val url: (String) -> String)

private val providers = listOf(
    SearchProvider("Google") { "https://www.google.com/search?q=" + Uri.encode(it) },
    SearchProvider("Bing") { "https://www.bing.com/search?q=" + Uri.encode(it) },
    SearchProvider("Yahoo") { "https://search.yahoo.com/search?p=" + Uri.encode(it) },
    SearchProvider("DuckDuckGo") { "https://duckduckgo.com/?q=" + Uri.encode(it) },
    SearchProvider("Brave Search") { "https://search.brave.com/search?q=" + Uri.encode(it) },
    SearchProvider("Yandex") { "https://yandex.com/search/?text=" + Uri.encode(it) },
    SearchProvider("Baidu") { "https://www.baidu.com/s?wd=" + Uri.encode(it) },
    SearchProvider("Mojeek") { "https://www.mojeek.com/search?q=" + Uri.encode(it) },
    SearchProvider("Qwant") { "https://www.qwant.com/?q=" + Uri.encode(it) },
    SearchProvider("Startpage") { "https://www.startpage.com/sp/search?query=" + Uri.encode(it) },
    SearchProvider("Ecosia") { "https://www.ecosia.org/search?q=" + Uri.encode(it) },
    SearchProvider("Swisscows") { "https://swisscows.com/en/web?query=" + Uri.encode(it) },
    SearchProvider("Yep") { "https://yep.com/web?q=" + Uri.encode(it) },
    SearchProvider("MetaGer") { "https://metager.org/meta/meta.ger3?eingabe=" + Uri.encode(it) }
)


/**
 * Decode user-selected images with a bounded in-memory size. Reading the
 * original full-resolution bitmap first can exhaust memory on modern phones.
 */
private fun decodeSelectedBitmap(context: android.content.Context, uri: Uri): android.graphics.Bitmap {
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = PrimeGold,
                background = PrimeBlack,
                surface = PrimePanel,
                onPrimary = PrimeBlack,
                onBackground = PrimeText,
                onSurface = PrimeText
            )) {
                PrimeFaceSearchScreen()
            }
        }
    }
}

@Composable
private fun PrimeFaceSearchScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pageMetadata by remember { mutableStateOf<PublicPageMetadata?>(null) }
    var findings by remember { mutableStateOf<List<SearchFinding>>(emptyList()) }
    var isInspectingUrl by remember { mutableStateOf(false) }
    var isDownloadingFaceModels by remember { mutableStateOf(false) }
    var isAnalyzingPhoto by remember { mutableStateOf(false) }
    var faceAnalysisSummary by remember { mutableStateOf<String?>(null) }
    var faceAnalysis by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var selectedFaceIndex by remember { mutableIntStateOf(0) }
    var enrollmentLabel by remember { mutableStateOf("") }
    var isSavingFace by remember { mutableStateOf(false) }
    var isSearchingLocal by remember { mutableStateOf(false) }
    var faceSearchHits by remember { mutableStateOf<List<Pair<String, Double>>>(emptyList()) }
    var showDeleteVaultDialog by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var sourceUrl by remember { mutableStateOf("") }
    var selectedPhoto by remember { mutableStateOf<Uri?>(null) }
    var selectedProvider by remember { mutableStateOf(providers.first()) }
    var status by remember { mutableStateOf("Готовий до пошуку") }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        selectedPhoto = uri
        faceAnalysisSummary = null
        faceAnalysis = null
        faceSearchHits = emptyList()
        status = if (uri != null) "Фото вибрано. Завантажте моделі YuNet + SFace, потім запустіть локальний аналіз."
                 else "Вибір фото скасовано"
    }

    Surface(modifier = Modifier.fillMaxSize(), color = PrimeBlack) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("PRIME", color = PrimeGold, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("FACE SEARCH", color = PrimeText, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
            Text("Центр роботи з відкритими джерелами та вашими локальними матеріалами", color = PrimeMuted, fontSize = 14.sp)

            Card(colors = CardDefaults.cardColors(containerColor = PrimePanel), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("ПОШУК У ВИБРАНОМУ ДЖЕРЕЛІ", color = PrimeGold, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text("Зараз запит відкривається в одному обраному пошуковику. Об’єднання результатів із різних сайтів ще розробляється.", color = PrimeMuted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Текстовий запит або ключові слова") },
                        singleLine = false,
                        minLines = 2
                    )
                    OutlinedTextField(
                        value = sourceUrl,
                        onValueChange = { sourceUrl = it; pageMetadata = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Посилання на публічну HTML-сторінку") },
                        singleLine = true
                    )
                    Button(
                        onClick = { photoPicker.launch("image/*") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimePanel, contentColor = PrimeGold)
                    ) {
                        Text(if (selectedPhoto == null) "ВИБРАТИ ФОТО З ГАЛЕРЕЇ" else "ЗМІНИТИ ВИБРАНЕ ФОТО")
                    }
                    selectedPhoto?.let { photoUri ->
                        AsyncImage(
                            model = photoUri,
                            contentDescription = "Попередній перегляд вибраного фото",
                            modifier = Modifier.fillMaxWidth().height(220.dp),
                            contentScale = ContentScale.Fit
                        )
                        Text(
                            "Фото вибрано: ${photoUri.lastPathSegment ?: "локальне зображення"}",
                            color = PrimeMuted,
                            fontSize = 12.sp
                        )
                    }
                    Button(
                        onClick = {
                            if (!isDownloadingFaceModels) {
                                isDownloadingFaceModels = true
                                status = "Завантажую YuNet і SFace (приблизно 10,9 МБ)…"
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { FaceModelManager.ensureModels(context) }
                                    }
                                    isDownloadingFaceModels = false
                                    result.onSuccess {
                                        status = "Моделі YuNet і SFace перевірено за SHA-256. Можна аналізувати вибране фото офлайн."
                                    }.onFailure { error ->
                                        status = error.message ?: "Не вдалося завантажити моделі."
                                    }
                                }
                            }
                        },
                        enabled = !isDownloadingFaceModels,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimePanel, contentColor = PrimeGold)
                    ) {
                        Text(if (isDownloadingFaceModels) "ЗАВАНТАЖЕННЯ МОДЕЛЕЙ…" else "ЗАВАНТАЖИТИ МОДЕЛІ YUNET + SFACE · 10,9 МБ")
                    }
                    Button(
                        onClick = {
                            val photoUri = selectedPhoto
                            if (photoUri == null) {
                                status = "Спочатку виберіть фото з галереї."
                            } else if (!isAnalyzingPhoto) {
                                isAnalyzingPhoto = true
                                faceAnalysisSummary = null
                                faceAnalysis = null
                                faceSearchHits = emptyList()
                                status = "Виконую локальний аналіз фото…"
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            check(FaceModelManager.status(context).ready) {
                                                "Спочатку завантажте моделі YuNet і SFace."
                                            }
                                            val bitmap = decodeSelectedBitmap(context, photoUri)
                                            try {
                                                LocalFaceAnalyzer.analyze(context, bitmap)
                                            } finally {
                                                bitmap.recycle()
                                            }
                                        }
                                    }
                                    isAnalyzingPhoto = false
                                    result.onSuccess { analysis ->
                                        faceAnalysis = analysis
                                        selectedFaceIndex = 0
                                        val count = analysis.faces.size
                                        faceAnalysisSummary = if (count == 0) {
                                            "Облич не знайдено. Спробуйте чіткіше фото з добре видимим обличчям."
                                        } else {
                                            "Знайдено облич: $count. Ознаки обчислено локально. Вони не зберігаються, доки ви окремо не підтвердите збереження."
                                        }
                                        status = "Локальний аналіз завершено."
                                    }.onFailure { error ->
                                        status = error.message ?: "Не вдалося проаналізувати фото."
                                    }
                                }
                            }
                        },
                        enabled = selectedPhoto != null && !isAnalyzingPhoto && !isDownloadingFaceModels,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimeGold, contentColor = PrimeBlack)
                    ) {
                        Text(if (isAnalyzingPhoto) "АНАЛІЗУЮ ФОТО…" else "АНАЛІЗУВАТИ ВИБРАНЕ ФОТО ЛОКАЛЬНО")
                    }
                    faceAnalysisSummary?.let { summary ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = PrimePanel),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(summary, modifier = Modifier.fillMaxWidth().padding(14.dp), color = PrimeText, fontSize = 13.sp)
                        }
                    }
                    Button(
                        onClick = { showDeleteVaultDialog = true },
                        enabled = !isSavingFace && !isSearchingLocal,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimePanel, contentColor = PrimeMuted)
                    ) {
                        Text("ВИДАЛИТИ ВСЮ МОЮ ЗАШИФРОВАНУ БАЗУ")
                    }
                    faceAnalysis?.takeIf { it.faces.isNotEmpty() }?.let { analysis ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = PrimePanel),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("ОБЕРІТЬ ОБЛИЧЧЯ ДЛЯ ДІЇ", color = PrimeGold, fontWeight = FontWeight.Bold)
                                analysis.faces.forEachIndexed { index, face ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        RadioButton(
                                            selected = selectedFaceIndex == index,
                                            onClick = { selectedFaceIndex = index }
                                        )
                                        Column {
                                            Text("Обличчя #${face.index}", color = PrimeText, fontWeight = FontWeight.SemiBold)
                                            Text("Оцінка детектора: ${(face.confidence * 100).toInt()}% · це не оцінка особи", color = PrimeMuted, fontSize = 11.sp)
                                        }
                                    }
                                }
                                OutlinedTextField(
                                    value = enrollmentLabel,
                                    onValueChange = { enrollmentLabel = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Ваша назва локального запису") },
                                    singleLine = true
                                )
                                Button(
                                    onClick = {
                                        val selected = analysis.faces.getOrNull(selectedFaceIndex)
                                        val label = enrollmentLabel.trim()
                                        if (selected == null || label.isBlank()) {
                                            status = "Оберіть обличчя та введіть назву запису."
                                        } else if (!isSavingFace) {
                                            isSavingFace = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        EncryptedFaceEmbeddingStore.enroll(
                                                            context,
                                                            label,
                                                            "Фото з галереї: ${selectedPhoto?.lastPathSegment ?: "локальне фото"}",
                                                            selected.embedding
                                                        )
                                                    }
                                                }
                                                isSavingFace = false
                                                result.onSuccess {
                                                    status = "Запис «$label» збережено в локальній базі AES-GCM."
                                                    faceAnalysisSummary = "Запис «$label» збережено зашифровано лише на цьому пристрої."
                                                    enrollmentLabel = ""
                                                }.onFailure { error ->
                                                    status = error.message ?: "Не вдалося зберегти локальний запис."
                                                }
                                            }
                                        }
                                    },
                                    enabled = !isSavingFace && !isAnalyzingPhoto && !isDownloadingFaceModels,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = PrimeGold, contentColor = PrimeBlack)
                                ) {
                                    Text(if (isSavingFace) "ЗБЕРІГАЮ ЗАШИФРОВАНО…" else "ЗБЕРЕГТИ ОБРАНЕ ОБЛИЧЧЯ ЗАШИФРОВАНО")
                                }
                                Button(
                                    onClick = {
                                        val selected = analysis.faces.getOrNull(selectedFaceIndex)
                                        if (selected == null || isSearchingLocal) {
                                            status = "Оберіть обличчя для локального пошуку."
                                        } else {
                                            isSearchingLocal = true
                                            faceSearchHits = emptyList()
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        EncryptedFaceEmbeddingStore.search(context, selected.embedding, 10)
                                                            .map { it.face.label to it.cosineSimilarity }
                                                    }
                                                }
                                                isSearchingLocal = false
                                                result.onSuccess { hits ->
                                                    faceSearchHits = hits
                                                    status = if (hits.isEmpty()) {
                                                        "У зашифрованій локальній базі ще немає записів."
                                                    } else {
                                                        "Локальне порівняння завершено. Перевірте результати вручну."
                                                    }
                                                }.onFailure { error ->
                                                    status = error.message ?: "Не вдалося виконати локальний пошук."
                                                }
                                            }
                                        }
                                    },
                                    enabled = !isSearchingLocal && !isSavingFace && !isAnalyzingPhoto,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = PrimePanel, contentColor = PrimeGold)
                                ) {
                                    Text(if (isSearchingLocal) "ПОРІВНЮЮ З ЛОКАЛЬНОЮ БАЗОЮ…" else "ЗНАЙТИ СХОЖІ У МОЇЙ ЗАШИФРОВАНІЙ БАЗІ")
                                }
                                if (faceSearchHits.isNotEmpty()) {
                                    Text("ТОП-10 ЛОКАЛЬНИХ РЕЗУЛЬТАТІВ", color = PrimeGold, fontWeight = FontWeight.Bold)
                                    faceSearchHits.forEachIndexed { index, hit ->
                                        Text("${index + 1}. ${hit.first} · cosine ${String.format(java.util.Locale.US, "%.3f", hit.second)}", color = PrimeText, fontSize = 12.sp)
                                    }
                                    Text("Показник cosine similarity — лише математична схожість векторів, не ймовірність і не підтвердження особи.", color = PrimeMuted, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                    Button(
                        onClick = {
                            val candidate = sourceUrl.trim()
                            if (candidate.isBlank()) {
                                status = "Вставте публічне посилання HTTP або HTTPS."
                            } else if (!isInspectingUrl) {
                                isInspectingUrl = true
                                pageMetadata = null
                                status = "Завантажую заголовок і метадані публічної сторінки…"
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { PublicPageInspector.inspect(candidate) }
                                    }
                                    isInspectingUrl = false
                                    result.onSuccess { metadata ->
                                        pageMetadata = metadata
                                        val finding = SearchFinding(
                                            title = metadata.title,
                                            sourceUrl = metadata.finalUrl,
                                            description = metadata.description
                                        )
                                        findings = (listOf(finding) + findings).distinctBy { it.sourceUrl }.take(100)
                                        status = "Сторінку проаналізовано. Додано до звіту."
                                    }.onFailure { error ->
                                        status = error.message ?: "Не вдалося перевірити посилання."
                                    }
                                }
                            }
                        },
                        enabled = !isInspectingUrl,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimePanel, contentColor = PrimeGold)
                    ) {
                        Text(if (isInspectingUrl) "АНАЛІЗУЮ СТОРІНКУ…" else "ОТРИМАТИ МЕТАДАНІ HTML-СТОРІНКИ")
                    }
                    pageMetadata?.let { metadata ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = PrimePanel),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("ЗНАЙДЕНІ МЕТАДАНІ", color = PrimeGold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text(metadata.title.ifBlank { "Без заголовка" }, color = PrimeText, fontWeight = FontWeight.SemiBold)
                                if (metadata.description.isNotBlank()) {
                                    Text(metadata.description, color = PrimeMuted, fontSize = 12.sp)
                                }
                                Text("Джерело: ${metadata.finalUrl}", color = PrimeMuted, fontSize = 11.sp)
                                if (metadata.canonicalUrl.isNotBlank() && metadata.canonicalUrl != metadata.finalUrl) {
                                    Text("Canonical: ${metadata.canonicalUrl}", color = PrimeMuted, fontSize = 11.sp)
                                }
                                Text("Тип: ${metadata.contentType}", color = PrimeMuted, fontSize = 10.sp)
                            }
                        }
                    }
                    if (findings.isNotEmpty()) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = PrimePanel),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("ЗВІТ ПОШУКУ · ${findings.size}", color = PrimeGold, fontWeight = FontWeight.Bold)
                                findings.take(5).forEachIndexed { index, finding ->
                                    Text("${index + 1}. ${finding.title.ifBlank { "Без заголовка" }}", color = PrimeText, fontWeight = FontWeight.SemiBold)
                                    Text(finding.sourceUrl, color = PrimeMuted, fontSize = 10.sp)
                                    if (index < findings.take(5).lastIndex) {
                                        Spacer(Modifier.height(2.dp))
                                    }
                                }
                                if (findings.size > 5) {
                                    Text("Усього записів: ${findings.size}. У звіт експортуються всі.", color = PrimeMuted, fontSize = 11.sp)
                                }
                                Button(
                                    onClick = {
                                        val report = findings.asReversed().joinToString("\n\n---\n\n") { it.toReportLine() }
                                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, "PRIME FACE SEARCH — звіт")
                                            putExtra(Intent.EXTRA_TEXT, "PRIME FACE SEARCH\nЗвіт зібраних публічних джерел\n\n$report")
                                        }
                                        runCatching {
                                            context.startActivity(Intent.createChooser(sendIntent, "Експортувати звіт"))
                                        }.onFailure {
                                            status = "Не вдалося відкрити експорт звіту."
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = PrimeGold, contentColor = PrimeBlack)
                                ) {
                                    Text("ЕКСПОРТУВАТИ ЗВІТ")
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            val text = query.trim()
                            if (text.isBlank()) {
                                status = "Введіть текстовий запит. Фото та URL поки відкриваються окремими діями."
                            } else {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(selectedProvider.url(text))))
                                }.onSuccess {
                                    status = "Запит відкрито через ${selectedProvider.name}"
                                }.onFailure {
                                    status = "Не вдалося відкрити ${selectedProvider.name}. Перевірте підключення та браузер."
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimeGold, contentColor = PrimeBlack)
                    ) {
                        Text("ВІДКРИТИ ПОШУК · ${selectedProvider.name.uppercase()}", fontWeight = FontWeight.Bold)
                    }
                    Text(status, color = PrimeMuted, fontSize = 12.sp)
                }
            }

            Text("ПОШУКОВІ СИСТЕМИ", color = PrimeGold, fontWeight = FontWeight.Bold)
            Text("Оберіть сервіс зі списку, потім натисніть головну кнопку. Кожен сервіс відкривається окремо; автоматичне збирання результатів ще не підключене.", color = PrimeMuted, fontSize = 12.sp)
            providers.forEach { provider ->
                val isSelected = selectedProvider == provider
                Card(
                    modifier = Modifier.fillMaxWidth().clickable {
                        selectedProvider = provider
                        status = "Обрано ${provider.name}. Натисніть «ВІДКРИТИ ПОШУК»."
                    },
                    colors = CardDefaults.cardColors(containerColor = if (isSelected) Color(0xFF3A301B) else PrimePanel),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(provider.name, color = if (isSelected) PrimeGold else PrimeText, fontWeight = FontWeight.SemiBold)
                        Text(if (isSelected) "ОБРАНО ✓" else "Обрати", color = PrimeGold, fontSize = 13.sp)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text("ASTRA AI", color = PrimeGold, fontWeight = FontWeight.Bold)
            Text(
                "Модуль-координатор для майбутнього об’єднання дозволених джерел, локального аналізу власних медіафайлів і формування звіту з посиланнями.",
                color = PrimeMuted,
                fontSize = 13.sp
            )
            Text(
                "Приватний режим: локальні файли аналізуються лише за вибором користувача. Додаток не відстежує незнайомих людей за обличчям і не визначає їхнє місцеперебування.",
                color = PrimeMuted,
                fontSize = 11.sp
            )
        }
    }
    if (showDeleteVaultDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteVaultDialog = false },
            title = { Text("Видалити локальну базу?") },
            text = { Text("Усі збережені назви та вектори облич буде видалено разом із ключем Android Keystore. Цю дію не можна скасувати.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteVaultDialog = false
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { EncryptedFaceEmbeddingStore.deleteAll(context) }
                            }
                            result.onSuccess {
                                faceSearchHits = emptyList()
                                status = "Зашифровану локальну базу та ключ видалено."
                            }.onFailure { error ->
                                status = error.message ?: "Не вдалося видалити локальну базу."
                            }
                        }
                    }
                ) { Text("Видалити") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteVaultDialog = false }) { Text("Скасувати") }
            }
        )
    }
}
