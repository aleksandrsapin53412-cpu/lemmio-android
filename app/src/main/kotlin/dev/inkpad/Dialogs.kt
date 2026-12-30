package dev.inkpad

import android.content.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlinx.coroutines.*

@Composable
fun MainActivity.Dialogs() {
    val b = board
    when (dialog) {
        "book" -> BookDialog()
        "settings" ->
            Modal(tr("Настройки", "Settings")) {
                Text(tr("Интерфейс", "Interface"))
                Strip {
                    listOf(tr("Фокус", "Focus"), tr("Тетрадь", "Paper"), tr("Лекция", "Lecture"))
                        .forEachIndexed { i, name -> Chip(name, i == look) { chooseLook(i) } }
                }
                Strip {
                    Chip(tr("Тёмная", "Dark"), dark) {
                        dark = !dark
                        prefs.edit().putBoolean("dark", dark).apply()
                    }
                    Chip(if (ru) "English" else "Русский") {
                        ru = !ru
                        prefs.edit().putBoolean("ru", ru).apply()
                    }
                }
                Chip(tr("Расширенная панель", "Expanded toolbar"), extraTools) {
                    extraTools = !extraTools
                    prefs.edit().putBoolean("extra", extraTools).apply()
                }
                Chip(tr("Диагностика пера", "Stylus diagnostics"), readDiagnostic) {
                    readDiagnostic = !readDiagnostic
                }
                Chip(tr("Загрузить свой TTF", "Import custom TTF"), font.isNotEmpty()) {
                    pickFont()
                }
                if (font.isNotEmpty())
                    Chip(tr("Системный шрифт", "System font")) {
                        font = ""
                        prefs.edit().remove("font").apply()
                    }
                Chip(
                    tr("Установить модель RU из ZIP", "Install RU model ZIP"),
                    Speech.available(this@Dialogs),
                ) {
                    pick("*/*") { uri -> work({ Speech.install(this@Dialogs, uri) }) }
                }
                Text("0.1.0  ·  GPL-3.0-only", fontSize = 13.sp)
                Strip {
                    listOf("GPL", "Lucide", "Apache", "NOTICE").forEach { name ->
                        Chip(name) { dialog = name }
                    }
                }
            }
        "GPL",
        "Lucide",
        "Apache",
        "NOTICE" ->
            Modal(dialog) {
                Text(
                    remember(dialog) {
                        assets.open(dialog + ".txt").bufferedReader().use { it.readText() }
                    },
                    fontSize = 12.sp,
                )
            }
        "sync" ->
            Modal(tr("Копии и обмен", "Backup and sync")) {
                Text(
                    tr(
                        "Копии содержат вложения, аудио и используемые шрифты. Архивы без шифрования. Выберите доверенную папку.",
                        "Copies include attachments, audio and used fonts. Choose a trusted folder. Archives are unencrypted.",
                    )
                )
                Chip(tr("Выбрать папку · ежедневно", "Choose daily backup directory")) {
                    folder(false, true)
                }
                if (prefs.contains("backup")) {
                    Chip(tr("Создать копии сейчас", "Back up now")) { folder(false, false) }
                    Chip(tr("Отключить по расписанию", "Stop daily backups")) {
                        getSystemService(android.app.job.JobScheduler::class.java).cancel(44)
                        prefs.edit().remove("backup").apply()
                        dialog = ""
                    }
                }
                Chip(tr("Восстановить как копию", "Restore as a copy")) {
                    pick("*/*") { u ->
                        work({
                            requireNotNull(contentResolver.openInputStream(u)).use {
                                Archives(this@Dialogs).restore(it)
                            }
                        }) {
                            dialog = ""
                            location = emptyList()
                        }
                    }
                }
                HorizontalDivider()
                Text(
                    tr(
                        "Выберите отдельную папку, настроенную в программе синхронизации. Запускайте обмен на обоих устройствах.",
                        "Select a separate directory shared by your sync client. Run exchange on both devices.",
                    )
                )
                Chip(tr("Папка обмена", "Sync directory")) { folder(true, true) }
                if (prefs.contains("exchange"))
                    Chip(tr("Обменяться правками", "Exchange revisions"), true) {
                        folder(true, false)
                    }
            }
        "deleteBook",
        "deletePage" ->
            Modal(tr("Подтвердите удаление", "Confirm deletion")) {
                Text(
                    if (dialog == "deleteBook") editBook!!.name
                    else tr("Лист ", "Page ") + (b!!.page + 1)
                )
                Chip(tr("Удалить без отмены", "Delete permanently")) {
                    if (dialog == "deleteBook") {
                        require(
                            editBook!!.id != Speech.active?.book ||
                                !(Speech.recording || Speech.processing)
                        )
                        db.remove(editBook!!.id)
                        refresh++
                    } else if (b != null)
                        b.pagesChanged(b.pages.toMutableList().apply { removeAt(b.page) }, b.page)
                    dialog = ""
                }
            }
        "menu" ->
            if (b != null)
                Modal(b.book.name) {
                    Strip {
                        Layout.entries.forEach { l ->
                            Chip(layoutName(l), l == b.book.layout) {
                                b.book = b.book.copy(layout = l)
                                db.update(b.book)
                                b.fit()
                                dialog = ""
                            }
                        }
                    }
                    Chip(tr("Страницы", "Pages")) {
                        panel = "pages"
                        dialog = ""
                    }
                    Chip(tr("Бумага и размер", "Paper and size")) { dialog = "paper" }
                    Chip(tr("Перо и инструменты", "Brushes and tools")) { dialog = "brush" }
                    Chip(tr("Открыть PDF рядом", "Import PDF alongside")) {
                        dialog = ""
                        importPdf(true)
                    }
                    if (other != null)
                        Chip(tr("Показать второй документ", "Show second document")) {
                            panel = "pdf"
                            dialog = ""
                        }
                    if (b.book.layout == Layout.FREE)
                        Text(
                            tr(
                                "Экспорт разбивает холст на листы по размеру бумаги.",
                                "Export tiles the canvas by paper size.",
                            )
                        )
                    Strip {
                        Chip(tr("Лист в PDF", "Page to PDF")) { exportPdf(b, true) }
                        Chip(tr("Всё в PDF", "All to PDF")) { exportPdf(b, false) }
                    }
                    Chip(tr("Резервная копия", "Backup")) {
                        db.flush()
                        backup(db.books().first { it.id == b.book.id })
                    }
                    Chip(tr("Настройки", "Settings")) { dialog = "settings" }
                }
        "brush" -> if (b != null) BrushDialog(b)
        "paper" -> if (b != null) PaperDialog(b)
        "text" -> if (b != null) TextDialog(b)
        "learn" ->
            if (b != null)
                Modal(tr("Сохранить образец", "Save sample")) {
                    var name by remember { mutableStateOf("") }
                    Text(
                        tr(
                            "Обведите лассо рукописную букву. Новый образец заменит старый. В режиме образцов отсутствующие буквы рисуются контурами.",
                            "Select a handwritten letter with the lasso. Saving replaces its previous sample. Untrained letters use font outlines.",
                        )
                    )
                    Field(name, tr("Буква", "Character")) { name = it }
                    Chip(tr("Запомнить", "Save")) {
                        Handwriting(b).learn(name)
                        dialog = ""
                    }
                }
    }
}

fun MainActivity.pickFont() {
    pick("*/*") { uri ->
        work({
            val id = copyFile(uri)
            android.graphics.Typeface.createFromFile(assetFile(id))
            id
        }) {
            font = it
            prefs.edit().putString("font", it).apply()
        }
    }
}

@Composable
fun MainActivity.TextDialog(b: Board) {
    var text by remember { mutableStateOf(textInitial) }
    var size by remember { mutableFloatStateOf(oldText?.width ?: 28f) }
    var mode by remember { mutableIntStateOf(0) }
    Modal(tr("Вставить текст", "Insert text")) {
        Field(text, tr("Текст", "Text"), 6) { text = it }
        Chip(tr("Загрузить TTF", "Load TTF"), font.isNotEmpty()) { pickFont() }
        Text(tr("Размер ", "Size ") + size.toInt())
        Slider(size, { size = it }, valueRange = 12f..84f)
        listOf(
                tr("Редактируемый текст", "Editable text"),
                tr("Контуры букв", "Glyph outlines"),
                tr("Образцы + контуры", "Samples + outlines"),
            )
            .forEachIndexed { i, s -> Chip(s, i == mode) { mode = i } }
        if (mode != 0)
            Text(
                tr(
                    "Векторизация длинных текстов расходует много памяти. Вставляйте фрагменты до 1500 знаков.",
                    "Vectorization uses memory. Insert sections of up to 1500 characters.",
                )
            )
        Chip(tr("Вставить", "Insert"), true) {
            require(mode == 0 || text.length <= 1500)
            Handwriting(b).insert(text, textAt, size, font, mode, oldText)
            dialog = ""
        }
    }
}

@Composable
fun MainActivity.BrushDialog(b: Board) {
    val q = b.brush
    val fav = remember(refresh) { prefs.getStringSet("fav", emptySet()).orEmpty() }
    Modal(toolName(q.tool)) {
        Tool.entries.chunked(4).forEach { ts ->
            Strip {
                ts.forEach { t -> Btn(tools[t.ordinal], toolName(t), q.tool == t) { select(b, t) } }
            }
        }
        Text(tr("Толщина ", "Width ") + ("%.1f".format(q.width)))
        Slider(q.width, { change(b, q.copy(width = it)) }, valueRange = .5f..64f)
        if (q.tool == Tool.ERASER)
            Strip {
                Chip(tr("Штрих", "Stroke"), q.whole) { change(b, q.copy(whole = true)) }
                Chip(tr("Фрагмент", "Partial"), !q.whole) { change(b, q.copy(whole = false)) }
            }
        else {
            Strip {
                colors.forEach { c ->
                    Swatch(c, q.color == c) {
                        change(b, q.copy(color = (q.color and -0x1000000) or (c and 0xffffff)))
                    }
                }
            }
            var hex by
                remember(q.color and 0xffffff) {
                    mutableStateOf("%06X".format(q.color and 0xffffff))
                }
            Field(hex, "RGB · #") { s ->
                hex = s.take(6)
                if (hex.length == 6)
                    hex.toIntOrNull(16)?.let {
                        change(b, q.copy(color = (q.color and -0x1000000) or it))
                    }
            }
            Text(tr("Непрозрачность", "Opacity"))
            Slider(
                (q.color ushr 24) / 255f,
                {
                    change(b, q.copy(color = (q.color and 0xffffff) or ((it * 255).toInt() shl 24)))
                },
                valueRange = .04f..1f,
            )
            Text(tr("Чувствительность", "Pressure sensitivity"))
            Slider(q.sensitivity, { change(b, q.copy(sensitivity = it)) }, valueRange = .2f..3f)
        }
        val key = encode(q)
        Chip(
            if (key in fav) tr("Убрать из избранного", "Remove favorite")
            else tr("В избранное", "Save favorite"),
            key in fav,
        ) {
            prefs.edit().putStringSet("fav", if (key in fav) fav - key else fav + key).apply()
            refresh++
        }
        Chip(tr("Готово", "Done"), true) { dialog = "" }
    }
}

@Composable
fun MainActivity.PaperDialog(b: Board) {
    var p by remember { mutableStateOf(b.sheet) }
    var w by remember { mutableStateOf(p.w.toString()) }
    var h by remember { mutableStateOf(p.h.toString()) }
    Modal(tr("Лист", "Paper")) {
        Paper.entries.forEach { type ->
            Chip(
                if (ru)
                    listOf("Клетка", "Линейка", "Точки", "Чистый лист", "Координаты")[type.ordinal]
                else type.name,
                p.paper == type,
            ) {
                p = p.copy(paper = type)
            }
        }
        Text(tr("Шаг ", "Spacing ") + p.gap)
        Slider(p.gap.toFloat(), { p = p.copy(gap = it.toInt()) }, valueRange = 10f..96f)
        Strip {
            Chip(tr("Авто", "Auto"), p.background == 0) { p = p.copy(background = 0) }
            listOf(0xffffffff, 0xfffff7df, 0xffedf8f1, 0xff151c25, 0xffe7efff).forEach { v ->
                Swatch(v.toInt(), v.toInt() == p.background) { p = p.copy(background = v.toInt()) }
            }
        }
        if (p.pdf.isBlank()) {
            Field(w, tr("Ширина", "Width")) { w = it }
            Field(h, tr("Высота", "Height")) { h = it }
        }
        Chip(tr("Применить", "Apply"), true) {
            require(w.toInt() in 100..12000 && h.toInt() in 100..12000)
            b.pagesChanged(
                b.pages.toMutableList().apply { set(b.page, p.copy(w = w.toInt(), h = h.toInt())) },
                b.page,
            )
            dialog = ""
        }
    }
}
