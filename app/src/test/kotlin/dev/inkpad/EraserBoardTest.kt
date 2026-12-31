package dev.inkpad

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.InputDevice
import android.view.MotionEvent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EraserBoardTest {
    private val ctx
        get() = RuntimeEnvironment.getApplication()

    private val db
        get() = Store.get(ctx)

    @Test
    fun historicalSamplesChangePixelsBeforeUpAndCommitOneUndo() {
        val book = Book("Eraser replay", layout = Layout.PAGE)
        db.create(book, listOf(Sheet(paper = Paper.BLANK)))
        val pen = Mark(Tool.PEN, listOf(Point(55f, 230f), Point(820f, 230f)), Color.BLACK, 5f)
        val crosses = Mark(Tool.PEN, listOf(Point(500f, 180f), Point(500f, 320f)), Color.BLUE, 3f)
        val decimal = Mark(Tool.PEN, listOf(Point(500f, 270f)), Color.BLACK, 3f)
        val board = Board(ctx, db, book, 0)
        board.layout(0, 1024, 1024, 1724)
        board.insert(listOf(pen, crosses, decimal))
        db.flush()
        val page = board.sheet.id
        val original = db.marks(page)
        val previous = Brush(tool = Tool.PENCIL, width = 7f, color = Color.RED)
        board.brush = previous
        board.brush = Brush(tool = Tool.ERASER, width = 24f, returnAfterErase = true)
        val bitmap = Bitmap.createBitmap(1024, 700, Bitmap.Config.ARGB_8888)
        fun isErased() =
            Canvas(bitmap).let {
                board.draw(it)
                bitmap.getPixel(512, 242) == Color.WHITE
            }
        assertFalse(isErased())
        send(board, MotionEvent.ACTION_DOWN, 400f to 90f)
        // The direct chord stays above the line. The historical point bends into the ink.
        send(board, MotionEvent.ACTION_MOVE, 512f to 244f, 710f to 90f)
        assertTrue(isErased())
        assertEquals(original, db.marks(page))
        send(board, MotionEvent.ACTION_UP, 710f to 90f)
        db.flush()
        val erased = db.marks(page)
        assertTrue(erased.size > original.size)
        assertEquals(original.last(), erased.last())
        assertEquals(previous, board.brush)
        board.history(false)
        db.flush()
        assertEquals(original, db.marks(page))
        board.history(true)
        db.flush()
        assertEquals(erased, db.marks(page))
        db.close()
        val reopened = Board(ctx, db, book, 0)
        reopened.layout(0, 0, 1024, 700)
        reopened.draw(Canvas(bitmap))
        assertEquals(Color.WHITE, bitmap.getPixel(512, 242))
        assertEquals(erased, db.marks(page))
        db.remove(book.id)
    }

    @Test
    fun pageCoordinatesAndDiameterAgreeAcrossScales() {
        val book = Book("Scale", layout = Layout.PAGE)
        db.create(book, listOf(Sheet(paper = Paper.BLANK)))
        val line = Mark(Tool.PEN, listOf(Point(5f, 180f), Point(120f, 180f)), Color.BLACK, 2f)
        val ends =
            listOf(424, 1024, 1624).map { width ->
                val board = Board(ctx, db, book, 0)
                board.layout(0, 0, width, 700)
                board.clearPage()
                board.insert(listOf(line))
                board.brush = Brush(tool = Tool.ERASER, width = 16f)
                val s = (width - 24) / 1000f
                send(board, MotionEvent.ACTION_DOWN, 12f + 60 * s to 12f + 60 * s)
                send(board, MotionEvent.ACTION_UP, 12f + 60 * s to 12f + 250 * s)
                db.flush()
                db.marks(board.sheet.id).map { it.pts.map(Point::x) }
            }
        ends.forEach {
            assertEquals(51f, it[0].last(), .0001f)
            assertEquals(69f, it[1].first(), .0001f)
        }
        db.remove(book.id)
    }

    @Test
    fun cancellationDropsPreviewAndClearIsReversible() {
        val book = Book("Cancel eraser")
        db.create(book, listOf(Sheet()))
        val board = Board(ctx, db, book, 0)
        board.layout(0, 0, 1024, 700)
        val dot = Mark(Tool.PEN, listOf(Point(100f, 100f)), Color.BLACK, 3f)
        board.insert(listOf(dot))
        db.flush()
        val page = board.sheet.id
        val original = db.marks(page)
        board.brush = Brush(tool = Tool.ERASER, width = 16f)
        send(board, MotionEvent.ACTION_DOWN, 112f to 112f)
        send(board, MotionEvent.ACTION_CANCEL, 112f to 112f)
        db.flush()
        assertEquals(original, db.marks(page))
        send(board, MotionEvent.ACTION_DOWN, 112f to 112f)
        send(board, MotionEvent.ACTION_UP, 112f to 112f, flags = MotionEvent.FLAG_CANCELED)
        db.flush()
        assertEquals(original, db.marks(page))
        board.clearPage()
        db.flush()
        assertTrue(db.marks(page).isEmpty())
        board.history(false)
        db.flush()
        assertEquals(original, db.marks(page))
        db.remove(book.id)
    }

    @Test
    fun versionOneDatabaseRetainsInkLayeringAndBytes() {
        val name = "v1-" + uid() + ".db"
        val path = ctx.getDatabasePath(name)
        path.parentFile?.mkdirs()
        val first = listOf(Point(100f, 100f, 1.1f, .3f))
        val second = listOf(Point(80f, 80f), Point(160f, 160f))
        SQLiteDatabase.openOrCreateDatabase(path, null).use { legacy ->
            legacy.execSQL("CREATE TABLE pages(id TEXT PRIMARY KEY)")
            legacy.execSQL("INSERT INTO pages VALUES('sheet')")
            legacy.execSQL(
                "CREATE TABLE marks(page TEXT REFERENCES pages(id),id TEXT,tool TEXT,pts BLOB," +
                    "color INTEGER,width REAL,value TEXT,font TEXT,PRIMARY KEY(page,id))"
            )
            for ((id, points) in listOf("Z" to first, "A" to second)) {
                legacy.execSQL(
                    "INSERT INTO marks VALUES('sheet',?,'PEN',?,256,4,'','')",
                    arrayOf(id, Vectors.pack(points)),
                )
            }
            legacy.version = 1
        }
        try {
            Store(ctx, name).use { migrated ->
                val marks = migrated.marks("sheet")
                assertEquals(listOf("Z", "A"), marks.map(Mark::id))
                assertEquals(listOf(first, second), marks.map(Mark::pts))
                assertEquals(listOf(1L, 2L), marks.map(Mark::layer))
                assertEquals(2, migrated.readableDatabase.version)
            }
        } finally {
            ctx.deleteDatabase(name)
        }
    }

    @Test
    fun zoomWindowWritesIntoTheSamePageAndExportsPng() {
        val book = Book("Zoom window", layout = Layout.PAGE)
        db.create(book, listOf(Sheet(paper = Paper.RULED)))
        val board = Board(ctx, db, book, 0)
        board.layout(0, 0, 1024, 700)
        val page = board.sheet
        board.toggleZoomWindow()
        board.advanceWindow = false
        val writingY = 700f * (1f - board.windowHeight)
        send(board, MotionEvent.ACTION_DOWN, 100f to writingY + 40f)
        send(board, MotionEvent.ACTION_UP, 200f to writingY + 68f)
        db.flush()
        val ink = db.marks(page.id).single()
        assertEquals(100f / board.windowMagnification, ink.pts.first().x, .01f)
        assertEquals(40f / board.windowMagnification, ink.pts.first().y, .3f)
        board.toggleZoomWindow()
        assertEquals(page.id, board.sheet.id)
        val png = java.io.ByteArrayOutputStream()
        Drawing(ctx).exportPng(board.sheet, db.marks(page.id), png)
        val header = png.toByteArray().take(4).map { it.toInt() and 255 }
        assertEquals(listOf(137, 80, 78, 71), header)
        db.remove(book.id)
    }

    @Test
    fun lastPageOfLargeNotebookSurvivesReopenWithoutTouchingOthers() {
        val book = Book("Long notebook", layout = Layout.PAGE)
        val sheets = List(120) { Sheet() }
        db.create(book, sheets)
        val first = Mark(Tool.PEN, listOf(Point(45f, 45f)), Color.BLUE, 4f)
        val body = Mark(Tool.PEN, listOf(Point(15f, 100f), Point(800f, 100f)), Color.BLACK, 2f)
        db.transaction {
            db.writeMark(this, sheets.first().id, first)
            db.writeMark(this, sheets.last().id, body)
        }
        val board = Board(ctx, db, book, 119)
        board.layout(0, 0, 1024, 700)
        board.brush = Brush(tool = Tool.ERASER, width = 18f)
        send(board, MotionEvent.ACTION_DOWN, 412f to 62f)
        send(board, MotionEvent.ACTION_UP, 412f to 182f)
        db.flush()
        db.close()
        assertEquals(120, db.pages(book.id).size)
        assertEquals(first, db.marks(sheets.first().id).single().copy(layer = 0))
        assertEquals(2, db.marks(sheets.last().id).size)
        db.remove(book.id)
    }

    private fun send(board: Board, action: Int, vararg path: Pair<Float, Float>, flags: Int = 0) {
        val prop =
            MotionEvent.PointerProperties().apply {
                id = 3
                toolType = MotionEvent.TOOL_TYPE_STYLUS
            }
        fun coords(point: Pair<Float, Float>) =
            MotionEvent.PointerCoords().apply {
                x = point.first
                y = point.second
                pressure = .8f
            }
        val event =
            MotionEvent.obtain(
                1,
                5,
                action,
                1,
                arrayOf(prop),
                arrayOf(coords(path.first())),
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_STYLUS,
                flags,
            )
        for (i in 1 until path.size) event.addBatch(5L + i, arrayOf(coords(path[i])), 0)
        try {
            assertTrue(board.onTouchEvent(event))
        } finally {
            event.recycle()
        }
    }
}
