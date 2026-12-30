package dev.inkpad

import android.graphics.Color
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
