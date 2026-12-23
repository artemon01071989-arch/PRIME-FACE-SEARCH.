package ua.prime.facesearch

import java.text.DateFormat
import java.util.Date
import java.util.Locale

data class SearchFinding(
    val title: String,
    val sourceUrl: String,
    val description: String,
    val collectedAtMillis: Long = System.currentTimeMillis(),
    val sourceType: String = "Публічна вебсторінка"
) {
    fun toReportLine(): String = buildString {
        appendLine(title.ifBlank { "Без заголовка" })
        appendLine("Тип: $sourceType")
        appendLine("Джерело: $sourceUrl")
        if (description.isNotBlank()) appendLine("Опис: $description")
        append("Зібрано: ").append(DateFormat.getDateTimeInstance(
            DateFormat.MEDIUM, DateFormat.SHORT, Locale("uk", "UA")
        ).format(Date(collectedAtMillis)))
    }
}
