package dev.inkpad

import android.graphics.Color
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.vosk.Model
import org.vosk.Recognizer

@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val ctx
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun pdfRoundTripOnNativeAndroid() {
        val db = Store.get(ctx)
        val b = Book("PDF integration test")
        val sheets = listOf(Sheet(), Sheet(paper = Paper.DOT))
        db.create(b, sheets)
        val id = uid()
        try {
            val m = Mark(Tool.PEN, listOf(Point(5f, 10f), Point(220f, 120f)), Color.BLUE, 4f)
            db.transaction { db.writeMark(this, sheets.first().id, m) }
            ctx.assetFile(id).outputStream().use { Drawing(ctx).export(db, sheets, false, it) }
            val pdf = Drawing(ctx).pdfPages(id)
            assertEquals(2, pdf.size)
            assertTrue(Drawing(ctx).thumbnail(pdf[0], emptyList(), false, false).height > 0)
        } finally {
            db.remove(b.id)
            ctx.assetFile(id).delete()
        }
    }

    @Test
    fun pdfTextSearchFindsNativeTextAndDoesNotChangeSource() {
        org.junit.Assume.assumeTrue(Build.VERSION.SDK_INT >= 35)
        val db = Store.get(ctx)
        val book = Book("PDF text search")
        val sheet = Sheet(paper = Paper.BLANK)
        val source = ctx.assetFile(uid())
        db.create(book, listOf(sheet))
        try {
            val text =
                Mark(
                    Tool.TEXT,
                    listOf(Point(80f, 120f), Point(300f, 166f)),
                    Color.BLACK,
                    26f,
                    "Lemmio needle",
                )
            db.transaction { db.writeMark(this, sheet.id, text) }
            source.outputStream().use { Drawing(ctx).export(db, listOf(sheet), false, it) }
            val original = source.readBytes()
            val pages = Drawing(ctx).pdfPages(source.name)
            val hit = findPdfText(ctx, pages, "needle").single()
            assertEquals(pages.single().id, hit.sheetId)
            assertTrue(hit.rectangles.all { it.l >= 0f && it.r <= pages.single().w && it.b > it.t })
            assertArrayEquals(original, source.readBytes())
        } finally {
            db.remove(book.id)
            source.delete()
        }
    }

    @Test
    fun offlineModelLoads() {
        if ("ru.zip" !in ctx.assets.list("").orEmpty()) return
        Speech.install(ctx)
        Model(Speech.path(ctx).path).use { model ->
            Recognizer(model, 16000f).use { r ->
                r.acceptWaveForm(ByteArray(32000), 32000)
                assertTrue(r.finalResult.contains("text"))
            }
        }
    }
}
