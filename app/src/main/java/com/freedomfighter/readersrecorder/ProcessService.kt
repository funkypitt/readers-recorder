package com.freedomfighter.readersrecorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.freedomfighter.readers.speech.audio.Decode16k
import com.freedomfighter.readers.speech.summary.Summariser
import com.freedomfighter.readers.speech.summary.SummaryModel
import com.freedomfighter.readers.speech.whisper.Language
import com.freedomfighter.readers.speech.whisper.Models
import com.freedomfighter.readers.speech.whisper.Paragraphs
import com.freedomfighter.readers.speech.whisper.Prompts
import com.freedomfighter.readers.speech.whisper.Segment
import com.freedomfighter.readers.speech.whisper.Vad
import com.freedomfighter.readers.speech.whisper.Voices
import com.freedomfighter.readers.speech.whisper.WhisperLib
import com.freedomfighter.readers.speech.whisper.WhisperSession
import com.freedomfighter.readersrecorder.audio.Normalize
import com.freedomfighter.readersrecorder.data.InstalledModels
import com.freedomfighter.readersrecorder.data.LanguageChoice
import com.freedomfighter.readersrecorder.data.Prefs
import com.freedomfighter.readersrecorder.data.Recording
import com.freedomfighter.readersrecorder.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The phone's own worker: a foreground service that, one recording at a time, transcribes the
 * original with whisper.cpp (`large-v3-turbo`) into `<id>.txt`, normalises the sound into
 * `<id>.clean.m4a`, and optionally writes the main points. Heavy work runs on a single background
 * thread; the notification shows where it stands and offers to stop.
 */
class ProcessService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val cancelled = AtomicBoolean(false)
    private var lock: PowerManager.WakeLock? = null
    private var running = false
    private var lastStartId = 0
    /** Asked for from the installed-models screen: fetch the transcription model. */
    private val wantWhisper = AtomicBoolean(false)
    /** Asked for by the settings or installed-models screen: fetch the summary model. */
    private val wantModel = AtomicBoolean(false)
    /** Recordings whose summary failed while this service was up: not tried again before it restarts. */
    private val summaryFailedHere = mutableSetOf<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (!goForeground()) { stopSelf(); return START_NOT_STICKY }
        when (intent?.action) {
            ACTION_CANCEL -> {
                wantWhisper.set(false)
                wantModel.set(false)
                cancelled.set(true)
                WhisperLib.cancel()
                if (!running) finish()
            }
            else -> {
                if (intent?.action == ACTION_FETCH_WHISPER) wantWhisper.set(true)
                if (intent?.action == ACTION_FETCH_MODEL) wantModel.set(true)
                // A stop used to leave `cancelled` set for the life of the instance, so work asked
                // for right after it was dropped without a word. A new pass starts clean.
                if (!running) { running = true; cancelled.set(false); scope.launch { work(); finish() } }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun work() {
        val app = application as App
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReadersRecorder:process").apply { setReferenceCounted(false); acquire(4 * 60 * 60 * 1000L) }
        val ticker = scope.launch { while (isActive) { pushNotification(); delay(1500) } }
        try {
            while (!cancelled.get()) {
                if (wantWhisper.compareAndSet(true, false)) { fetchWhisperModel(app); continue }
                if (wantModel.compareAndSet(true, false)) { fetchSummaryModel(app); continue }
                val s = app.prefs.settings.value
                val r = app.store.recordings.value.firstOrNull {
                    needsWork(app, it, s) && it.id != RecordService.Live.id && it.id !in summaryFailedHere
                } ?: break
                Live.id = r.id; Live.percent = 0; Live.language = ""
                try {
                    withContext(Dispatchers.Default) { processOne(app, r, s.language) }
                } catch (e: Exception) {
                    if (!cancelled.get()) app.store.update(r.id) { it.copy(error = Errors.describe(this@ProcessService, e, R.string.error_transcription)) }
                }
            }
        } finally {
            ticker.cancel()
            Live.id = ""; Live.phase = ""; Live.percent = 0; Live.language = ""
            runCatching { if (lock?.isHeld == true) lock?.release() }
            running = false
            app.sync()
        }
    }

    private suspend fun fetchWhisperModel(app: App) {
        Live.id = ""; Live.phase = "model"; Live.percent = 0
        app.whisperError.value = ""
        try {
            withContext(Dispatchers.IO) {
                InstalledModels.checkWhisperSpace(this@ProcessService)
                Models.download(this@ProcessService, InstalledModels.WHISPER, { Live.percent = it.coerceIn(0, 100) }, { cancelled.get() })
            }
        } catch (e: Exception) {
            if (!cancelled.get()) app.whisperError.value = Errors.describe(this@ProcessService, e, R.string.error_download)
        } finally {
            Live.phase = ""; Live.percent = 0
        }
    }

    /**
     * The two gigabytes of the model that writes the points, fetched here rather than in a
     * coroutine of the application: under the service's notification and wake lock the phone stays
     * on it, and an interrupted download carries on from where it stopped.
     */
    private suspend fun fetchSummaryModel(app: App) {
        Live.id = ""; Live.phase = "model"; Live.percent = 0
        app.modelError.value = ""
        try {
            withContext(Dispatchers.IO) {
                SummaryModel.download(this@ProcessService, { Live.percent = it.coerceIn(0, 100) }, { cancelled.get() })
            }
            if (SummaryModel.isDownloaded(this)) app.prefs.setSummaryOnPhone(true)
        } catch (e: Exception) {
            if (!cancelled.get()) app.modelError.value = Errors.describe(this@ProcessService, e, R.string.error_download)
        } finally {
            Live.phase = ""; Live.percent = 0
        }
    }

    private fun processOne(app: App, r: Recording, language: String) {
        val store = app.store
        // Already transcribed: the only thing left is the summary, which the option may have been
        // turned on long after the recording was made.
        if (r.transcribed) { runSummary(app, r, r.spoken.ifBlank { language }); return }
        val src = Uri.fromFile(store.audio(r))
        val (chosen, fromSetting) = r.chosenLanguage(language)
        var lang = chosen.ifBlank { null }
        var heardIt = false
        var overruled = ""
        val totalMs = r.durationMs.coerceAtLeast(1)
        // 1. the careful model (large-v3-turbo), fetched once
        val model = InstalledModels.WHISPER
        app.whisperError.value = ""
        if (!InstalledModels.whisperAvailable(this)) {
            Live.phase = "model"
            InstalledModels.checkWhisperSpace(this)
            Models.download(this, model, onProgress = { Live.percent = it }, cancelled = { cancelled.get() })
            if (cancelled.get()) return
        }
        // Ours, or the sibling app's copy by file descriptor: either way a path whisper reads.
        val handle = Models.open(this, model) ?: throw ModelMissing()
        // 2. transcribe the original in five-minute pieces, the model loaded once: memory stays
        //    flat whatever the length. Each piece gets the style sentence and the end of the one before.
        Live.phase = "transcribe"; Live.percent = 0
        val segments = ArrayList<Segment>()
        var detected = ""
        var aborted = false
        handle.use { WhisperSession(handle.path, Vad.modelPath(this), Voices.load(this)).use { session ->
            // Before the first piece: which language is spoken, from several passages of speech.
            if (LanguageChoice.listens(chosen, r.languageSure)) {
                Live.phase = "language"; Live.percent = 0
                val heard = listen(src, r.durationMs * 16, session)
                if (cancelled.get()) return
                val o = LanguageChoice.decide(chosen, fromSetting, r.languageSure, heard)
                if (o.ask.isNotBlank()) { store.update(r.id) { it.copy(doubt = o.ask) }; return }
                lang = o.lang; heardIt = o.heard; overruled = o.overruled
                Live.language = if (heardIt) lang ?: "" else ""
                Live.phase = "transcribe"; Live.percent = 0
            }
            Decode16k.chunks(this, src, CHUNK_SECONDS) { pcm, startMs ->
                if (cancelled.get()) { aborted = true; return@chunks false }
                val chunkMs = pcm.size / 16L
                val prompt = if (segments.isEmpty()) Prompts.style(lang) else Prompts.forPiece(lang, segments.takeLast(12).joinToString(" ") { it.text })
                val segs = session.run(pcm, lang, prompt) { p ->
                    Live.percent = (((startMs + chunkMs * p / 100.0) / totalMs) * 100).toInt().coerceIn(0, 99)
                }
                if (segs == null) { aborted = true; return@chunks false }
                if (detected.isEmpty()) detected = session.language()
                if (lang == null && detected.isNotBlank()) { lang = detected; heardIt = true; Live.language = detected }
                segs.forEach { segments += it.copy(startMs = it.startMs + startMs, endMs = it.endMs + startMs) }
                true
            }
        } }
        if (aborted || cancelled.get()) return
        store.setTranscript(r, Paragraphs.build(segments, getString(R.string.no_speech)))
        store.update(r.id) { it.copy(spoken = lang ?: detected, heard = heardIt, overruled = overruled, doubt = "") }
        store.writeSegments(r, segments, lang ?: detected)
        // 3. the listening copy, streamed in two passes: high-pass, per-turn leveling, loudness, AAC
        if (app.prefs.settings.value.cleanOnPhone && !r.cleaned) {
            Live.phase = "clean"; Live.percent = 0
            if (Normalize.cleanCopy(this, src, store.cleanTarget(r, "m4a"), totalMs, { Live.percent = it }, { cancelled.get() })) {
                store.update(r.id) { it.copy(cleaned = true) }
            }
        }
        // 4. the main points, written by a small model on the phone.
        runSummary(app, r, lang ?: detected)
    }

    /**
     * Listen for the language over several passages of a recording [total] samples long (16 kHz).
     */
    private fun listen(src: Uri, total: Long, session: WhisperSession): Language.Heard? {
        if (total <= 0) return null
        val windows = Language.candidates(total).associateWith { at -> FloatArray(minOf(Language.WINDOW.toLong(), total - at).toInt()) }
        val end = windows.maxOf { (at, w) -> at + w.size }
        var pos = 0L
        Decode16k.chunks(this, src, CHUNK_SECONDS) { pcm, _ ->
            if (cancelled.get()) return@chunks false
            val a = pos; val b = pos + pcm.size
            for ((at, w) in windows) {
                val from = maxOf(a, at); val to = minOf(b, at + w.size)
                if (from < to) System.arraycopy(pcm, (from - a).toInt(), w, (from - at).toInt(), (to - from).toInt())
            }
            pos = b
            b < end
        }
        if (cancelled.get()) return null
        val heard = Language.detect(session, total, { at, n -> windows[at]?.let { if (it.size == n) it else it.copyOf(n) } ?: FloatArray(n) }) {
            Live.percent = it.coerceIn(0, 99)
        }
        android.util.Log.i("ReadersRecorder", "language heard: ${heard?.language} " +
            "${heard?.probs?.entries?.sortedByDescending { it.value }?.take(3)} over ${heard?.passages} passages")
        return heard
    }

    private fun runSummary(app: App, r: Recording, language: String) {
        val s = app.prefs.settings.value
        if (!s.summaryOnPhone || cancelled.get()) return
        if (!SummaryModel.isDownloaded(this) || app.store.summaryFile(r).exists()) return
        if (r.summaryTries >= Recording.MAX_SUMMARY_TRIES) return
        val text = app.store.transcript(r)
        if (text.isBlank()) { summaryFailedHere += r.id; return }
        if (!SummaryModel.roomRightNow(this)) {
            android.util.Log.i("ReadersLlama", "not enough free memory right now, the summary waits")
            summaryFailedHere += r.id
            return
        }
        val handle = SummaryModel.open(this) ?: run { summaryFailedHere += r.id; return }
        Live.phase = "summary"; Live.percent = 0
        app.store.countSummaryTry(r)
        val points = handle.use {
            Summariser.summarise(
                modelPath = it.path,
                transcript = text,
                language = language,
                onProgress = { p -> Live.percent = p.coerceIn(0, 99) },
                cancelled = { cancelled.get() },
            )
        }
        if (points != null && !cancelled.get()) {
            app.store.setSummary(r, points)
            app.store.update(r.id) { it.copy(summaryTries = 0) }
        } else if (!cancelled.get()) {
            summaryFailedHere += r.id
        } else {
            app.store.update(r.id) { it.copy(summaryTries = (it.summaryTries - 1).coerceAtLeast(0)) }
        }
    }

    private fun finish() {
        if (running) return
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(lastStartId)
    }

    override fun onDestroy() { scope.cancel(); runCatching { if (lock?.isHeld == true) lock?.release() }; super.onDestroy() }

    /** Android 15+: the daily 6 h dataSync budget ran out; leave cleanly so the queue resumes on next open. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        wantWhisper.set(false)
        wantModel.set(false)
        cancelled.set(true)
        WhisperLib.cancel()
        scope.coroutineContext.cancelChildren()
        Live.id = ""; Live.phase = ""; Live.percent = 0; Live.language = ""
        running = false
        runCatching { if (lock?.isHeld == true) lock?.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---- notification ----

    private fun goForeground(): Boolean {
        val n = buildNotification()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(NOTIF_ID, n)
            true
        } catch (_: IllegalStateException) {
            // Android 15+: background start refused or daily dataSync budget spent; work waits for next open.
            false
        }
    }

    private fun pushNotification() = (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, buildNotification())

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.channel_processing), NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null); enableVibration(false) })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 3, Intent(this, ProcessService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val title = (application as App).store.get(Live.id)?.title ?: getString(R.string.app_title)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(phaseLabel(this, Live.phase, Live.percent))
            .setSmallIcon(R.drawable.ic_mic)
            .setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false)
            .setProgress(100, Live.percent, Live.phase.isEmpty())
            .addAction(0, getString(R.string.stop), cancel)
            .build()
    }

    /** What the screens and the notification show while a recording is being worked on. */
    object Live {
        var id by mutableStateOf("")
        var phase by mutableStateOf("")   // model | decode | language | transcribe | clean | summary
        /** The language heard on the recording being transcribed, once it is known. */
        var language by mutableStateOf("")
        var percent by mutableIntStateOf(0)
        val busy: Boolean get() = id.isNotBlank() || phase.isNotBlank()
    }

    companion object {
        const val ACTION_CANCEL = "com.freedomfighter.readersrecorder.PROCESS_CANCEL"
        const val ACTION_FETCH_WHISPER = "com.freedomfighter.readersrecorder.FETCH_WHISPER_MODEL"
        const val ACTION_FETCH_MODEL = "com.freedomfighter.readersrecorder.FETCH_SUMMARY_MODEL"
        private const val CHUNK_SECONDS = 300
        private const val CHANNEL_ID = "processing"
        private const val NOTIF_ID = 2

        fun phaseLabel(ctx: Context, phase: String, percent: Int): String = when (phase) {
            "model" -> ctx.getString(R.string.phase_model, percent)
            "decode" -> ctx.getString(R.string.phase_decode)
            "language" -> ctx.getString(R.string.phase_language)
            "transcribe" -> ctx.getString(R.string.phase_transcribe, percent) +
                (if (Live.language.isNotBlank()) " · " + ctx.getString(R.string.heard_line, Prefs.spokenName(ctx, Live.language)) else "")
            "clean" -> ctx.getString(R.string.phase_clean)
            "summary" -> ctx.getString(R.string.phase_summary, percent)
            else -> ctx.getString(R.string.phase_waiting)
        }

        fun needsWork(app: App, r: Recording, s: Settings): Boolean {
            if (r.durationMs <= 0 || r.error.isNotBlank() || r.mode(s.processing) != "phone") return false
            if (!r.transcribed && r.doubt.isNotBlank()) return false
            if (!r.transcribed) return true
            return s.summaryOnPhone && (r.createdAt >= s.summarySince || r.summaryAsked) &&
                r.summaryTries < Recording.MAX_SUMMARY_TRIES &&
                SummaryModel.isDownloaded(app) && !app.store.summaryFile(r).exists()
        }

        /** Start the queue if the phone is the transcriber and something waits. */
        fun kick(ctx: Context) {
            val app = ctx.applicationContext as App
            val s = app.prefs.settings.value
            if (app.store.recordings.value.none { needsWork(app, it, s) }) return
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, ProcessService::class.java)) }
        }
        /** Fetch the transcription model under the notification and the wake lock. */
        fun fetchWhisper(ctx: Context) = runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, ProcessService::class.java).setAction(ACTION_FETCH_WHISPER))
        }
        /** Fetch the model that writes the points, under the notification and the wake lock. */
        fun fetchModel(ctx: Context) = runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, ProcessService::class.java).setAction(ACTION_FETCH_MODEL))
        }

        fun cancel(ctx: Context) { runCatching { ctx.startService(Intent(ctx, ProcessService::class.java).setAction(ACTION_CANCEL)) } }
    }
}
