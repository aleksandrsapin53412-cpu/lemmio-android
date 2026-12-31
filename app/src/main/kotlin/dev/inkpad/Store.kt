package dev.inkpad

import android.content.Context
import android.database.Cursor
import android.database.sqlite.*
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future

data class Book(
    val name: String,
    val subject: String = "",
    val term: String = "",
    val folder: String = "",
    val tags: String = "",
    val layout: Layout = Layout.FLOW,
    val id: String = uid(),
    val version: String = uid(),
    val parents: String = "",
    val modified: Long = System.currentTimeMillis(),
) {
    val path
        get() =
            listOf(subject, term) + folder.split('/').map { it.trim() }.filter { it.isNotEmpty() }

    fun matches(s: String) = (path + listOf(name, tags)).any { it.contains(s, true) }
}

data class Sheet(
    val id: String = uid(),
    val w: Int = 1000,
    val h: Int = 1414,
    val paper: Paper = Paper.GRID,
    val gap: Int = 32,
    val background: Int = 0,
    val pdf: String = "",
    val index: Int = 0,
)

data class Tape(
    val book: String,
    val file: String,
    val transcript: String = "",
    val created: Long = System.currentTimeMillis(),
)

fun Context.assetFile(id: String): File {
    require(id.matches(Regex("[0-9a-f-]{36}")))
    return File(filesDir, "media").apply { mkdirs() }.resolve(id)
}

private fun SQLiteDatabase.runSql(sql: String, vararg args: Any) = execSQL(sql, args)

private fun <T> SQLiteDatabase.rows(sql: String, vararg args: String, read: (Cursor) -> T) =
    rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }

class Store internal constructor(ctx: Context, filename: String = "notes.db") :
    SQLiteOpenHelper(ctx, filename, null, 2) {
    companion object {
        @Volatile private var instance: Store? = null

        fun get(context: Context) =
            instance
                ?: synchronized(this) {
                    instance ?: Store(context.applicationContext).also { instance = it }
                }
    }

    private val writer = Executors.newSingleThreadExecutor()
    private var pending: Future<*>? = null

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.execSQL("PRAGMA synchronous=FULL")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE books(id TEXT PRIMARY KEY,name TEXT,subject TEXT,term TEXT,folder TEXT,tags TEXT,layout TEXT,version TEXT,parents TEXT,modified INTEGER)"
        )
        db.execSQL(
            "CREATE TABLE pages(id TEXT PRIMARY KEY,book TEXT REFERENCES books(id) ON DELETE CASCADE,pos INTEGER,w INTEGER,h INTEGER,paper TEXT,gap INTEGER,bg INTEGER,pdf TEXT,idx INTEGER)"
        )
        db.execSQL("CREATE INDEX pages_book ON pages(book,pos)")
        db.execSQL(
            "CREATE TABLE marks(page TEXT REFERENCES pages(id) ON DELETE CASCADE,id TEXT,tool TEXT,pts BLOB,color INTEGER,width REAL,value TEXT,font TEXT,layer INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(page,id))"
        )
        db.execSQL(
            "CREATE TABLE tapes(book TEXT REFERENCES books(id) ON DELETE CASCADE,file TEXT PRIMARY KEY,transcript TEXT,created INTEGER)"
        )
        db.execSQL("CREATE TABLE seen(version TEXT PRIMARY KEY)")
        db.execSQL("CREATE INDEX marks_layer ON marks(page,layer)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion == 1 && newVersion == 2)
        db.execSQL("ALTER TABLE marks ADD COLUMN layer INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE marks SET layer = rowid")
        db.execSQL("CREATE INDEX marks_layer ON marks(page,layer)")
    }

    fun books() =
        readableDatabase.rows("SELECT * FROM books ORDER BY modified DESC") { c ->
            Book(
                c.getString(1),
                c.getString(2),
                c.getString(3),
                c.getString(4),
                c.getString(5),
                Layout.valueOf(c.getString(6)),
                c.getString(0),
                c.getString(7),
                c.getString(8),
                c.getLong(9),
            )
        }

    fun pages(book: String) =
        readableDatabase.rows("SELECT * FROM pages WHERE book=? ORDER BY pos", book) { c ->
            Sheet(
                c.getString(0),
                c.getInt(3),
                c.getInt(4),
                Paper.valueOf(c.getString(5)),
                c.getInt(6),
                c.getInt(7),
                c.getString(8),
                c.getInt(9),
            )
        }

    fun marks(page: String) =
        readableDatabase.rows("SELECT * FROM marks WHERE page=? ORDER BY layer,rowid", page) { c ->
            Mark(
                Tool.valueOf(c.getString(2)),
                Vectors.read(c.getBlob(3)),
                c.getInt(4),
                c.getFloat(5),
                c.getString(6),
                c.getString(7),
                c.getString(1),
                c.getLong(8),
            )
        }

    fun tapes(book: String) =
        readableDatabase.rows("SELECT * FROM tapes WHERE book=? ORDER BY created DESC", book) { c ->
            Tape(c.getString(0), c.getString(1), c.getString(2), c.getLong(3))
        }

    fun search(query: String): Set<String> {
        val db = readableDatabase
        return (db.rows(
                "SELECT book,value FROM marks JOIN pages ON marks.page=pages.id WHERE tool='TEXT' UNION ALL SELECT book,transcript FROM tapes"
            ) {
                if (it.getString(1).contains(query, true)) it.getString(0) else ""
            })
            .toSet()
    }

    fun <T> transaction(fn: SQLiteDatabase.() -> T): T {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            return fn(db).also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    fun stamp(db: SQLiteDatabase, id: String) {
        val version = uid()
        db.runSql(
            "UPDATE books SET parents=substr(version||','||parents,1,37000),version=?,modified=? WHERE id=?",
            version,
            System.currentTimeMillis(),
            id,
        )
        seen(db, version)
    }

    fun seen(db: SQLiteDatabase, v: String) = db.runSql("INSERT OR IGNORE INTO seen VALUES(?)", v)

    fun known(v: String) =
        readableDatabase.rows("SELECT version FROM seen WHERE version=?", v) { true }.isNotEmpty()

    fun writeBook(db: SQLiteDatabase, b: Book) {
        db.runSql(
            "INSERT INTO books VALUES(?,?,?,?,?,?,?,?,?,?)",
            b.id,
            b.name,
            b.subject,
            b.term,
            b.folder,
            b.tags,
            b.layout.name,
            b.version,
            b.parents,
            b.modified,
        )
        seen(db, b.version)
    }

    fun writePage(db: SQLiteDatabase, book: String, i: Int, p: Sheet) {
        db.runSql(
            "INSERT INTO pages VALUES(?,?,?,?,?,?,?,?,?,?)",
            p.id,
            book,
            i,
            p.w,
            p.h,
            p.paper.name,
            p.gap,
            p.background,
            p.pdf,
            p.index,
        )
    }

    fun writeMark(db: SQLiteDatabase, page: String, m: Mark) {
        db.runSql(
            """
                INSERT INTO marks(page,id,tool,pts,color,width,value,font,layer)
                VALUES(?,?,?,?,?,?,?,?,COALESCE(NULLIF(?,0),
                    (SELECT COALESCE(MAX(layer),0)+1 FROM marks WHERE page=?)))
            """
                .trimIndent(),
            page,
            m.id,
            m.tool.name,
            Vectors.pack(m.pts),
            m.color,
            m.width,
            m.value,
            m.font,
            m.layer,
            page,
        )
    }

    fun writeTape(db: SQLiteDatabase, t: Tape) =
        db.runSql(
            "INSERT OR REPLACE INTO tapes VALUES(?,?,?,?)",
            t.book,
            t.file,
            t.transcript,
            t.created,
        )

    fun create(b: Book, ps: List<Sheet>) = transaction {
        writeBook(this, b)
        ps.forEachIndexed { i, p -> writePage(this, b.id, i, p) }
    }

    fun update(b: Book) = transaction {
        runSql(
            "UPDATE books SET name=?,subject=?,term=?,folder=?,tags=?,layout=? WHERE id=?",
            b.name,
            b.subject,
            b.term,
            b.folder,
            b.tags,
            b.layout.name,
            b.id,
        )
        stamp(this, b.id)
    }

    fun remove(id: String) = transaction { runSql("DELETE FROM books WHERE id=?", id) }

    fun saveTape(t: Tape) = transaction {
        writeTape(this, t)
        stamp(this, t.book)
    }

    fun changePages(b: String, list: List<Sheet>, duplicate: Pair<String, String>? = null) {
        flush()
        transaction {
            val old = pages(b).map { it.id }.toSet()
            val ids = list.map { it.id }.toSet()
            (old - ids).forEach { runSql("DELETE FROM pages WHERE id=?", it) }
            list.forEachIndexed { i, p ->
                if (p.id !in old) writePage(this, b, i, p)
                else
                    runSql(
                        "UPDATE pages SET pos=?,w=?,h=?,paper=?,gap=?,bg=? WHERE id=?",
                        i,
                        p.w,
                        p.h,
                        p.paper.name,
                        p.gap,
                        p.background,
                        p.id,
                    )
            }
            duplicate?.let { (from, to) ->
                runSql(
                    "INSERT INTO marks SELECT ?,id,tool,pts,color,width,value,font,layer FROM marks WHERE page=? ORDER BY layer,rowid",
                    to,
                    from,
                )
            }
            stamp(this, b)
        }
    }

    // Immutable edit snapshots are queued in stylus order. A transaction includes its revision.
    fun edit(b: String, p: String, e: Edit, done: (Throwable?) -> Unit) {
        pending =
            writer.submit {
                val result = runCatching {
                    transaction {
                        e.before.forEach {
                            runSql("DELETE FROM marks WHERE page=? AND id=?", p, it.id)
                        }
                        e.after.forEach { writeMark(this, p, it) }
                        stamp(this, b)
                    }
                }
                done(result.exceptionOrNull())
            }
    }

    fun flush() {
        pending?.get()
    }
}
