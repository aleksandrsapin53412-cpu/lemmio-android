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
                Chip(tr("Перо и жесты", "Pen and gestures")) { dialog = "gestures" }
                Chip(tr("Фигуры при удержании", "Hold to snap shapes"), snapShapes) {
                    snapShapes = !snapShapes
                    board?.snapShapes = snapShapes
                    other?.snapShapes = snapShapes
                    prefs.edit().putBoolean("snapShapes", snapShapes).apply()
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
                Text("0.1.1  ·  GPL-3.0-only", fontSize = 13.sp)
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
        "gestures" ->
            Modal(tr("Перо и жесты", "Pen and gestures")) {
                val n = navigation
                Chip(tr("Только стилус", "Stylus only"), n.stylusOnly) {
                    changeNavigation(n.copy(stylusOnly = !n.stylusOnly))
                }
                Chip(tr("Защита от ладони", "Palm protection"), n.protectPalm) {
                    changeNavigation(n.copy(protectPalm = !n.protectPalm))
                }
                Chip(tr("Перемещение двумя пальцами", "Two-finger pan"), n.twoFingerPan) {
                    changeNavigation(n.copy(twoFingerPan = !n.twoFingerPan))
                }
                Chip(tr("Блокировать масштаб", "Lock zoom"), n.lockScale) {
                    changeNavigation(n.copy(lockScale = !n.lockScale))
                }
                Chip(tr("Блокировать перемещение", "Lock pan"), n.lockPan) {
                    changeNavigation(n.copy(lockPan = !n.lockPan))
                }
                Chip(
                    tr("Двойное касание для истории", "Double tap for history"),
                    n.historyGestures,
                ) {
                    changeNavigation(n.copy(historyGestures = !n.historyGestures))
                }
                Text(
                    tr(
                        "Два пальца — отмена. Три пальца — повтор.",
                        "Two fingers undo. Three fingers redo.",
                    )
                )
                Chip(tr("Для левшей", "Left-handed"), n.leftHanded) {
                    changeNavigation(n.copy(leftHanded = !n.leftHanded))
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
                                if (b.zoomWindow) b.toggleZoomWindow()
                                b.book = b.book.copy(layout = l)
                                db.update(b.book)
                                b.fit()
                                dialog = ""
                            }
                        }
                    }
                    if (clipboard.isNotEmpty())
                        Chip(tr("Вставить объекты", "Paste objects")) {
                            b.paste(clipboard)
                            select(b, Tool.LASSO)
                            dialog = ""
                        }
                    Chip(tr("Вставить интервал", "Insert space")) {
                        select(b, Tool.SPACE)
                        dialog = ""
                    }
                    if (b.book.layout != Layout.FREE)
                        Chip(tr("Окно письма", "Zoom window"), b.zoomWindow) {
                            b.toggleZoomWindow()
                            dialog = ""
                        }
                    Chip(tr("Математика · графики", "Mathematics · plots")) { dialog = "math" }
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
                    if (b.pages.any { it.pdf.isNotBlank() })
                        Chip(tr("Поиск по PDF", "Find in PDF")) {
                            pageDialogBoard = b
                            dialog = "pdfSearch"
                        }
                    Chip(tr("Перейти к странице", "Go to page")) {
                        pageDialogBoard = b
                        dialog = "pageNumber"
                    }
                    Chip(tr("Выбрать страницы для PDF", "Export selected pages")) {
                        dialog = "pdfRange"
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
                    if (b.book.layout != Layout.FREE)
                        Chip(tr("Лист в PNG", "Page to PNG")) { exportPng(b) }
                    Chip(tr("Резервная копия", "Backup")) {
                        db.flush()
                        backup(db.books().first { it.id == b.book.id })
                    }
                    Chip(tr("Настройки", "Settings")) { dialog = "settings" }
                }
        "clearPage" ->
            if (b != null)
                Modal(tr("Очистить страницу?", "Clear page?")) {
                    Text(
                        tr(
                            "Рисунки, текст и изображения исчезнут с текущей страницы. Исходный PDF и фон сохранятся. Действие можно отменить.",
                            "Drawings, text and images will be cleared on this page. The original PDF and paper remain. You can undo this action.",
                        )
                    )
                    Chip(tr("Очистить", "Clear"), true) {
                        b.clearPage()
                        dialog = ""
                    }
                }
        "zoomWindow" ->
            if (b != null)
                Modal(tr("Окно письма", "Zoom window")) {
                    ProfileSlider(
                        tr("Увеличение", "Magnification"),
                        b.windowMagnification,
                        1.6f..6f,
                    ) {
                        b.resizeZoomWindow(magnification = it)
                    }
                    ProfileSlider(tr("Высота окна", "Window height"), b.windowHeight, .26f..0.55f) {
                        b.resizeZoomWindow(fraction = it)
                    }
                    Chip(tr("Автопереход", "Auto advance"), b.advanceWindow) {
                        b.advanceWindow = !b.advanceWindow
                    }
                    Text(
                        tr(
                            "Перемещайте рамку касанием на верхнем листе. Пишите в нижней части.",
                            "Move the rectangle by touching the upper page. Write in the lower pane.",
                        )
                    )
                }
        "pdfSearch" -> pageDialogBoard?.let { PdfSearchDialog(it) }
        "pageNumber" ->
            pageDialogBoard?.let { target ->
                var page by remember(target) { mutableStateOf((target.page + 1).toString()) }
                Modal(tr("Перейти к странице", "Go to page")) {
                    Field(page, tr("Номер страницы", "Page number")) { page = it }
                    val index = page.toIntOrNull()?.minus(1)
                    if (index != null && index in target.pages.indices)
                        Chip(tr("Перейти", "Go"), true) {
                            target.go(index)
                            dialog = ""
                        }
                }
            }
        "pdfRange" ->
            if (b != null)
                Modal(tr("Выбрать страницы", "Select pages")) {
                    var range by remember { mutableStateOf("") }
                    Field(range, tr("Например 1-3, 5", "For example 1-3, 5")) { range = it }
                    val indices =
                        remember(range, b.pages.size) {
                            runCatching { pageRange(range, b.pages.size) }.getOrNull()
                        }
                    if (indices != null)
                        Chip(tr("Экспортировать PDF", "Export PDF"), true) {
                            exportPdf(b, indices.map { b.pages[it] })
                        }
                }
        "math" -> if (b != null) MathDialog(b)
        "lasso" ->
            if (b != null)
                Modal(tr("Выделение", "Selection")) {
                    Strip {
                        Chip(tr("Свободное", "Freeform"), !selectionRegionRect) {
                            selectionRegionRect = false
                            b.rectangularLasso = false
                            other?.rectangularLasso = false
                        }
                        Chip(tr("Прямоугольник", "Rectangle"), selectionRegionRect) {
                            selectionRegionRect = true
                            b.rectangularLasso = true
                            other?.rectangularLasso = true
                        }
                    }
                    val names =
                        listOf(
                            tr("Всё", "All"),
                            tr("Рукопись", "Ink"),
                            tr("Изображения", "Images"),
                            tr("Геометрия", "Shapes"),
                            tr("Печатный текст", "Text"),
                            tr("Маркер", "Highlighter"),
                        )
                    MarkFilter.entries.chunked(2).forEach { filters ->
                        Strip {
                            filters.forEach { filter ->
                                Chip(names[filter.ordinal], selectionFilter == filter) {
                                    selectionFilter = filter
                                    b.markFilter = filter
                                    other?.markFilter = filter
                                    b.clearSelection()
                                }
                            }
                        }
                    }
                }
        "selectionStyle" ->
            if (b != null)
                Modal(tr("Оформление выделения", "Selection style")) {
                    Strip {
                        colors.forEach { c ->
                            Swatch(c, false) {
                                b.restyle(color = c)
                                dialog = ""
                            }
                        }
                    }
                    Strip {
                        listOf(2f, 4f, 8f, 16f).forEach { width ->
                            Chip(width.toInt().toString()) {
                                b.restyle(width = width)
                                dialog = ""
                            }
                        }
                    }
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
        if (q.tool == Tool.ERASER) {
            Text(tr("Диаметр ", "Diameter ") + "%.1f".format(q.width))
            Slider(
                q.width.coerceIn(1f, 128f),
                { change(b, q.copy(width = it)) },
                valueRange = 1f..128f,
            )
            Strip {
                listOf(8f, 18f, 36f, 64f).forEach { diameter ->
                    Chip(diameter.toInt().toString(), q.width == diameter) {
                        change(b, q.copy(width = diameter))
                    }
                }
            }
            val labels =
                listOf(
                    tr("Фрагмент", "Partial"),
                    tr("Штрих целиком", "Whole stroke"),
                    tr("Только фигуры", "Shapes only"),
                    tr("Только маркер", "Highlighter only"),
                )
            EraseMode.entries.chunked(2).forEach { modes ->
                Strip {
                    modes.forEach { mode ->
                        Chip(labels[mode.ordinal], q.eraseMode == mode) {
                            change(b, q.copy(eraseMode = mode))
                        }
                    }
                }
            }
            if (q.eraseMode == EraseMode.MARKER)
                Text(
                    tr(
                        "Если есть выделение лассо, ластик действует только на выделенные штрихи маркера.",
                        "With a lasso selection, only selected highlighter strokes are erased.",
                    )
                )
            Chip(tr("Возвращаться к кисти", "Return to previous brush"), q.returnAfterErase) {
                change(b, q.copy(returnAfterErase = !q.returnAfterErase))
            }
            Chip(tr("Очистить страницу…", "Clear page…")) { dialog = "clearPage" }
        } else {
            Text(tr("Толщина ", "Width ") + "%.1f".format(q.width))
            Slider(q.width, { change(b, q.copy(width = it)) }, valueRange = .5f..64f)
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
            if (q.tool in Tool.PEN..Tool.PENCIL) {
                if (q.tool == Tool.PEN) {
                    val names =
                        listOf(
                            tr("Шариковая", "Ballpoint"),
                            tr("Перьевая", "Fountain"),
                            tr("Гелевая", "Gel"),
                            tr("Кисть", "Brush"),
                        )
                    Strip {
                        Nib.entries.forEach { nib ->
                            Chip(names[nib.ordinal], q.ink.nib == nib) {
                                change(b, q.copy(ink = InkProfile(nib)))
                            }
                        }
                    }
                }
                Text(tr("Чувствительность к нажатию", "Pressure sensitivity"))
                Slider(q.sensitivity, { change(b, q.copy(sensitivity = it)) }, valueRange = .2f..3f)
                ProfileSlider(tr("Мин. толщина", "Min width"), q.ink.minimum, .05f..1f) {
                    change(b, q.copy(ink = q.ink.copy(minimum = it.coerceAtMost(q.ink.maximum))))
                }
                ProfileSlider(tr("Макс. толщина", "Max width"), q.ink.maximum, .5f..2.5f) {
                    change(b, q.copy(ink = q.ink.copy(maximum = it.coerceAtLeast(q.ink.minimum))))
                }
                ProfileSlider(
                    tr("Кривая · середина", "Pressure curve midpoint"),
                    q.ink.midpoint,
                    .05f..0.95f,
                ) {
                    change(b, q.copy(ink = q.ink.copy(midpoint = it)))
                }
                ProfileSlider(tr("Сглаживание", "Smoothing"), q.ink.smoothing, 0f..1f) {
                    change(b, q.copy(ink = q.ink.copy(smoothing = it)))
                }
                ProfileSlider(tr("Стабилизация", "Stabilization"), q.ink.stabilization, 0f..1f) {
                    change(b, q.copy(ink = q.ink.copy(stabilization = it)))
                }
            }
        }
        val key = encode(q)
        val existing = fav.filter { runCatching { decode(it) == q }.getOrDefault(false) }.toSet()
        Chip(
            if (existing.isNotEmpty()) tr("Убрать из избранного", "Remove favorite")
            else tr("В избранное", "Save favorite"),
            existing.isNotEmpty(),
        ) {
            prefs
                .edit()
                .putStringSet("fav", if (existing.isNotEmpty()) fav - existing else fav + key)
                .apply()
            refresh++
        }
        Chip(tr("Готово", "Done"), true) { dialog = "" }
    }
}

@Composable
private fun ProfileSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    update: (Float) -> Unit,
) {
    Text(label + " · " + "%.2f".format(value))
    Slider(value, update, valueRange = range)
}

@Composable
fun MainActivity.PaperDialog(b: Board) {
    var p by remember { mutableStateOf(b.sheet) }
    var w by remember { mutableStateOf(p.w.toString()) }
    var h by remember { mutableStateOf(p.h.toString()) }
    Modal(tr("Лист", "Paper")) {
        val choices =
            listOf(
                Triple(Paper.GRID, 32, tr("Клетка", "Grid")),
                Triple(Paper.GRID, 24, tr("Клетка 5 мм", "5 mm grid")),
                Triple(Paper.GRID, 12, tr("Клетка 2,5 мм", "2.5 mm grid")),
                Triple(Paper.RULED, 32, tr("Линейка", "Ruled")),
                Triple(Paper.DOT, 24, tr("Точки", "Dots")),
                Triple(Paper.BLANK, 32, tr("Чистый лист", "Blank")),
                Triple(Paper.AXES, 32, tr("Координаты", "Axes")),
                Triple(Paper.MILLIMETER, 24, tr("Миллиметровка", "Millimeter grid")),
                Triple(Paper.CORNELL, 32, "Cornell"),
                Triple(Paper.ISOMETRIC, 28, tr("Изометрия", "Isometric")),
                Triple(Paper.MATH, 24, tr("Вычисления", "Calculations")),
            )
        choices.chunked(3).forEach { row ->
            Strip {
                row.forEach { (paper, gap, label) ->
                    Chip(label, p.paper == paper && p.gap == gap) {
                        p = p.copy(paper = paper, gap = gap)
                    }
                }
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
            Strip {
                val sizes =
                    listOf(
                        Triple("A3", 1414, 2000),
                        Triple("A4", 1000, 1414),
                        Triple("A5", 705, 1000),
                    )
                for ((label, width, height) in sizes) Chip(label) {
                    val landscape = (w.toIntOrNull() ?: 0) > (h.toIntOrNull() ?: 0)
                    w = (if (landscape) height else width).toString()
                    h = (if (landscape) width else height).toString()
                }
                Chip(tr("Повернуть лист", "Swap orientation")) {
                    val previous = w
                    w = h
                    h = previous
                }
            }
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
