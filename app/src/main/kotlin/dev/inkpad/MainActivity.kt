package dev.inkpad

import android.content.*
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlinx.coroutines.*

val colors
    get() =
        listOf(
                0xff1d3563,
                0xff2954d4,
                0xffd94a3d,
                0xff087664,
                0xff8960ca,
                0xffffbb34,
                0xffeeeeff,
                0xff101010,
            )
            .map { it.toInt() }
val tools =
    listOf(
        R.drawable.ic_pentool,
        R.drawable.ic_pencil,
        R.drawable.ic_highlighter,
        R.drawable.ic_eraser,
        R.drawable.ic_lasso,
        R.drawable.ic_minus,
        R.drawable.ic_arrowupright,
        R.drawable.ic_square,
        R.drawable.ic_circle,
        R.drawable.ic_type,
        R.drawable.ic_image,
        R.drawable.ic_hand,
        R.drawable.ic_dash,
        R.drawable.ic_laser,
        R.drawable.ic_movedown,
    )

class MainActivity : ComponentActivity() {
    val db by lazy { Store.get(this) }
    val prefs by lazy { getSharedPreferences("notes", 0) }
    var ru by mutableStateOf(true)
    var look by mutableIntStateOf(0)
    var dark by mutableStateOf(false)
    var clipboard by mutableStateOf<List<Mark>>(emptyList())
    var selectionRegionRect by mutableStateOf(false)
    var selectionFilter by mutableStateOf(MarkFilter.ALL)
    var board by mutableStateOf<Board?>(null)
    var other by mutableStateOf<Board?>(null)
    var pageDialogBoard: Board? = null
    var dialog by mutableStateOf("")
    var editBook by mutableStateOf<Book?>(null)
    var panel by mutableStateOf("")
    var focus by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var refresh by mutableIntStateOf(0)
    var location by mutableStateOf(listOf<String>())
    var action: ((Uri) -> Unit)? = null
    var textAt = Point(0f, 0f)
    var textInitial = ""
    var oldText: Mark? = null
    var font by mutableStateOf("")
    var status by mutableStateOf("")
    var pickedTape by mutableStateOf<Tape?>(null)
    var readDiagnostic by mutableStateOf(false)
    var navigation by mutableStateOf(Navigation())
    var snapShapes by mutableStateOf(false)
    var splitRatio by mutableFloatStateOf(.5f)

    fun changeNavigation(value: Navigation) {
        navigation = value
        board?.navigation = value
        other?.navigation = value
        prefs
            .edit()
            .putBoolean("stylusOnly", value.stylusOnly)
            .putBoolean("twoFingerPan", value.twoFingerPan)
            .putBoolean("protectPalm", value.protectPalm)
            .putBoolean("lockScale", value.lockScale)
            .putBoolean("lockPan", value.lockPan)
            .putBoolean("historyGestures", value.historyGestures)
            .putBoolean("leftHanded", value.leftHanded)
            .apply()
    }

    var extraTools by mutableStateOf(true)
    val accent
        get() =
            Color(
                when {
                    dark -> 0xff74e1c6
                    look == 1 -> 0xff166452
                    else -> 0xff415bde
                }
            )

    val base
        get() =
            Color(
                when {
                    dark -> 0xff1e252e
                    look == 1 -> 0xfffdfcf6
                    else -> 0xffffffff
                }
            )

    val desk
        get() =
            Color(
                when {
                    dark -> 0xff131a22
                    look == 1 -> 0xfff3f2e9
                    else -> 0xfff1f5fc
                }
            )

    val ink
        get() = if (dark) Color(0xffeff3ff) else Color(0xff1d2941)

    fun tr(r: String, e: String) = if (ru) r else e

    fun layoutName(l: Layout) =
        tr(
            listOf("Лента", "Листы", "Холст")[l.ordinal],
            listOf("Flow", "Pages", "Canvas")[l.ordinal],
        )

    fun toolName(t: Tool) =
        tr(
            listOf(
                "Перо",
                "Карандаш",
                "Маркер",
                "Ластик",
                "Лассо",
                "Линия",
                "Стрелка",
                "Прямоугольник",
                "Овал",
                "Текст",
                "Изображение",
                "Рука",
                "Пунктир",
                "Лазерная указка",
                "Вставить интервал",
            )[t.ordinal],
            listOf(
                "Pen",
                "Pencil",
                "Marker",
                "Eraser",
                "Lasso",
                "Line",
                "Arrow",
                "Rectangle",
                "Ellipse",
                "Text",
                "Image",
                "Pan",
                "Dashed line",
                "Laser pointer",
                "Insert space",
            )[t.ordinal],
        )

    fun message(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    }

    fun report(t: Throwable) {
        message(tr("Ошибка. ", "Error. ") + (t.message ?: t.javaClass.simpleName))
    }

    fun safe(fn: () -> Unit) {
        try {
            fn()
        } catch (e: Exception) {
            report(e)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun <T> work(fn: () -> T, done: (T) -> Unit = {}) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { fn() }
                done(result)
                refresh++
            } catch (e: Exception) {
                if (e !is CancellationException) report(e)
            } finally {
                busy = false
            }
        }
    }

    private val openFile =
        registerForActivityResult(OpenDocument()) { uri ->
            if (uri != null) safe { action?.invoke(uri) }
        }
    private val savePdf =
        registerForActivityResult(CreateDocument("application/pdf")) { uri ->
            if (uri != null) safe { action?.invoke(uri) }
        }
    private val savePng =
        registerForActivityResult(CreateDocument("image/png")) { uri ->
            uri?.let { safe { action?.invoke(it) } }
        }
    private val saveZip =
        registerForActivityResult(CreateDocument("application/zip")) { uri ->
            if (uri != null) safe { action?.invoke(uri) }
        }
    private val chooseDir =
        registerForActivityResult(OpenDocumentTree()) { uri ->
            if (uri != null)
                safe {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                    action?.invoke(uri)
                }
        }
    private val mic =
        registerForActivityResult(RequestPermission()) { ok ->
            if (ok)
                board?.let {
                    startForegroundService(
                        Intent(this, Recorder::class.java)
                            .putExtra("book", it.book.id)
                            .putExtra("ru", ru)
                    )
                }
            else message(tr("Нет доступа к микрофону", "Microphone permission denied"))
        }

    fun record() {
        if (Speech.recording) startService(Intent(this, Recorder::class.java).setAction("stop"))
        else mic.launch(android.Manifest.permission.RECORD_AUDIO)
    }

    fun pick(vararg types: String, fn: (Uri) -> Unit) {
        action = fn
        openFile.launch(arrayOf(*types))
    }

    fun copyFile(uri: Uri): String {
        val id = uid()
        requireNotNull(contentResolver.openInputStream(uri)).use { input ->
            assetFile(id).outputStream().use { input.copyTo(it) }
        }
        return id
    }

    fun importPdf(side: Boolean) {
        pick("application/pdf") { u ->
            work({
                val ps = Drawing(this).pdfPages(copyFile(u))
                require(ps.isNotEmpty())
                val name =
                    contentResolver.query(u, arrayOf("_display_name"), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                val b =
                    Book(
                        name?.substringBeforeLast('.') ?: "PDF",
                        location.getOrElse(0) { "" },
                        location.getOrElse(1) { "" },
                        location.drop(2).joinToString("/"),
                        "PDF",
                    )
                db.create(b, ps)
                b
            }) {
                if (side) {
                    other = makeBoard(it)
                    panel = "pdf"
                } else open(it)
            }
        }
    }

    fun exportPdf(b: Board, one: Boolean) = exportPdf(b, if (one) listOf(b.sheet) else b.pages)

    fun exportPdf(b: Board, ps: List<Sheet>) {
        dialog = ""
        val free = b.book.layout == Layout.FREE
        action = { u ->
            work({
                requireNotNull(contentResolver.openOutputStream(u)).use {
                    db.flush()
                    Drawing(this).export(db, ps, free, it)
                }
            }) {
                message(tr("PDF сохранён", "PDF saved"))
            }
        }
        savePdf.launch(b.book.name + ".pdf")
    }

    fun exportPng(b: Board) {
        val sheet = b.sheet
        val name = b.book.name + "-" + (b.page + 1) + ".png"
        dialog = ""
        action = { uri ->
            work({
                db.flush()
                requireNotNull(contentResolver.openOutputStream(uri)).use {
                    Drawing(this).exportPng(sheet, db.marks(sheet.id), it)
                }
            }) {
                message(tr("PNG сохранён", "PNG saved"))
            }
        }
        savePng.launch(name)
    }

    fun backup(b: Book) {
        if ((Speech.recording || Speech.processing) && Speech.active?.book == b.id) {
            message(
                tr(
                    "Дождитесь окончания записи и распознавания",
                    "Wait for audio and transcription to finish",
                )
            )
            return
        }
        dialog = ""
        action = { u ->
            work({
                requireNotNull(contentResolver.openOutputStream(u)).use {
                    Archives(this).export(b, it)
                }
            }) {
                message(tr("Копия сохранена", "Backup saved"))
            }
        }
        saveZip.launch(b.name + ".zip")
    }

    fun folder(sync: Boolean, choose: Boolean) {
        if (Speech.recording || Speech.processing) {
            message(
                tr(
                    "Дождитесь окончания записи и распознавания",
                    "Wait for audio and transcription to finish",
                )
            )
            return
        }
        val key = if (sync) "exchange" else "backup"
        action = { uri ->
            prefs.edit().putString(key, uri.toString()).apply()
            if (!sync) scheduleBackups()
            work({ Archives(this).exchange(uri, sync) }) {
                message(tr("Обработано файлов: ", "Files processed: ") + it)
            }
        }
        val saved = prefs.getString(key, null)
        if (choose || saved == null) chooseDir.launch(null) else action!!(Uri.parse(saved))
    }

    fun chooseLook(i: Int) {
        look = i
        dark = i == 2
        panel = listOf("", "pages", "audio")[i]
        prefs.edit().putInt("look", look).putBoolean("dark", dark).apply()
    }

    fun makeBoard(b: Book): Board {
        val view = Board(this, db, b, prefs.getInt(b.id, 0))
        view.navigation = navigation
        view.snapShapes = snapShapes
        view.rectangularLasso = selectionRegionRect
        view.markFilter = selectionFilter
        view.brush =
            Brush(
                color =
                    if (dark && view.sheet.pdf.isEmpty()) 0xff74e1c6.toInt()
                    else if (look == 1) 0xff087664.toInt() else colors[1]
            )
        view.onText = { p, m ->
            textAt = m?.pts?.first() ?: p
            oldText = m
            textInitial = m?.value.orEmpty()
            dialog = "text"
        }
        view.onImage = { p ->
            pick("image/*") { u ->
                work({
                    val id = copyFile(u)
                    val bmp = Drawing(this).image(id)
                    Mark(
                        Tool.IMAGE,
                        listOf(p, Point(p.x + 340, p.y + 340f * bmp.height / bmp.width)),
                        0,
                        1f,
                        id,
                    )
                }) {
                    view.insert(listOf(it))
                }
            }
        }
        prefs.getString("tool-ERASER", null)?.let { view.hardwareEraser = decode(it) }
        view.onSwitch = { toggleEraser(view) }
        view.onFailure = {
            if (status != it) {
                status = it
                message(it)
            }
        }
        return view
    }

    private fun toggleEraser(source: Board) {
        val view = board ?: source
        if (view.brush.tool != Tool.ERASER) select(view, Tool.ERASER) else view.restoreBrush()
        if (source !== view) source.brush = view.brush
        other?.brush = view.brush
    }

    fun select(view: Board, t: Tool) {
        if (t != Tool.ERASER && t != Tool.LASSO) view.clearSelection()
        val defaults =
            when (t) {
                Tool.ERASER -> 36f
                Tool.MARKER -> 26f
                Tool.PENCIL -> 2f
                Tool.LASER -> 5f
                Tool.TEXT -> 32f
                else -> 3f
            }
        val config = prefs.getString("tool-" + t, null)
        val defaultColor =
            if (t == Tool.LASER) 0xffff3d53.toInt()
            else if (t == Tool.MARKER) 0x62ffca30
            else if (view.brush.tool == Tool.MARKER) colors[1] else view.brush.color
        view.brush =
            config?.let { decode(it) } ?: Brush(tool = t, width = defaults, color = defaultColor)
        other?.brush = view.brush
    }

    fun back() {
        val b = board ?: return
        if (b.failed) {
            b.retry()
            return
        }
        db.flush()
        prefs.edit().putInt(b.book.id, b.page).apply()
        board = null
        other = null
        dialog = ""
        panel = ""
        refresh++
        focus = false
    }

    fun open(b: Book) {
        db.flush()
        board = makeBoard(b)
        if (prefs.contains("tool-PEN")) select(board!!, Tool.PEN)
        panel = listOf("", "pages", "audio")[look]
        dialog = ""
        pickedTape = null
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY && board != null) {
            if (event.repeatCount == 0) board?.onSwitch?.invoke()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {
        board?.let { prefs.edit().putInt(it.book.id, it.page).apply() }
        db.flush()
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ru = prefs.getBoolean("ru", true)
        snapShapes = prefs.getBoolean("snapShapes", false)
        look = prefs.getInt("look", 0)
        dark = prefs.getBoolean("dark", look == 2)
        font = prefs.getString("font", "").orEmpty()
        extraTools = prefs.getBoolean("extra", true)
        navigation =
            Navigation(
                prefs.getBoolean("stylusOnly", true),
                prefs.getBoolean("twoFingerPan", false),
                prefs.getBoolean("protectPalm", true),
                prefs.getBoolean("lockScale", false),
                prefs.getBoolean("lockPan", false),
                prefs.getBoolean("historyGestures", true),
                prefs.getBoolean("leftHanded", false),
            )
        splitRatio = prefs.getFloat("pdfSplit", .5f).coerceIn(.24f, .76f)
        setContent {
            val scheme =
                if (dark) darkColorScheme(primary = accent, surface = base, onSurface = ink)
                else lightColorScheme(primary = accent, surface = base, onSurface = ink)
            MaterialTheme(colorScheme = scheme) {
                Surface(color = desk, contentColor = ink, modifier = Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding().imePadding()) {
                        val b = board
                        if (b == null) Library() else Editor(b)
                        BackHandler(b != null) {
                            when {
                                focus -> focus = false
                                panel != "" -> panel = ""
                                else -> back()
                            }
                        }
                        Dialogs()
                        if (busy)
                            Box(
                                Modifier.fillMaxSize()
                                    .background(Color.Black.copy(alpha = .22f))
                                    .clickable {},
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                    }
                }
            }
        }
    }
}

@Composable
fun MainActivity.Btn(icon: Int, label: String, on: Boolean = false, click: () -> Unit) {
    IconButton(
        onClick = { safe(click) },
        modifier =
            Modifier.size(46.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (on) accent.copy(alpha = .15f) else Color.Transparent),
    ) {
        Icon(
            painterResource(icon),
            label,
            tint = if (on) accent else ink,
            modifier = Modifier.size(23.dp),
        )
    }
}

@Composable
fun MainActivity.Chip(name: String, chosen: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(15.dp))
            .background(if (chosen) accent.copy(alpha = .17f) else desk)
            .clickable { safe(onClick) }
            .padding(horizontal = 14.dp, vertical = 11.dp)
    ) {
        Text(
            name,
            color = if (chosen) accent else ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
fun MainActivity.Strip(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        content = content,
    )
}

@Composable
fun MainActivity.Modal(title: String, content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = { dialog = "" }) {
        Surface(shape = RoundedCornerShape(24.dp), color = base) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 21.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Btn(R.drawable.ic_x, tr("Закрыть", "Close")) { dialog = "" }
                }
                content()
            }
        }
    }
}

@Composable
fun MainActivity.Field(value: String, label: String, lines: Int = 1, update: (String) -> Unit) {
    OutlinedTextField(
        value,
        update,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        maxLines = lines,
        singleLine = lines == 1,
        shape = RoundedCornerShape(14.dp),
    )
}
