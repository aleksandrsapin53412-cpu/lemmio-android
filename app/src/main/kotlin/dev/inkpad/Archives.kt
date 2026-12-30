package dev.inkpad

import android.app.job.*
import android.content.*
import android.net.Uri
import android.provider.DocumentsContract as D
import java.io.*
import java.util.zip.*
import kotlin.concurrent.thread

private fun DataOutputStream.text(s: String) {
    val buf = s.toByteArray()
    writeInt(buf.size)
    write(buf)
}

private fun DataInputStream.blob(limit: Int): ByteArray {
    val n = readInt()
    require(n in 0..limit)
    return ByteArray(n).also { readFully(it) }
}

private fun DataInputStream.text() = String(blob(1024 * 1024), Charsets.UTF_8)

private fun DataInputStream.count(max: Int) = readInt().also { require(it in 0..max) }

private fun DataInputStream.key() = text().also { require(it.matches(Regex("[a-f0-9-]{36}"))) }

class Archives(private val ctx: Context) {
    private val db = Store.get(ctx)
    private val resolver = ctx.contentResolver

    fun export(b: Book, out: OutputStream) {
        db.flush()
        val files = linkedSetOf<String>()
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("notes-1"))
            val d = DataOutputStream(zip)
            with(d) {
                listOf(
                        b.id,
                        b.version,
                        b.parents,
                        b.name,
                        b.subject,
                        b.term,
                        b.folder,
                        b.tags,
                        b.layout.name,
                    )
                    .forEach { text(it) }
                val sheets = db.pages(b.id)
                writeInt(sheets.size)
                for (p in sheets) {
                    writeInt(p.w)
                    writeInt(p.h)
                    text(p.paper.name)
                    writeInt(p.gap)
                    writeInt(p.background)
                    text(p.pdf)
                    writeInt(p.index)
                    if (p.pdf.isNotEmpty()) files += p.pdf
                    val marks = db.marks(p.id)
                    writeInt(marks.size)
                    for (m in marks) {
                        text(m.tool.name)
                        writeInt(m.color)
                        writeFloat(m.width)
                        text(m.value)
                        text(m.font)
                        val pts = Vectors.pack(m.pts)
                        writeInt(pts.size)
                        write(pts)
                        if (m.tool == Tool.IMAGE) files += m.value
                        if (m.font.isNotEmpty()) files += m.font
                    }
                }
                val tapes = db.tapes(b.id)
                writeInt(tapes.size)
                for (t in tapes) {
                    text(t.file)
                    text(t.transcript)
                    writeLong(t.created)
                    files += t.file
                }
                writeInt(0x1fade)
            }
            zip.closeEntry()
            for (f in files) {
                zip.putNextEntry(ZipEntry(f))
                ctx.assetFile(f).inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            check(db.books().firstOrNull { it.id == b.id }?.version == b.version) {
                "Revision changed"
            }
            zip.putNextEntry(ZipEntry("complete"))
            zip.closeEntry()
        }
    }

    // An explicit restore always adds a copy. Sync advances only a common ancestor.
    fun restore(input: InputStream, sync: Boolean = false): String? {
        val files = mutableMapOf<String, String>()
        fun mapped(id: String) =
            if (id.isBlank()) ""
            else
                files.getOrPut(id) {
                    require(id.matches(Regex("[a-f0-9-]{36}")))
                    uid()
                }
        return ZipInputStream(input.buffered()).use { zip ->
            require(zip.nextEntry?.name == "notes-1")
            val d = DataInputStream(zip)
            val original = d.key()
            val version = d.key()
            if (sync && db.known(version)) return null
            val parents = d.text()
            val incoming =
                Book(
                    d.text(),
                    d.text(),
                    d.text(),
                    d.text(),
                    d.text(),
                    Layout.valueOf(d.text()),
                    original,
                    version,
                    parents,
                )
            val old = db.books().find { it.id == original }
            val conflict = old != null && old.version !in parents.split(',')
            val b =
                when {
                    !sync ->
                        incoming.copy(
                            id = uid(),
                            version = uid(),
                            parents = "",
                            name = incoming.name + " (2)",
                        )
                    conflict ->
                        incoming.copy(
                            id = uid(),
                            version = uid(),
                            parents = "",
                            name = incoming.name + " (↔)",
                        )
                    else -> incoming
                }
            val created = mutableListOf<File>()
            try {
                db.transaction {
                    if (sync && !conflict && old != null) {
                        check(db.books().find { it.id == original }?.version == old.version)
                        delete("books", "id=?", arrayOf(original))
                    }
                    db.writeBook(this, b)
                    if (sync) db.seen(this, version)
                    val size = d.count(10000)
                    require(size > 0)
                    repeat(size) { i ->
                        val p =
                            Sheet(
                                w = d.count(12000),
                                h = d.count(12000),
                                paper = Paper.valueOf(d.text()),
                                gap = d.count(512),
                                background = d.readInt(),
                                pdf = mapped(d.text()),
                                index = d.count(100000),
                            )
                        require(p.w >= 100 && p.h >= 100 && p.gap >= 8)
                        db.writePage(this, b.id, i, p)
                        repeat(d.count(1000000)) {
                            val tool = Tool.valueOf(d.text())
                            val color = d.readInt()
                            val width = d.readFloat()
                            require(width in .01f..5000f)
                            val value = d.text()
                            val font = mapped(d.text())
                            val mark =
                                Mark(
                                    tool,
                                    Vectors.read(d.blob(1800008)),
                                    color,
                                    width,
                                    if (tool == Tool.IMAGE) mapped(value) else value,
                                    font,
                                )
                            db.writeMark(this, p.id, mark)
                        }
                    }
                    repeat(d.count(10000)) {
                        db.writeTape(this, Tape(b.id, mapped(d.key()), d.text(), d.readLong()))
                    }
                    require(d.readInt() == 0x1fade)
                    zip.closeEntry()
                    val missing = files.toMutableMap()
                    var total = 0L
                    repeat(files.size) {
                        val file =
                            ctx.assetFile(requireNotNull(missing.remove(zip.nextEntry?.name)))
                        created += file
                        file.outputStream().use { out ->
                            val buf = ByteArray(65536)
                            while (true) {
                                val n = zip.read(buf)
                                if (n < 0) break
                                total += n
                                require(total <= 4_000_000_000L)
                                out.write(buf, 0, n)
                            }
                        }
                        zip.closeEntry()
                    }
                    require(zip.nextEntry?.name == "complete" && missing.isEmpty())
                }
                b.id
            } catch (e: Throwable) {
                created.forEach { it.delete() }
                throw e
            }
        }
    }

    fun exchange(tree: Uri, sync: Boolean): Int {
        db.flush()
        val root = D.getTreeDocumentId(tree)
        val folder = D.buildDocumentUriUsingTree(tree, root)
        val children = D.buildChildDocumentsUriUsingTree(tree, root)
        val names = mutableMapOf<String, Uri>()
        requireNotNull(
                resolver.query(
                    children,
                    arrayOf(D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_DOCUMENT_ID),
                    null,
                    null,
                    null,
                )
            )
            .use { c ->
                while (c.moveToNext()) names[c.getString(0)] =
                    D.buildDocumentUriUsingTree(tree, c.getString(1))
            }
        val prefix = if (sync) "sync-" else "backup-"
        var changes = 0
        if (sync)
            for ((name, uri) in names.toSortedMap()) {
                if (!name.startsWith(prefix) || !name.endsWith(".zip")) continue
                val version = name.removeSuffix(".zip").takeLast(36)
                if (!db.known(version)) {
                    requireNotNull(resolver.openInputStream(uri)).use {
                        if (restore(it, true) != null) changes++
                    }
                }
            }
        for (b in db.books()) {
            val name = prefix + b.modified + "-" + b.version + ".zip"
            if (name in names) continue
            val tmp =
                requireNotNull(
                    D.createDocument(resolver, folder, "application/octet-stream", name + ".part")
                )
            try {
                requireNotNull(resolver.openOutputStream(tmp)).use { export(b, it) }
                requireNotNull(D.renameDocument(resolver, tmp, name))
                changes++
            } catch (e: Throwable) {
                runCatching { D.deleteDocument(resolver, tmp) }
                throw e
            }
        }
        return changes
    }
}

class BackupJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            val result = runCatching {
                if (Speech.recording || Speech.processing) error("Audio busy")
                val prefs = getSharedPreferences("notes", 0)
                val dir = prefs.getString("backup", null)
                if (dir != null) Archives(this).exchange(Uri.parse(dir), false)
            }
            getSharedPreferences("notes", 0)
                .edit()
                .putLong("lastBackup", if (result.isSuccess) System.currentTimeMillis() else -1L)
                .apply()
            jobFinished(params, result.isFailure)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}

fun Context.scheduleBackups() {
    getSystemService(JobScheduler::class.java)
        .schedule(
            JobInfo.Builder(44, ComponentName(this, BackupJob::class.java))
                .setPeriodic(24L * 60 * 60 * 1000)
                .setPersisted(true)
                .build()
        )
}
