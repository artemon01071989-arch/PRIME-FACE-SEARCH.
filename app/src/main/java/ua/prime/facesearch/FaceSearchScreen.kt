package ua.prime.facesearch

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import java.net.HttpURLConnection
import java.net.URL

@Composable
fun FaceSearchScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember { PhotoLibrary() }

    var modelsReady by remember { mutableStateOf(FaceModelManager.status(context).ready) }
    var modelMessage by remember { mutableStateOf("Перевірка вбудованих моделей YuNet + SFace…") }
    var preparingModels by remember { mutableStateOf(true) }

    var queryUri by remember { mutableStateOf<Uri?>(null) }
    var queryPhotoFile by remember { mutableStateOf<File?>(null) }
    var imageUrl by remember { mutableStateOf("") }
    var queryBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var queryPreviewError by remember { mutableStateOf<String?>(null) }
    var queryAnalysis by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var comparisonUri by remember { mutableStateOf<Uri?>(null) }
    var comparisonPhotoFile by remember { mutableStateOf<File?>(null) }
    var comparisonBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var comparisonPreviewError by remember { mutableStateOf<String?>(null) }
    var comparisonAnalysis by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var comparisonReport by remember { mutableStateOf<FaceComparisonReport?>(null) }

    var indexedPhotos by remember { mutableStateOf<List<IndexedPhoto>>(emptyList()) }
    var hits by remember { mutableStateOf<List<IndexedFaceSearchHit>>(emptyList()) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Оберіть еталонне фото та додайте фотографії для локального пошуку.") }

    LaunchedEffect(Unit) {
        preparingModels = true
        try {
            val result = withContext(Dispatchers.IO) {
                FaceModelManager.installBundledModels(context.applicationContext)
            }
            modelsReady = result.ready
            modelMessage = if (result.ready) "YuNet і SFace готові до роботи. Моделі перевірені локально." else result.error ?: "Моделі не готові."
        } catch (e: Exception) {
            modelsReady = false
            modelMessage = e.message ?: "Не вдалося підготувати моделі."
        } finally {
            preparingModels = false
        }
    }

    LaunchedEffect(Unit) {
        try {
            val restored = withContext(Dispatchers.IO) {
                EncryptedFaceEmbeddingStore.loadPhotoIndex(context.applicationContext)
            }
            library.addAll(restored)
            indexedPhotos = library.photos
            if (restored.isNotEmpty()) {
                status = "Відновлено з зашифрованого сховища: ${restored.size} фото, ${restored.sumOf { it.faceCount }} облич."
            }
        } catch (e: Exception) {
            error = "Не вдалося відновити зашифрований індекс: ${e.message ?: "невідома помилка"}"
        }
    }

    val queryPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            queryPreviewError = null
            queryBitmap = null
            queryUri = null
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            scope.launch {
                try {
                    val loadedPhoto = withContext(Dispatchers.IO) {
                        loadSelectedPhotoIntoCache(context.applicationContext, uri, "reference")
                    }
                    queryPhotoFile?.delete()
                    queryPhotoFile = loadedPhoto.first
                    queryUri = uri
                    queryBitmap = loadedPhoto.second
                    queryAnalysis = null
                    hits = emptyList()
                    comparisonReport = null
                    error = null
                    status = "Еталонне фото завантажено. Натисніть «ЗНАЙТИ СХОЖІ ОБЛИЧЧЯ»."
                } catch (e: Exception) {
                    queryPreviewError = e.message ?: "Не вдалося відкрити еталонне фото."
                    error = queryPreviewError
                }
            }
        }
    }

    fun loadReferenceFromUrl() {
        val submittedUrl = imageUrl.trim()
        if (submittedUrl.isBlank()) {
            error = "Вставте пряме HTTPS-посилання на файл зображення."
            return
        }
        scope.launch {
            working = true
            error = null
            try {
                val bitmap = withContext(Dispatchers.IO) { downloadFaceBitmap(submittedUrl) }
                queryBitmap?.takeIf { it !== comparisonBitmap }?.recycle()
                queryBitmap = bitmap
                queryPreviewError = null
                queryUri = null
                queryAnalysis = null
                hits = emptyList()
                comparisonReport = null
                status = "Фото за посиланням завантажено. Натисніть «ЗНАЙТИ СХОЖІ ОБЛИЧЧЯ»."
            } catch (e: Exception) {
                queryPreviewError = e.message ?: "Не вдалося завантажити фото за посиланням."
                error = queryPreviewError
            } finally {
                working = false
            }
        }
    }

    val comparisonPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            comparisonPreviewError = null
            comparisonBitmap = null
            comparisonUri = null
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            scope.launch {
                try {
                    val loadedPhoto = withContext(Dispatchers.IO) {
                        loadSelectedPhotoIntoCache(context.applicationContext, uri, "comparison")
                    }
                    comparisonPhotoFile?.delete()
                    comparisonPhotoFile = loadedPhoto.first
                    comparisonBitmap = loadedPhoto.second
                    comparisonUri = uri
                    comparisonAnalysis = null
                    comparisonReport = null
                    error = null
                } catch (e: Exception) {
                    comparisonPreviewError = e.message ?: "Не вдалося відкрити друге фото."
                    error = comparisonPreviewError
                }
            }
        }
    }

    val libraryPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            }
            scope.launch {
                working = true
                error = null
                var added = 0
                var noFaces = 0
                val failures = mutableListOf<String>()
                try {
                    for (uri in uris) {
                        try {
                            val indexed = withContext(Dispatchers.IO) {
                                val bitmap = decodeFaceBitmap(context, uri)
                                try {
                                    val result = LocalFaceAnalyzer.analyze(context.applicationContext, bitmap)
                                    IndexedPhoto(
                                        id = uri.toString(),
                                        uri = uri.toString(),
                                        displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Фото",
                                        importedAtMillis = System.currentTimeMillis(),
                                        faces = result.faces.map { face ->
                                            IndexedFace(face.index, face.x, face.y, face.width, face.height, face.confidence, face.embedding)
                                        },
                                        indexed = result.faces.isNotEmpty()
                                    )
                                } finally {
                                    bitmap.recycle()
                                }
                            }
                            if (indexed.faces.isEmpty()) noFaces++ else if (library.add(indexed)) added++
                        } catch (e: Exception) {
                            failures += "${uri.lastPathSegment ?: "Фото"}: ${e.message ?: "помилка аналізу"}"
                        }
                    }
                    try {
                        withContext(Dispatchers.IO) {
                            EncryptedFaceEmbeddingStore.replacePhotoIndex(context.applicationContext, library.photos)
                        }
                    } catch (e: Exception) {
                        error = "Не вдалося зберегти зашифрований індекс: ${e.message ?: "невідома помилка"}"
                    }
                    indexedPhotos = library.photos
                    status = "Додано фото з обличчями: $added. Без виявлених облич: $noFaces. Усього в індексі: ${indexedPhotos.size}. Індекс збережено локально в зашифрованому вигляді."
                    if (failures.isNotEmpty()) error = failures.take(3).joinToString("\n")
                } finally {
                    working = false
                }
            }
        }
    }

    fun runFaceSearch() {
        val bitmap = queryBitmap
        if (bitmap == null) {
            error = "Спочатку виберіть еталонне фото."
            return
        }
        if (library.indexedPhotos().isEmpty()) {
            status = "Спочатку збережіть хоча б одне обличчя у локальній базі."
            error = status
            return
        }
        if (!modelsReady) {
            error = "Моделі YuNet / SFace ще не готові. Перевірте розділ «Моделі»."
            return
        }
        scope.launch {
            working = true
            error = null
            hits = emptyList()
            comparisonReport = null
            try {
                val analysis = withContext(Dispatchers.IO) {
                    LocalFaceAnalyzer.analyze(context.applicationContext, bitmap)
                }
                queryAnalysis = analysis
                if (analysis.faces.isEmpty()) {
                    status = "YuNet не виявив обличчя. Спробуйте краще освітлення, крупніше обличчя та фото без сильного профілю."
                } else if (library.indexedPhotos().isEmpty()) {
                    status = "Спочатку збережіть хоча б одне обличчя у локальній базі. Зараз у vault немає записів."
                } else {
                    val found = withContext(Dispatchers.Default) {
                        FaceSearchEngine.searchAll(
                            library,
                            analysis.faces.map { it.embedding },
                            threshold = 0.50,
                            topK = 100
                        )
                    }
                    hits = found
                    status = if (found.isEmpty()) "Облич на еталонному фото: ${analysis.faces.size}. Збігів із порогом 50% не знайдено."
                    else "Облич на еталонному фото: ${analysis.faces.size}. Унікальних збігів: ${found.size}. Показано за спаданням схожості."
                }
            } catch (e: Exception) {
                error = e.message ?: "Помилка аналізу або пошуку облич."
            } finally {
                working = false
            }
        }
    }

    fun runComparison() {
        val first = queryBitmap
        val second = comparisonBitmap
        if (first == null || second == null) {
            error = "Оберіть обидва фото для порівняння."
            return
        }
        if (!modelsReady) {
            error = "Моделі YuNet / SFace ще не готові."
            return
        }
        scope.launch {
            working = true
            error = null
            try {
                val pair = withContext(Dispatchers.IO) {
                    LocalFaceAnalyzer.analyze(context.applicationContext, first) to
                        LocalFaceAnalyzer.analyze(context.applicationContext, second)
                }
                queryAnalysis = pair.first
                comparisonAnalysis = pair.second
                comparisonReport = FaceComparisonReportBuilder.build(pair.first, pair.second)
                status = "Порівняння завершено. Це алгоритмічна оцінка схожості, а не підтвердження особи."
            } catch (e: Exception) {
                error = e.message ?: "Не вдалося порівняти фото."
            } finally {
                working = false
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("ЛОКАЛЬНИЙ ПОШУК ОБЛИЧ", color = MaterialTheme.colorScheme.primary, fontSize = 17.sp)
            Spacer(Modifier.height(6.dp))
            Text("Аналіз виконується на пристрої через OpenCV YuNet + SFace. Фото не надсилаються на сервер.", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Text(if (preparingModels) "Копіювання та перевірка моделей YuNet + SFace…" else modelMessage, color = if (modelsReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, fontSize = 12.sp)
            Text("Статус моделей: " + if (modelsReady) "готові, встановлені локально." else "вбудовані моделі потрібно скопіювати та перевірити (приблизно 10,9 МБ)." , color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f), fontSize = 11.sp)
            if (preparingModels) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text("Копіювання та перевірка SHA-256. Інтернет не потрібен.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 10.sp)
            }
            Text(status, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            if (!modelsReady && !preparingModels) {
                Button(onClick = {
                    scope.launch {
                        preparingModels = true
                        try {
                            val result = withContext(Dispatchers.IO) { FaceModelManager.installBundledModels(context.applicationContext) }
                            modelsReady = result.ready
                            modelMessage = result.error ?: "Моделі готові. Локальна перевірка успішна."
                        } catch (e: Exception) {
                            modelMessage = e.message ?: "Помилка встановлення моделей."
                        } finally { preparingModels = false }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("ПОВТОРИТИ ВСТАНОВЛЕННЯ МОДЕЛЕЙ") }
            }

            Spacer(Modifier.height(12.dp))
            Text("1. ЕТАЛОННЕ ФОТО", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            Button(onClick = { queryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !working, modifier = Modifier.fillMaxWidth()) { Text("ВИБРАТИ ФОТО ДЛЯ ПОШУКУ") }
            queryBitmap?.let { bitmap ->
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Еталонне фото для пошуку",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(160.dp).clip(RoundedCornerShape(8.dp))
                )
            }
            if (queryBitmap == null) {
                Text(
                    queryPreviewError ?: "Попередній перегляд з’явиться після успішного відкриття фото.",
                    color = if (queryPreviewError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                    fontSize = 11.sp
                )
            }
            OutlinedTextField(
                value = imageUrl,
                onValueChange = { imageUrl = it },
                label = { Text("HTTPS-посилання на фото") },
                placeholder = { Text("https://site.com/photo.jpg") },
                singleLine = true,
                enabled = !working,
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = { loadReferenceFromUrl() }, enabled = !working && imageUrl.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text("ЗАВАНТАЖИТИ ФОТО ЗА ПОСИЛАННЯМ")
            }
            Text("Потрібне пряме посилання на файл JPG, PNG або WebP. Посилання на сторінку сайту чи Google Photos не є прямим файлом.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 10.sp)

            Spacer(Modifier.height(12.dp))
            Text("2. ЛОКАЛЬНА БАЗА ФОТО", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            Button(onClick = { libraryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = modelsReady && !working, modifier = Modifier.fillMaxWidth()) {
                Text(if (working) "ОБРОБКА…" else "ДОДАТИ ФОТО ДЛЯ ПОШУКУ")
            }
            Text("Відкривається системний Photo Picker: локальні фото та доступні хмарні джерела, зокрема Google Photos, якщо вони підключені на пристрої.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 10.sp)
            Text("В індексі: ${indexedPhotos.size} фото · ${indexedPhotos.sumOf { it.faceCount }} облич. Вектори зберігаються локально в зашифрованій базі.", color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp)

            Spacer(Modifier.height(12.dp))
            Button(onClick = { runFaceSearch() }, enabled = queryBitmap != null && !working, modifier = Modifier.fillMaxWidth()) {
                Text(if (working) "АНАЛІЗУЮ…" else "ЗНАЙТИ СХОЖІ У МОЇЙ ЛОКАЛЬНІЙ БАЗІ")
            }

            Spacer(Modifier.height(12.dp))
            Text("3. ПОРІВНЯННЯ ДВОХ ФОТО", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            Button(onClick = { comparisonPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !working, modifier = Modifier.fillMaxWidth()) { Text("ВИБРАТИ ДРУГЕ ФОТО") }
            comparisonBitmap?.let { bitmap ->
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Друге фото для порівняння",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(160.dp).clip(RoundedCornerShape(8.dp))
                )
            }
            if (comparisonBitmap == null) {
                Text(
                    comparisonPreviewError ?: "Друге фото ще не вибрано.",
                    color = if (comparisonPreviewError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                    fontSize = 11.sp
                )
            }
            Button(onClick = { runComparison() }, enabled = queryBitmap != null && comparisonBitmap != null && !working, modifier = Modifier.fillMaxWidth()) {
                Text("ПОРІВНЯТИ СХОЖІСТЬ")
            }

            comparisonReport?.let { report ->
                Spacer(Modifier.height(8.dp))
                Text("СХОЖІСТЬ: ${report.similarityPercent}%", color = MaterialTheme.colorScheme.primary, fontSize = 20.sp)
                Text(report.reliability, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text(report.explanation, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp)
                report.warnings.forEach { Text("• $it", color = MaterialTheme.colorScheme.error, fontSize = 11.sp) }
            }

            Spacer(Modifier.height(10.dp))
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }

            if (hits.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text("РЕЗУЛЬТАТИ ЛОКАЛЬНОГО ПОШУКУ", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                hits.forEachIndexed { index, hit ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                runCatching {
                                    val photoUri = Uri.parse(hit.photo.uri)
                                    val openIntent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(photoUri, "image/*")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(openIntent, "Відкрити знайдене фото"))
                                }.onFailure { openError ->
                                    error = "Не вдалося відкрити фото «${hit.photo.displayName}»: ${openError.message ?: "немає сумісної програми"}"
                                }
                            }
                            .padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SubcomposeAsyncImage(
                            model = Uri.parse(hit.photo.uri),
                            contentDescription = hit.photo.displayName,
                            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(6.dp))
                        ) {
                            when (painter.state) {
                                is AsyncImagePainter.State.Loading -> Text("…", fontSize = 12.sp)
                                is AsyncImagePainter.State.Error -> Text("Фото недоступне", fontSize = 9.sp, color = MaterialTheme.colorScheme.error)
                                else -> SubcomposeAsyncImageContent()
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(hit.photo.displayName, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                            Text("Обличчя #${hit.face.faceIndex} · Схожість ${(hit.similarity * 100).roundToInt().coerceIn(0, 100)}%", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                            Text(hit.photo.uri, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 9.sp, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}

private fun downloadFaceBitmap(rawUrl: String): Bitmap {
    var currentUrl = URL(rawUrl)
    require(currentUrl.protocol.equals("https", ignoreCase = true)) {
        "Для безпечного завантаження дозволені лише HTTPS-посилання."
    }
    require(currentUrl.host.isNotBlank() && currentUrl.userInfo == null) { "Некоректне посилання." }

    var redirects = 0
    while (true) {
        val connection = (currentUrl.openConnection() as HttpURLConnection).apply {
            // Handle redirects ourselves so an HTTPS URL can never downgrade to HTTP.
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "PRIME-FACE-SEARCH/1.0")
            setRequestProperty("Accept", "image/jpeg,image/png,image/webp")
        }
        try {
            connection.connect()
            val responseCode = connection.responseCode
            if (responseCode in 300..399) {
                require(redirects < 5) { "Забагато перенаправлень під час завантаження фото." }
                val location = connection.getHeaderField("Location")
                    ?: throw IllegalStateException("Сервер повернув перенаправлення без адреси.")
                val redirectedUrl = URL(currentUrl, location)
                require(redirectedUrl.protocol.equals("https", ignoreCase = true)) {
                    "Сервер перенаправив на незахищене HTTP-посилання. Завантаження скасовано."
                }
                require(redirectedUrl.host.isNotBlank() && redirectedUrl.userInfo == null) {
                    "Сервер повернув некоректну адресу перенаправлення."
                }
                currentUrl = redirectedUrl
                redirects++
                continue
            }

            require(responseCode in 200..299) {
                "Сервер повернув HTTP $responseCode."
            }
            val contentType = connection.contentType?.substringBefore(';')?.trim()?.lowercase()
            require(contentType in setOf("image/jpeg", "image/png", "image/webp")) {
                "За посиланням не знайдено прямий файл JPG, PNG або WebP (отримано: ${contentType ?: "невідомий тип"})."
            }
            val declaredLength = connection.contentLengthLong
            require(declaredLength <= 15L * 1024 * 1024) {
                "Фото завелике. Максимальний розмір — 15 МБ."
            }
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 15 * 1024 * 1024) {
                        "Фото завелике. Максимальний розмір — 15 МБ."
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) {
                "Посилання не містить коректного зображення."
            }
            var sample = 1
            while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                ?: throw IllegalStateException("Не вдалося декодувати фото за посиланням.")
        } finally {
            connection.disconnect()
        }
    }
}

private fun decodeFaceBitmap(context: Context, uri: Uri): Bitmap {
    val resolver = context.contentResolver
    // ImageDecoder supports modern gallery formats (HEIC/HEIF, AVIF, WebP) on Android 9+.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val source = ImageDecoder.createSource(resolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val maxDimension = 2048
            val scale = minOf(1.0, maxDimension.toDouble() / maxOf(info.size.width, info.size.height))
            if (scale < 1.0) {
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1)
                )
            }
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        ?: throw IllegalStateException("Не вдалося відкрити фото.")
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Вибраний файл не є растровим зображенням." }
    var sample = 1
    while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IllegalStateException("Не вдалося декодувати фото.")
}

/**
 * Validate the picker URI immediately, copy it into app-private cache, and decode
 * from that stable local copy. Some cloud-backed Photo Picker URIs can become
 * temporarily unavailable after the picker activity returns.
 */
private fun loadSelectedPhotoIntoCache(context: Context, uri: Uri, prefix: String): Pair<File, Bitmap> {
    val cacheDirectory = File(context.cacheDir, "selected_photos")
    if (!cacheDirectory.exists() && !cacheDirectory.mkdirs()) {
        throw IllegalStateException("Не вдалося створити кеш для вибраного фото.")
    }

    val cachedFile = File.createTempFile("${prefix}_", ".img", cacheDirectory)
    try {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Системний Photo Picker не відкрив файл (порожній InputStream). Перевиберіть фото.")
        input.use { source ->
            cachedFile.outputStream().buffered().use { output ->
                val buffer = ByteArray(16 * 1024)
                var totalBytes = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    totalBytes += count
                    if (totalBytes > 20L * 1024 * 1024) {
                        throw IllegalStateException("Фото перевищує обмеження 20 МБ.")
                    }
                    output.write(buffer, 0, count)
                }
                if (totalBytes == 0L) {
                    throw IllegalStateException("Вибраний файл порожній.")
                }
            }
        }
        val bitmap = decodeFaceBitmapFile(cachedFile)
        return cachedFile to bitmap
    } catch (error: Exception) {
        cachedFile.delete()
        throw IllegalStateException(
            "Не вдалося відкрити або скопіювати вибране фото: ${error.message ?: error.javaClass.simpleName}",
            error
        )
    }
}

private fun decodeFaceBitmapFile(file: File): Bitmap {
    require(file.isFile && file.length() > 0L) { "Локальна копія фото відсутня або порожня." }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val source = ImageDecoder.createSource(file)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val maxDimension = 2048
            val scale = minOf(1.0, maxDimension.toDouble() / maxOf(info.size.width, info.size.height))
            if (scale < 1.0) {
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1)
                )
            }
        }
    }

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) {
        "Вибраний файл не є коректним растровим зображенням."
    }
    var sample = 1
    while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeFile(file.absolutePath, options)
        ?: throw IllegalStateException("Android не зміг декодувати локальну копію фото.")
}
