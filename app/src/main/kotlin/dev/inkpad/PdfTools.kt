package dev.inkpad

import android.content.Context
import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*

internal data class PdfHit(val sheetId: String, val rectangles: List<Box>)

internal fun findPdfText(ctx: Context, pages: List<Sheet>, query: String): List<PdfHit> {
    if (Build.VERSION.SDK_INT < 35 || query.isBlank()) return emptyList()
    val results = mutableListOf<PdfHit>()
    pages
        .filter { it.pdf.isNotBlank() }
        .groupBy { it.pdf }
        .forEach { (pdfId, sheets) ->
            ctx.withPdf(pdfId) { pdf ->
                for (p in sheets) {
                    pdf.openPage(p.index).use { page ->
                        val sx = p.w.toFloat() / page.width
                        val sy = p.h.toFloat() / page.height
                        page.searchText(query).forEach { match ->
                            results.add(
                                PdfHit(
                                    p.id,
                                    match.bounds.map {
                                        Box(
                                            it.left * sx,
                                            it.top * sy,
                                            it.right * sx,
                                            it.bottom * sy,
                                        )
                                    },
                                )
                            )
                        }
                    }
                }
            }
        }
    return results
}

internal fun pageRange(input: String, count: Int): List<Int> {
    val pages = linkedSetOf<Int>()
    for (part in
        input
            .trim()
            .replace(Regex("\\s*-\\s*"), "-")
            .split(Regex("[,;\\s]+"))
            .filter(String::isNotBlank)) {
        val limits = part.split('-')
        require(limits.size in 1..2)
        val from = requireNotNull(limits.first().toIntOrNull())
        val to = requireNotNull(limits.last().toIntOrNull())
        require(from in 1..count && to in from..count)
        for (i in from..to) pages.add(i - 1)
    }
    require(pages.isNotEmpty())
    return pages.toList()
}

@Composable
internal fun MainActivity.PdfSearchDialog(board: Board) {
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf<List<PdfHit>?>(null) }
    Modal(tr("Поиск по тексту PDF", "Find PDF text")) {
        if (Build.VERSION.SDK_INT < 35) {
            Text(tr("Требуется Android 15 или новее.", "Requires Android 15 or newer."))
        } else if (board.pages.none { it.pdf.isNotBlank() }) {
            Text(tr("Выберите тетрадь с PDF.", "Open a PDF notebook."))
        } else {
            Field(query, tr("Слово или фраза", "Word or phrase")) {
                query = it.take(200)
                matches = null
            }
            if (query.isNotBlank())
                Chip(tr("Найти", "Find"), true) {
                    val text = query.trim()
                    val pages = board.pages
                    work({ findPdfText(applicationContext, pages, text) }) {
                        if (query.trim() == text) matches = it
                    }
                }
            matches?.let { hits ->
                Text(tr("Найдено ", "Matches ") + hits.size)
                if (hits.isEmpty())
                    Text(
                        tr(
                            "Поиск работает по текстовому слою PDF. Скан без текста требует OCR.",
                            "Search uses the PDF text layer. Scans without it require OCR.",
                        )
                    )
                hits.take(100).forEach { hit ->
                    val index = board.pages.indexOfFirst { it.id == hit.sheetId }
                    if (index >= 0)
                        Strip {
                            Chip(tr("Страница ", "Page ") + (index + 1)) {
                                board.showPdfHit(hit)
                                dialog = ""
                            }
                            Chip(tr("Выделить маркером", "Highlight")) {
                                board.showPdfHit(hit)
                                board.highlightPdfHit(hit)
                                dialog = ""
                            }
                        }
                }
                if (hits.size > 100)
                    Text(tr("Показаны первые 100 совпадений.", "Showing the first 100 matches."))
            }
        }
    }
}
