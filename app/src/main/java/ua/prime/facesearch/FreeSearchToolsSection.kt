package ua.prime.facesearch

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class ExternalSearchTool(
    val name: String,
    val description: String,
    val url: String
)

/**
 * Free-to-open external search destinations.
 * These are user-controlled website handoffs, not API integrations or automated biometric searches.
 */
@Composable
fun FreeSearchToolsSection(
    hasReference: Boolean,
    onShareReference: () -> Unit,
    onOpenService: (String) -> Unit
) {
    val services = listOf(
        ExternalSearchTool(
            "PimEyes",
            "Зовнішній пошук облич; умови та результати визначає сервіс.",
            "https://pimeyes.com/"
        ),
        ExternalSearchTool(
            "Search4Faces",
            "Зовнішній пошук у доступних сервісу індексах.",
            "https://search4faces.com/"
        ),
        ExternalSearchTool(
            "FaceCheck.ID",
            "Зовнішній пошук облич; можливі обмеження безкоштовного доступу.",
            "https://facecheck.id/"
        ),
        ExternalSearchTool(
            "Bing Images",
            "Звичайний пошук зображень і візуальний пошук, якщо доступний.",
            "https://www.bing.com/images/"
        ),
        ExternalSearchTool(
            "Yandex Images",
            "Зворотний пошук схожих зображень.",
            "https://yandex.com/images/"
        ),
        ExternalSearchTool(
            "TinEye",
            "Пошук копій і змінених версій зображення.",
            "https://tineye.com/"
        ),
        ExternalSearchTool(
            "Baidu Images",
            "Зовнішній пошук зображень.",
            "https://image.baidu.com/"
        ),
        ExternalSearchTool(
            "UserSearch",
            "Зовнішній пошук за доступними інструментами сайту.",
            "https://usersearch.com/"
        )
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                "ЗОВНІШНІ ПОШУКОВИКИ",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 14.sp
            )
            Text(
                "Без вбудованих платних API та API-ключів. Виберіть сервіс, відкрийте його сайт і, якщо підтримується, завантажте фото вручну. Доступність безкоштовних функцій визначає сам сервіс.",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                fontSize = 10.sp,
                modifier = Modifier.padding(top = 5.dp, bottom = 8.dp)
            )
            Button(
                onClick = onShareReference,
                enabled = hasReference,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("ПЕРЕДАТИ ФОТО В ЗАСТОСУНКИ ДЛЯ ВІЗУАЛЬНОГО ПОШУКУ")
            }
            services.forEach { service ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenService(service.url) }
                        .padding(vertical = 7.dp)
                ) {
                    Text(
                        service.name,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp
                    )
                    Text(
                        service.description,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                        fontSize = 10.sp
                    )
                }
            }
        }
    }
}
