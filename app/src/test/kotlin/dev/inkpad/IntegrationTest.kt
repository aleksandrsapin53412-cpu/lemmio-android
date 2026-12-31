package dev.inkpad

import android.graphics.*
import android.os.Looper
import android.view.*
import java.io.*
import java.time.Duration
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-rRU-w1280dp-h854dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IntegrationTest {
    private val ctx
        get() = RuntimeEnvironment.getApplication()

    private val store
        get() = Store.get(ctx)

    private val pen = Mark(Tool.PEN, listOf(Point(12f, 18f), Point(90f, 120f)), Color.BLUE, 3f)

    private fun book(): Book {
        val b = Book("Матанализ", "Анализ", "Семестр 3", "Лекции", "экзамен")
        store.create(b, listOf(Sheet()))
        return b
    }

    @Test
    fun writeReadDuplicate() {
        val b = book()
        val view = Board(ctx, store, b, 0)
        view.insert(listOf(pen))
        store.flush()
        assertEquals(pen, store.marks(view.sheet.id).single().copy(layer = 0))
        view.add(true)
        assertEquals(2, store.pages(b.id).size)
        assertEquals(pen, store.marks(view.sheet.id).single().copy(layer = 0))
        view.applyEdit(Edit(listOf(pen), emptyList()))
        store.flush()
        assertEquals(1, store.marks(view.pages[0].id).size)
        assertTrue(store.marks(view.pages[1].id).isEmpty())
        view.history(false)
        store.flush()
        assertEquals(pen, store.marks(view.sheet.id).single().copy(layer = 0))
    }

    @Test
    fun backupAndRollback() {
        val b = book()
        val view = Board(ctx, store, b, 0)
        view.insert(listOf(pen))
        store.flush()
        val archive = Archives(ctx)
        val out = ByteArrayOutputStream()
        archive.export(store.books().first { it.id == b.id }, out)
        val copy = archive.restore(out.toByteArray().inputStream())!!
        assertNotEquals(b.id, copy)
        assertEquals(pen.pts, store.marks(store.pages(copy).first().id).single().pts)
        val n = store.books().size
        assertTrue(
            runCatching { archive.restore(out.toByteArray().copyOf(90).inputStream()) }.isFailure
        )
        assertEquals(n, store.books().size)
        assertNull(archive.restore(out.toByteArray().inputStream(), true))
    }

    @Test
    fun conflictKeepsBoth() {
        val b = book()
        val separate = b.copy(version = uid(), parents = "", name = "Удалённая правка")
        val db = store
        db.transaction {
            execSQL(
                "UPDATE books SET version=?,name=? WHERE id=?",
                arrayOf(separate.version, separate.name, b.id),
            )
        }
        val arc = Archives(ctx)
        val out = ByteArrayOutputStream()
        arc.export(separate, out)
        db.transaction {
            execSQL(
                "UPDATE books SET version=?,name=? WHERE id=?",
                arrayOf(b.version, b.name, b.id),
            )
        }
        val id = arc.restore(out.toByteArray().inputStream(), true)
        assertNotNull(id)
        assertNotEquals(b.id, id)
        assertEquals(b.name, db.books().first { it.id == b.id }.name)
    }

    @Test
    fun textAndSearch() {
        val b = book()
        val board = Board(ctx, store, b, 0)
        Handwriting(board).insert("Теорема о пределе", Point(20f, 40f), 28f, "", 0)
        store.flush()
        assertTrue(b.id in store.search("ТЕОРЕМА"))
        assertEquals("Теорема о пределе", store.marks(board.sheet.id).single().value)
        assertFalse(b.id in store.search("Другая тема"))
    }

    @Test
    fun penCancelAndFinger() {
        val view = Board(ctx, store, book(), 0)
        view.layout(0, 0, 1200, 800)
        fun send(type: Int, action: Int, x: Float) {
            val prop =
                MotionEvent.PointerProperties().apply {
                    toolType = type
                    id = 1
                }
            val coords =
                MotionEvent.PointerCoords().apply {
                    this.x = x
                    y = 110f
                    pressure = .7f
                }
            val event =
                MotionEvent.obtain(
                    0,
                    20,
                    action,
                    1,
                    arrayOf(prop),
                    arrayOf(coords),
                    0,
                    0,
                    1f,
                    1f,
                    0,
                    0,
                    InputDevice.SOURCE_STYLUS,
                    0,
                )
            view.onTouchEvent(event)
            event.recycle()
        }
        for (type in listOf(1, 2, 2)) {
            send(type, 0, 320f)
            send(type, 2, 420f)
            send(
                type,
                if (type == 2 && view.revision == 0 && !cancelled) {
                    cancelled = true
                    3
                } else 1,
                440f,
            )
        }
        store.flush()
        assertEquals(1, store.marks(view.sheet.id).size)
    }

    private var cancelled = false

    @Before
    fun clearTestDatabase() {
        store.flush()
        store.transaction {
            delete("books", null, null)
            delete("seen", null, null)
        }
    }

    @Test
    fun activityRenders() {
        listOf("Алгебра", "Геометрия", "Теория чисел").forEachIndexed { i, n ->
            store.create(
                Book(n, n, "Семестр 3", "Лекции", id = "00000000-0000-0000-0000-00000000000" + i),
                listOf(Sheet()),
            )
        }
        val b = book()
        val control = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = control.get()
        fun capture(name: String) {
            val view = a.window.decorView
            repeat(4) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(854, View.MeasureSpec.EXACTLY),
                )
                view.layout(0, 0, 1280, 854)
            }
            val bmp = Bitmap.createBitmap(1280, 854, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            val folder = File("build/screens").apply { mkdirs() }
            folder.resolve(name + ".png").outputStream().use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            assertTrue(
                (0..1200 step 32)
                    .flatMap { x -> (0..800 step 24).map { y -> bmp.getPixel(x, y) } }
                    .distinct()
                    .size > 4
            )
        }
        capture("library")
        a.open(b)
        val board = a.board!!
        val hw = Handwriting(board)
        hw.insert("Лекция 08    ·    Экстремумы функции", Point(54f, 56f), 32f, "", 0)
        board.brush = Brush(color = Color.rgb(35, 52, 83))
        hw.insert(
            "f(x) = x³ − 3x\nf′(x) = 3x² − 3\nf′(x) = 0  ⇒  x = ±1",
            Point(65f, 165f),
            26f,
            "",
            0,
        )
        val graph =
            (-220..220).map {
                val x = it / 100f
                Point(700 + x * 90, 283 - (x * x * x - 3 * x) * 42)
            }
        board.insert(
            listOf(
                Mark(Tool.LINE, listOf(Point(470f, 283f), Point(945f, 283f)), Color.GRAY, 1.5f),
                Mark(Tool.LINE, listOf(Point(700f, 80f), Point(700f, 460f)), Color.GRAY, 1.5f),
                Mark(Tool.PEN, graph, Color.rgb(41, 84, 212), 3f),
            )
        )
        capture("editor")
        a.chooseLook(1)
        capture("paper")
        a.chooseLook(2)
        capture("lecture")
        control.pause().stop().destroy()
    }
}
