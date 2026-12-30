package ua.prime.facesearch

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PublicPhotoSearchSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<PublicPhotoSearchReport?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var faceChecks by remember { mutableStateOf<Map<String, PublicPhotoFaceCheck>>(emptyMap()) }
    var checkingUrls by remember { mutableStateOf<Set<String>>(emptySet()) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("ПУБЛІЧНІ ФОТОГРАФІЇ", color = MaterialTheme.colorScheme.primary,
            fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(
            "Пошук доступних результатів у підтримуваних індексах. Це не сканування всього Інтернету. " +
                "Наявність фото в пошуку не підтверджує дозвіл на його повторне використання.",
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f), fontSize = 12.sp
        )
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Що шукати на фотографіях") },
            singleLine = true
        )
        Button(
            onClick = {
                if (query.isNotBlank() && !loading) {
                    loading = true
                    error = null
                    report = null
                    scope.launch {
                        try {
                            report = withContext(Dispatchers.IO) { PublicPhotoSearch.search(query) }
                        } catch (e: Exception) {
                            error = e.message ?: "Не вдалося виконати пошук."
                        } finally {
                            loading = false
                        }
                    }
                }
            },
            enabled = query.isNotBlank() && !loading,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (loading) "ШУКАЮ…" else "ШУКАТИ ФОТО") }

        if (loading) CircularProgressIndicator()
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        report?.let { result ->
            Text("Знайдено кандидатів: ${result.candidates.size} · Відхилено небезпечних URL: ${result.rejectedUnsafeResults}",
                color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            Text("Права використання не підтверджені автоматично. Перевіряйте сторінку першоджерела.",
                color = MaterialTheme.colorScheme.tertiary, fontSize = 11.sp)
            result.candidates.forEach { candidate ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(modifier = Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AsyncImage(
                            model = candidate.imageUrl,
                            contentDescription = candidate.title,
                            modifier = Modifier.weight(0.9f).height(104.dp)
                        )
                        Column(modifier = Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(candidate.title, color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 3,
                                overflow = TextOverflow.Ellipsis)
                            Text(candidate.source, color = MaterialTheme.colorScheme.primary, fontSize = 10.sp)
                            Text("Ліцензія: не перевірена", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp)
                            val faceCheck = faceChecks[candidate.imageUrl]
                            Button(
                                onClick = {
                                    if (candidate.imageUrl !in checkingUrls) {
                                        checkingUrls = checkingUrls + candidate.imageUrl
                                        scope.launch {
                                            val checked = withContext(Dispatchers.IO) {
                                                PublicPhotoFaceChecker.check(context, candidate)
                                            }
                                            faceChecks = faceChecks + (candidate.imageUrl to checked)
                                            checkingUrls = checkingUrls - candidate.imageUrl
                                        }
                                    }
                                },
                                enabled = candidate.imageUrl !in checkingUrls
                            ) {
                                Text(if (candidate.imageUrl in checkingUrls) "ПЕРЕВІРКА…" else "ПЕРЕВІРИТИ ОБЛИЧЧЯ", fontSize = 9.sp)
                            }
                            faceCheck?.let { check ->
                                val label = when (check.status) {
                                    PublicPhotoFaceStatus.FACE_DETECTED -> "Виявлено облич: ${check.faceCount}"
                                    PublicPhotoFaceStatus.NO_FACE_DETECTED -> "Облич не виявлено"
                                    PublicPhotoFaceStatus.UNAVAILABLE -> "Перевірка недоступна: ${check.message ?: "помилка"}"
                                }
                                Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
                            }
                            candidate.sourcePageUrl?.let { page ->
                                Text("ВІДКРИТИ ДЖЕРЕЛО", color = MaterialTheme.colorScheme.primary,
                                    fontSize = 10.sp, modifier = Modifier.clickable {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)))
                                        }
                                    })
                            }
                        }
                    }
                }
            }
            if (result.candidates.isEmpty()) {
                Text("Публічних фото за цим запитом не отримано. Перевірте статуси джерел нижче.",
                    color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            }
            result.sourceStatuses.filter { it.status != SourceStatus.COMPLETED || it.resultCount == 0 }
                .take(8).forEach { status ->
                    Text("${status.sourceName}: ${status.errorMessage ?: status.status.name}",
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 10.sp)
                }
        }
    }
}
