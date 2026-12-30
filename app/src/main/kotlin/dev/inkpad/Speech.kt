package dev.inkpad

import android.app.*
import android.content.*
import android.media.*
import android.net.Uri
import android.os.*
import androidx.compose.runtime.*
import java.io.*
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

object Speech {
    const val checksum = "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4"
    var active by mutableStateOf<Tape?>(null)
    var live by mutableStateOf("")
    var progress by mutableIntStateOf(0)
    var error by mutableStateOf("")
    var processing by mutableStateOf(false)
    var changed by mutableIntStateOf(0)
    var recording by mutableStateOf(false)

    fun path(ctx: Context) = File(ctx.filesDir, "vosk-ru")

    @Synchronized
    fun install(ctx: Context, uri: Uri? = null) {
        val dir = path(ctx)
        if (dir.exists()) return
        val archive = File(ctx.cacheDir, "speech.zip")
        val src =
            if (uri == null) ctx.assets.open("ru.zip")
            else requireNotNull(ctx.contentResolver.openInputStream(uri))
        src.use { input ->
            archive.outputStream().use { out ->
                val buf = ByteArray(65536)
                var size = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    size += n
                    require(size <= 46236750)
                    out.write(buf, 0, n)
                }
            }
        }
        val hash = MessageDigest.getInstance("SHA-256")
        archive.inputStream().use {
            val buf = ByteArray(65536)
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                hash.update(buf, 0, n)
            }
        }
        require(hash.digest().joinToString("") { "%02x".format(it) } == checksum) {
            "vosk-model-small-ru-0.22.zip · SHA-256"
        }
        val tmp = File(ctx.filesDir, "install-ru").apply { mkdirs() }
        ZipInputStream(archive.inputStream().buffered()).use { z ->
            while (true) {
                val entry = z.nextEntry ?: break
                if (!entry.isDirectory) {
                    val f = File(tmp, entry.name.substringAfter('/'))
                    require(f.canonicalPath.startsWith(tmp.canonicalPath + "/"))
                    f.parentFile!!.mkdirs()
                    f.outputStream().use { z.copyTo(it) }
                }
            }
        }
        check(tmp.renameTo(dir))
        archive.delete()
    }

    fun available(ctx: Context) = path(ctx).exists() || "ru.zip" in ctx.assets.list("").orEmpty()

    fun start(ctx: Context, t: Tape) {
        if (processing) return
        processing = true
        error = ""
        live = ""
        active = t
        progress = 0
        thread(name = "Russian ASR") {
            try {
                install(ctx)
                transcribe(ctx, t)
            } catch (e: Throwable) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                processing = false
                changed++
            }
        }
    }

    // The recognizer tails the durable WAV instead of blocking the microphone thread.
    private fun transcribe(ctx: Context, t: Tape) {
        val db = Store.get(ctx)
        val text = StringBuilder()
        var bytes = 0L
        var last = 0L
        fun segment(json: String) {
            val line = JSONObject(json).optString("text")
            if (line.isNotBlank()) {
                text.append("%02d:%02d  ".format(last / 60, last % 60)).append(line).append('\n')
                live = text.toString()
                db.saveTape(t.copy(transcript = live))
            }
            last = bytes / 32000
        }
        Model(path(ctx).path).use { model ->
            Recognizer(model, 16000f).use { r ->
                RandomAccessFile(ctx.assetFile(t.file), "r").use { f ->
                    f.seek(44)
                    val buf = ByteArray(8000)
                    while (true) {
                        val n = f.read(buf)
                        if (n <= 0) {
                            if (recording && active?.file == t.file) {
                                Thread.sleep(130)
                                continue
                            }
                            break
                        }
                        bytes += n
                        if (r.acceptWaveForm(buf, n)) segment(r.result)
                        else if (recording)
                            live =
                                text.toString() + JSONObject(r.partialResult).optString("partial")
                        progress = (bytes / 32000).toInt()
                    }
                    segment(r.finalResult)
                }
            }
        }
    }
}

fun wavHeader(file: RandomAccessFile) {
    val end = file.length().coerceAtLeast(44)
    fun le(i: Int) = file.writeInt(Integer.reverseBytes(i))
    fun small(n: Int) = file.writeShort(java.lang.Short.reverseBytes(n.toShort()).toInt())
    file.seek(0)
    file.writeBytes("RIFF")
    le((end - 8).toInt())
    file.writeBytes("WAVEfmt ")
    le(16)
    small(1)
    small(1)
    le(16000)
    le(32000)
    small(2)
    small(16)
    file.writeBytes("data")
    le((end - 44).toInt())
    file.seek(end)
}

class Recorder : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            Speech.recording = false
            return START_NOT_STICKY
        }
        if (Speech.recording) return START_NOT_STICKY
        val book = intent?.getStringExtra("book") ?: return START_NOT_STICKY
        val ru = intent.getBooleanExtra("ru", true)
        val title = if (ru) "Запись лекции" else "Lecture recording"
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel("mic", title, NotificationManager.IMPORTANCE_LOW)
            )
        val stop =
            PendingIntent.getService(
                this,
                1,
                Intent(this, Recorder::class.java).setAction("stop"),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val notice =
            Notification.Builder(this, "mic")
                .setContentTitle(title)
                .setSmallIcon(R.drawable.ic_mic)
                .setOngoing(true)
                .addAction(
                    Notification.Action.Builder(null, if (ru) "Остановить" else "Stop", stop)
                        .build()
                )
                .build()
        startForeground(42, notice)
        val tape = Tape(book, uid())
        Speech.active = tape
        Speech.recording = true
        Speech.error = ""
        Speech.changed++
        thread(name = "PCM capture") {
            val lock =
                getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notes:audio")
            try {
                lock.acquire(3 * 60 * 60 * 1000L)
                record(tape)
            } catch (e: Throwable) {
                Speech.error = e.message ?: e.javaClass.simpleName
            } finally {
                if (lock.isHeld) lock.release()
                Speech.recording = false
                Speech.changed++
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun record(t: Tape) {
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val mic =
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                16000,
                mono,
                pcm,
                maxOf(64000, AudioRecord.getMinBufferSize(16000, mono, pcm)),
            )
        try {
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            RandomAccessFile(assetFile(t.file), "rw").use { file ->
                wavHeader(file)
                Store.get(this).saveTape(t)
                Speech.changed++
                if (Speech.available(this)) Speech.start(this, t)
                val data = ByteArray(8000)
                var count = 0
                try {
                    while (Speech.recording) {
                        val n = mic.read(data, 0, data.size)
                        check(n > 0)
                        file.write(data, 0, n)
                        if (++count % 16 == 0) {
                            wavHeader(file)
                            file.fd.sync()
                        }
                    }
                } finally {
                    wavHeader(file)
                    file.fd.sync()
                }
            }
        } finally {
            mic.release()
        }
    }

    override fun onDestroy() {
        Speech.recording = false
        super.onDestroy()
    }
}

// Normalize system decoder output to mono PCM16, carrying phase across buffer boundaries.
fun importAudio(ctx: Context, uri: Uri, book: String): Tape {
    val tape = Tape(book, uid())
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(ctx, uri, null)
        val track =
            (0 until extractor.trackCount).first {
                extractor
                    .getTrackFormat(it)
                    .getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            }
        extractor.selectTrack(track)
        var format = extractor.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            RandomAccessFile(ctx.assetFile(tape.file), "rw").use { out ->
                wavHeader(out)
                val info = MediaCodec.BufferInfo()
                var eos = false
                var phase = 0
                while (true) {
                    if (!eos) {
                        val i = codec.dequeueInputBuffer(10000)
                        if (i >= 0) {
                            val buf = codec.getInputBuffer(i)!!
                            val n = extractor.readSampleData(buf, 0)
                            if (n < 0) {
                                eos = true
                                codec.queueInputBuffer(
                                    i,
                                    0,
                                    0,
                                    0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                            } else {
                                codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val i = codec.dequeueOutputBuffer(info, 10000)
                    if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
                    if (i < 0) continue
                    val buf = codec.getOutputBuffer(i)!!.order(ByteOrder.LITTLE_ENDIAN)
                    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val ch = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    require(rate > 0 && ch in 1..16)
                    require(format.getInteger(MediaFormat.KEY_PCM_ENCODING, 2) == 2)
                    val bytes = ByteArrayOutputStream()
                    while (buf.remaining() >= ch * 2) {
                        var sum = 0
                        repeat(ch) { sum += buf.short.toInt() }
                        phase += 16000
                        while (phase >= rate) {
                            phase -= rate
                            bytes.write(sum / ch)
                            bytes.write((sum / ch) shr 8)
                        }
                    }
                    out.write(bytes.toByteArray())
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
                require(out.length() > 44)
                wavHeader(out)
            }
        } finally {
            codec.release()
        }
    } finally {
        extractor.release()
    }
    Store.get(ctx).saveTape(tape)
    return tape
}
