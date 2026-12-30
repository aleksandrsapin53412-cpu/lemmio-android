package dev.inkpad

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import java.io.File
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w854dp-h1280dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabletTest {
    @Test
    fun penStaysActiveAcrossTwoFingerNavigation() {
        val ctx = RuntimeEnvironment.getApplication()
        val store = Store.get(ctx)
        val book = Book("Navigation", layout = Layout.FREE)
        store.create(book, listOf(Sheet()))
        val view = Board(ctx, store, book, 0)
        view.layout(0, 0, 854, 1280)
        fun send(action: Int, vararg xs: Int) {
            val props = Array(xs.size) { i ->
                MotionEvent.PointerProperties().apply {
                    id = i + 2
                    toolType = if (i == 0) MotionEvent.TOOL_TYPE_STYLUS else MotionEvent.TOOL_TYPE_FINGER
                }
            }
            val points = Array(xs.size) { i ->
                MotionEvent.PointerCoords().apply {
                    x = xs[i].toFloat()
                    y = 300f + i * 50f
                    pressure = .6f
                }
            }
            val event = MotionEvent.obtain(
                10, 50, action, xs.size, props, points, 0, 0, 1f, 1f, 0, 0,
                InputDevice.SOURCE_STYLUS, 0
            )
            view.onTouchEvent(event)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, 210)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), 220, 380)
        send(MotionEvent.ACTION_POINTER_DOWN or (2 shl 8), 240, 380, 480)
        send(MotionEvent.ACTION_MOVE, 260, 370, 510)
        send(MotionEvent.ACTION_POINTER_UP or (2 shl 8), 280, 370, 510)
        send(MotionEvent.ACTION_POINTER_UP or (1 shl 8), 300, 370)
        send(MotionEvent.ACTION_UP, 320)
        store.flush()
        val mark = store.marks(view.sheet.id).single()
        assertEquals(Tool.PEN, mark.tool)
        assertTrue(mark.pts.size >= 3)
        assertTrue(mark.pts.all { it.pressure > 0 })
        store.remove(book.id)
    }

    @Test
    fun portraitEnglishEditor() {
        val control = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = control.get()
        val book = Book("Calculus", "Analysis", "Term 3")
        activity.db.create(book, listOf(Sheet(paper = Paper.DOT)))
        activity.ru = false
        val root = activity.window.decorView
        val image = Bitmap.createBitmap(854, 1280, Bitmap.Config.ARGB_8888)
        fun render() {
            repeat(6) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(854, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY)
                )
                root.layout(0, 0, 854, 1280)
                root.draw(Canvas(image))
            }
        }
        render()
        activity.open(book)
        val board = activity.board!!
        Handwriting(board).insert("Differentiation", Point(50f, 80f), 34f, "", 0)
        activity.db.flush()
        render()
        val folder = File("build/screens").apply { mkdirs() }
        folder.resolve("portrait.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        assertTrue("Canvas dimensions ${board.width} x ${board.height}", board.height > board.width && board.width > 0)
        control.pause().stop().destroy()
    }
}
