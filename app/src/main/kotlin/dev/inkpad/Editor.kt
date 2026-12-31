package dev.inkpad

import android.content.*
import android.media.MediaPlayer
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale
import kotlin.math.*
import kotlinx.coroutines.*

fun encode(b: Brush) =
    listOf(
            "v3",
            b.tool.name,
            b.color,
            b.width,
            b.sensitivity,
            b.eraseMode.name,
            b.returnAfterErase,
            b.ink.nib.name,
            b.ink.minimum,
            b.ink.maximum,
            b.ink.midpoint,
            b.ink.smoothing,
            b.ink.stabilization,
        )
        .joinToString("|")

fun decode(s: String): Brush {
    val a = s.split('|')
    if (a.first() == "v2" || a.first() == "v3")
        return Brush(
            Tool.valueOf(a[1]),
            a[2].toInt(),
            a[3].toFloat(),
            a[4].toFloat(),
            EraseMode.valueOf(a[5]),
            a[6].toBoolean(),
            if (a.first() == "v3")
                InkProfile(
                    Nib.valueOf(a[7]),
                    a[8].toFloat(),
                    a[9].toFloat(),
                    a[10].toFloat(),
                    a[11].toFloat(),
                    a[12].toFloat(),
                )
            else InkProfile(),
        )
    val tool = Tool.valueOf(a[0])
    // Previous versions displayed and stored the eraser's radius as width.
    return Brush(
        tool,
        a[1].toInt(),
        a[2].toFloat() * if (tool == Tool.ERASER) 2f else 1f,
        a[3].toFloat(),
        if (a[4].toBoolean()) EraseMode.STROKE else EraseMode.PARTIAL,
    )
}

fun MainActivity.change(b: Board, brush: Brush) {
    b.brush = brush
    other?.brush = brush
    if (brush.tool == Tool.ERASER) {
        b.hardwareEraser = brush
        other?.hardwareEraser = brush
    }
    prefs.edit().putString("tool-" + brush.tool, encode(brush)).apply()
}

@Composable
fun MainActivity.Swatch(c: Int, selected: Boolean, fn: () -> Unit) {
    Box(
        Modifier.size(40.dp)
            .clip(CircleShape)
            .clickable { fn() }
            .padding(4.dp)
            .border(
                if (selected) 2.dp else 0.dp,
                if (selected) accent else Color.Transparent,
                CircleShape,
            )
            .padding(4.dp)
            .background(Color(c), CircleShape)
    )
}

@Composable
fun MainActivity.Editor(b: Board) {
    val brush = b.brush
    val favorites =
        remember(refresh) {
            prefs.getStringSet("fav", emptySet()).orEmpty().mapNotNull {
                runCatching { decode(it) }.getOrNull()
            }
        }
    fun toggle(name: String) {
        panel = if (panel == name) "" else name
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < 700.dp
        val boardWidth = with(LocalDensity.current) { maxWidth.toPx() }
        val rail = if (narrow) maxWidth * .7f else minOf(348.dp, maxWidth * .35f)
        Column {
            if (!focus) {
                Row(
                    Modifier.fillMaxWidth().background(base).padding(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Btn(R.drawable.ic_arrowleft, tr("Библиотека", "Library")) { back() }
                    if (!narrow) {
                        Text(
                            b.book.name,
                            Modifier.widthIn(max = 142.dp)
                                .clickable { dialog = "menu" }
                                .padding(6.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold,
                        )
                        Btn(R.drawable.ic_panelleft, tr("Страницы", "Pages"), panel == "pages") {
                            toggle("pages")
                        }
                    }
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Btn(R.drawable.ic_undo2, tr("Отмена", "Undo")) { b.history(false) }
                        Btn(R.drawable.ic_redo2, tr("Повтор", "Redo")) { b.history(true) }
                        val quick =
                            listOf(
                                Tool.PEN,
                                Tool.ERASER,
                                Tool.MARKER,
                                Tool.LASSO,
                                Tool.LINE,
                                Tool.TEXT,
                                Tool.IMAGE,
                            )
                        for (t in quick) {
                            if (!extraTools && t !in quick.take(4)) continue
                            Btn(tools[t.ordinal], toolName(t), brush.tool == t) {
                                if (t == brush.tool || t == Tool.LINE)
                                    dialog = if (t == Tool.LASSO) "lasso" else "brush"
                                select(b, t)
                            }
                        }
                        Btn(R.drawable.ic_shapes, tr("Кисти и фигуры", "Tools and shapes")) {
                            dialog = "brush"
                        }
                        colors.take(4).forEach { c ->
                            Swatch(c, brush.color == c) {
                                change(
                                    b,
                                    brush.copy(
                                        color = (c and 0xffffff) or (brush.color and -0x1000000)
                                    ),
                                )
                            }
                        }
                        Chip("%.1f".format(brush.width), true) { dialog = "brush" }
                        for (f in favorites) Swatch(f.color, f == brush) { change(b, f) }
                    }
                    Btn(
                        if (Speech.recording) R.drawable.ic_circlestop else R.drawable.ic_mic,
                        tr("Лекция", "Lecture"),
                        panel == "audio" || Speech.recording,
                    ) {
                        toggle("audio")
                    }
                    Btn(R.drawable.ic_maximize, tr("Фокус", "Focus")) { focus = true }
                    Btn(R.drawable.ic_ellipsis, tr("Меню", "Menu")) { dialog = "menu" }
                }
                HorizontalDivider()
                if (b.selected.isNotEmpty())
                    Strip {
                        Chip("− 10%") { b.transform(.9f) }
                        Chip("+ 10%") { b.transform(1.1f) }
                        Btn(R.drawable.ic_copy, tr("Дублировать", "Duplicate")) {
                            b.transform(dx = 25f, dy = 25f, copy = true)
                        }
                        Chip(tr("Копировать", "Copy")) { clipboard = b.selection() }
                        Chip(tr("Вырезать", "Cut")) {
                            clipboard = b.selection()
                            b.transform(delete = true)
                        }
                        Chip(tr("Цвет и толщина", "Color and width")) { dialog = "selectionStyle" }
                        Btn(R.drawable.ic_trash2, tr("Удалить", "Delete")) {
                            b.transform(delete = true)
                        }
                        Chip(tr("Образец буквы", "Train letter")) { dialog = "learn" }
                        Btn(R.drawable.ic_x, tr("Снять выделение", "Deselect")) {
                            b.clearSelection()
                        }
                    }
                if (readDiagnostic) Text(b.diagnosis, Modifier.padding(6.dp))
                if (b.failed)
                    Chip(tr("Сбой сохранения · повторить", "Save failed · retry"), true) {
                        b.retry()
                    }
            }
            Row(Modifier.weight(1f)) {
                if (!focus && panel == "pdf" && other != null) {
                    val ref = other!!
                    Column(Modifier.weight(splitRatio).background(base)) {
                        Strip {
                            Btn(R.drawable.ic_chevronleft, tr("Назад", "Previous")) {
                                ref.go(ref.page - 1)
                            }
                            Text(
                                "PDF · " + (ref.page + 1) + " / " + ref.pages.size,
                                Modifier.clickable {
                                    pageDialogBoard = ref
                                    dialog = "pageNumber"
                                },
                            )
                            Btn(R.drawable.ic_search, tr("Поиск по PDF", "Find in PDF")) {
                                pageDialogBoard = ref
                                dialog = "pdfSearch"
                            }
                            Btn(R.drawable.ic_chevronright, tr("Вперёд", "Next")) {
                                ref.go(ref.page + 1)
                            }
                            Btn(R.drawable.ic_undo2, tr("Отмена", "Undo")) { ref.history(false) }
                            Btn(R.drawable.ic_x, tr("Закрыть", "Close")) { panel = "" }
                        }
                        key(ref) {
                            AndroidView(
                                { ref },
                                Modifier.fillMaxSize(),
                                update = { it.theme(dark, look == 1) },
                            )
                        }
                    }
                    Box(
                        Modifier.width(16.dp).fillMaxHeight().background(base).pointerInput(
                            boardWidth
                        ) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    prefs.edit().putFloat("pdfSplit", splitRatio).apply()
                                }
                            ) { change, delta ->
                                change.consume()
                                splitRatio =
                                    (splitRatio + delta / boardWidth.coerceAtLeast(1f)).coerceIn(
                                        .24f,
                                        .76f,
                                    )
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.width(3.dp)
                                .height(40.dp)
                                .background(accent.copy(alpha = .55f), RoundedCornerShape(2.dp))
                        )
                    }
                }
                if (!focus && !navigation.leftHanded) EditorSidePanel(b, rail)
                Box(
                    Modifier.weight(
                            if (!focus && panel == "pdf" && other != null) 1f - splitRatio else 1f
                        )
                        .fillMaxHeight()
                ) {
                    key(b) {
                        AndroidView(
                            { b },
                            Modifier.fillMaxSize(),
                            update = {
                                it.theme(dark, look == 1)
                                it.diagnostics = readDiagnostic
                            },
                        )
                    }
                    Row(
                        Modifier.align(
                                if (navigation.leftHanded) Alignment.BottomEnd
                                else Alignment.BottomStart
                            )
                            .padding(10.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(base.copy(.96f)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (focus)
                            Btn(R.drawable.ic_minimize, tr("Вернуть панель", "Show toolbar")) {
                                focus = false
                            }
                        else {
                            Btn(R.drawable.ic_chevronleft, tr("Назад", "Previous")) {
                                b.go(b.page - 1)
                            }
                            Text(
                                "${b.page+1} / ${b.pages.size}",
                                Modifier.clickable { toggle("pages") }.padding(6.dp),
                                fontSize = 14.sp,
                            )
                            Btn(R.drawable.ic_chevronright, tr("Вперёд", "Next")) {
                                b.go(b.page + 1)
                            }
                            if (b.zoomWindow) {
                                Btn(R.drawable.ic_movedown, tr("Следующая строка", "Next line")) {
                                    b.nextWritingLine()
                                }
                                Btn(R.drawable.ic_settings, tr("Окно письма", "Zoom window")) {
                                    dialog = "zoomWindow"
                                }
                            } else Btn(R.drawable.ic_plus, tr("Новый лист", "Add page")) { b.add() }
                            if (b.pending > 0)
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        }
                    }
                    if (!focus && panel.isEmpty() && !b.zoomWindow) {
                        Row(
                            Modifier.align(
                                    if (navigation.leftHanded) Alignment.BottomStart
                                    else Alignment.BottomEnd
                                )
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (!narrow) Chip(layoutName(b.book.layout)) { b.fit() }
                            Chip("${b.zoomPercent}%") { b.zoomToActualSize() }
                        }
                    }
                }
                if (!focus && navigation.leftHanded) EditorSidePanel(b, rail)
            }
        }
    }
}

@Composable
private fun MainActivity.EditorSidePanel(b: Board, rail: Dp) {
    if (panel !in listOf("pages", "audio")) return
    Column(
        Modifier.width(if (panel == "pages") minOf(205.dp, rail) else rail)
            .fillMaxHeight()
            .background(base)
    ) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (panel == "pages") tr("Страницы", "Pages") else tr("Лекция", "Lecture"),
                Modifier.weight(1f),
                fontWeight = FontWeight.Bold,
            )
            Btn(R.drawable.ic_panelleft, tr("Закрыть", "Close")) { panel = "" }
        }
        if (panel == "pages") Pages(b) else AudioPanel(b)
    }
}

@Composable
fun MainActivity.Pages(b: Board) {
    val state = rememberLazyListState(b.page)
    LaunchedEffect(b.page) {
        if (state.layoutInfo.visibleItemsInfo.none { it.index == b.page })
            state.scrollToItem(b.page)
    }
    Strip {
        Btn(R.drawable.ic_copy, tr("Дубликат", "Duplicate")) { b.add(true) }
        Btn(R.drawable.ic_moveup, tr("Выше", "Up")) { b.reorder(-1) }
        Btn(R.drawable.ic_movedown, tr("Ниже", "Down")) { b.reorder(1) }
        Btn(R.drawable.ic_trash2, tr("Удалить", "Delete")) {
            if (b.pages.size > 1) dialog = "deletePage"
        }
    }
    LazyColumn(
        state = state,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(b.pages.size, key = { b.pages[it].id }) { i ->
            val p = b.pages[i]
            val rev = if (i == b.page) b.revision else 0
            val bm by
                produceState<android.graphics.Bitmap?>(null, p, rev, dark, look) {
                    if (rev > 0) delay(550)
                    value =
                        withContext(Dispatchers.IO) {
                            db.flush()
                            runCatching {
                                    Drawing(this@Pages)
                                        .thumbnail(p, db.marks(p.id), dark, look == 1)
                                }
                                .getOrNull()
                        }
                }
            Column(
                Modifier.padding(6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { b.go(i) }
                    .border(2.dp, if (b.page == i) accent else desk, RoundedCornerShape(10.dp))
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                bm?.let {
                    Image(it.asImageBitmap(), null, Modifier.width(128.dp).heightIn(max = 182.dp))
                } ?: Spacer(Modifier.size(118.dp))
                Text((i + 1).toString())
            }
        }
    }
}

@Composable
fun MainActivity.AudioPanel(b: Board) {
    val ctx = this
    val player = remember { MediaPlayer() }
    DisposableEffect(player) { onDispose { player.release() } }
    var playing by remember { mutableStateOf("") }
    val tapes = remember(refresh, Speech.changed) { db.tapes(b.book.id) }
    val t = tapes.firstOrNull { it.file == pickedTape?.file } ?: tapes.firstOrNull()
    val current = t?.file != null && t.file == Speech.active?.file
    val text = if (current && Speech.processing) Speech.live else t?.transcript.orEmpty()
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(t, Speech.changed) {
        if (t != null)
            do {
                seconds = ((assetFile(t.file).length() - 44).coerceAtLeast(0) / 32000).toInt()
                delay(1000)
            } while (Speech.recording && current)
    }
    fun play(ms: Int = 0) {
        if (t == null) return
        player.reset()
        player.setDataSource(assetFile(t.file).path)
        player.prepare()
        player.seekTo(ms)
        player.setOnCompletionListener { playing = "" }
        player.start()
        playing = t.file
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
        item {
            Strip {
                Chip(if (Speech.recording) tr("Стоп", "Stop") else tr("Запись", "Record"), true) {
                    pickedTape = null
                    record()
                }
                Chip(tr("Импорт", "Import")) {
                    pick("audio/*") { u ->
                        work({ importAudio(ctx, u, b.book.id) }) { pickedTape = it }
                    }
                }
            }
            if (!Speech.available(ctx))
                Chip(tr("Модель RU · импорт ZIP", "Import RU model ZIP")) {
                    pick("*/*") { u -> work({ Speech.install(ctx, u) }) }
                }
            if (Speech.error.isNotEmpty())
                Text(Speech.error, color = MaterialTheme.colorScheme.error)
            if (tapes.isEmpty())
                Text(
                    tr(
                        "Разрешите запись у лектора. Аудио хранится на планшете.",
                        "Ask the lecturer before recording. Audio is stored locally.",
                    ),
                    Modifier.padding(10.dp),
                    fontSize = 14.sp,
                )
            Strip {
                tapes.forEach { tape ->
                    Chip(
                        java.text
                            .SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
                            .format(java.util.Date(tape.created)),
                        tape == t,
                    ) {
                        pickedTape = tape
                    }
                }
            }
            if (t != null)
                Text(
                    "%02d:%02d".format(seconds / 60, seconds % 60),
                    Modifier.padding(8.dp),
                    fontSize = 24.sp,
                    color = accent,
                )
            if (t != null && !(current && Speech.recording)) {
                Strip {
                    Btn(
                        if (playing == t.file) R.drawable.ic_pause else R.drawable.ic_play,
                        tr("Слушать", "Listen"),
                    ) {
                        if (playing == t.file) {
                            player.pause()
                            playing = ""
                        } else play()
                    }
                    if (!Speech.processing && !Speech.recording && Speech.available(ctx))
                        Chip(tr("Распознать RU", "Transcribe RU")) {
                            Speech.start(applicationContext, t)
                        }
                }
            }
            if (current && Speech.processing)
                Text(tr("Обработано ", "Processed ") + Speech.progress + " s")
            if (text.isNotBlank())
                Chip(tr("Вставить в конспект", "Insert into notes"), true) {
                    textAt = b.center()
                    oldText = null
                    textInitial = text
                    dialog = "text"
                }
        }
        items(text.lines()) { line ->
            Text(
                line,
                Modifier.fillMaxWidth()
                    .clickable {
                        safe {
                            val stamp = line.substringBefore("  ").split(":")
                            if (stamp.size == 2 && !(current && Speech.recording))
                                play((stamp[0].toInt() * 60 + stamp[1].toInt()) * 1000)
                        }
                    }
                    .padding(10.dp),
                fontSize = 16.sp,
            )
        }
    }
}
