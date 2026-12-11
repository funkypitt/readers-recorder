package com.freedomfighter.readersrecorder.data

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * One recording or imported audio file. The audio lives in `files/recordings/<id>.<ext>`; once
 * cleaned, `<id>.clean.m4a` (or `.mp3` from the workstation) sits beside it and is what plays.
 * The transcript is `<id>.txt`. On the server everything shares [base].
 */
data class Recording(
    val id: String,
    val title: String,
    val createdAt: Long,
    val durationMs: Long,
    /** Legacy category kept only so older untitled recordings keep their server file stem. */
    val kind: String = "",
    val uploaded: Boolean = false,
    val cleaned: Boolean = false,
    val transcribed: Boolean = false,
    /** Last sync or transcription error for this recording, if any. */
    val error: String = "",
    /** Who transcribes THIS one: "phone", "cloud", or "" = whatever the settings say. */
    val via: String = "",
    /** True once the user typed a title (or imported a named file); until then the title is automatic. */
    val named: Boolean = false,
    /**
     * How many times the phone has begun to write the main points of this recording. Counted
     * before the attempt, never after: a summary that ends by killing the application would
     * otherwise be started again for ever. Past [MAX_SUMMARY_TRIES] the recording is left alone.
     */
    val summaryTries: Int = 0,
    /** Asked for by hand from the recording's menu: summarised even though it predates the option. */
    val summaryAsked: Boolean = false,
    /**
     * The language picked for THIS recording from its menu: "" = the setting's, "auto" = found by
     * listening, else a language code.
     */
    val language: String = "",
    /** The person kept [language] after being told the recording sounds like another: not asked again. */
    val languageSure: Boolean = false,
    /** The language heard when it plainly is not the one picked for this recording: a question waits. */
    val doubt: String = "",
    /** The language the transcript is written in, once it is. */
    val spoken: String = "",
    /** [spoken] was found by listening to the recording (rather than taken as chosen). */
    val heard: Boolean = false,
    /** The setting's language, when the recording plainly spoke another and was transcribed in that one. */
    val overruled: String = "",
    /** Audio container extension on disk ("m4a" for mic recordings, original extension for imports). */
    val ext: String = "m4a"
) {
    /** The date and time, shown small under the title. */
    val whenLabel: String get() = defaultTitle(createdAt)
    /** The date line's prefix — nothing while the title itself is still the date. */
    val whenPrefix: String get() = if (title.trim() == whenLabel) "" else "$whenLabel · "
    /** The effective transcriber, given the settings' default. */
    fun mode(default: String): String = via.ifBlank { default }
    /** Server-side stem: date and time, then the title, safe for any file system. */
    val base: String get() {
        val d = Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm"))
        // Only a title typed by hand (or an imported file's name) goes into the file name: automatic ones change when the transcript arrives.
        val t = title.trim().replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ").replace(Regex("\\s+"), " ").trim().take(60)
        return when {
            named && t.isNotEmpty() -> "${d}_$t"
            kind.isNotBlank() -> "${d}_$kind"
            else -> "${d}_${id.take(4)}"
        }
    }
    val status: String get() = when { transcribed -> "transcribed"; cleaned -> "cleaned"; uploaded -> "uploaded"; else -> "phone" }

    /** What the transcription is told before listening: the language chosen ("" = none), and whether it is the standing setting's. */
    fun chosenLanguage(setting: String): Pair<String, Boolean> = when (language) {
        "auto" -> "" to false
        "" -> setting to setting.isNotBlank()
        else -> language to false
    }

    companion object {
        /** Two goes at the summary, then never again unless it is asked for by hand. */
        const val MAX_SUMMARY_TRIES = 2
        val KNOWN_AUDIO_EXTS = setOf("m4a", "mp3", "ogg", "opus", "wav", "flac", "aac", "amr", "3gp", "mp4", "webm")

        fun defaultTitle(createdAt: Long): String =
            Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")).lowercase()

        /** Safe file name stem for an exported copy of [title]. */
        fun safeFileName(title: String, fallback: String = "recording"): String =
            title.trim().replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ").replace(Regex("\\s+"), " ").trim().take(80).ifBlank { fallback }

        /** The transcript's first words as a title (about 40 characters, cut at a word), or null when there is nothing usable. */
        fun titleFrom(transcript: String): String? {
            val text = transcript.trim().replace(Regex("\\s+"), " ")
            if (text.isEmpty() || text.startsWith("(")) return null
            if (text.length <= 44) return text.trimEnd('.', ',', ';', ':', '!', '?', ' ')
            val cut = text.take(44)
            val atWord = cut.lastIndexOf(' ').takeIf { it > 20 } ?: 44
            return cut.take(atWord).trimEnd('.', ',', ';', ':', '!', '?', ' ', '-', '—') + "…"
        }
    }
}

class Store(context: Context) {
    val dir: File = File(context.filesDir, "recordings").apply { mkdirs() }
    private val index = File(context.filesDir, "recordings.json")
    private val _recordings = MutableStateFlow(load().map { r ->
        if (!r.named && r.transcribed && r.title == Recording.defaultTitle(r.createdAt)) r.copy(title = Recording.titleFrom(File(dir, "${r.id}.txt").takeIf { it.exists() }?.readText() ?: "") ?: r.title) else r
    })
    /** Newest first. */
    val recordings: StateFlow<List<Recording>> = _recordings
    var onChange: (() -> Unit)? = null

    private fun load(): List<Recording> = runCatching {
        val arr = JSONArray(index.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Recording(o.getString("id"), o.optString("title"), o.getLong("createdAt"), o.optLong("durationMs"), o.optString("kind", ""),
                o.optBoolean("uploaded"), o.optBoolean("cleaned"), o.optBoolean("transcribed"), o.optString("error"), o.optString("via"),
                // older entries: a title that is not the date was typed by hand
                o.optBoolean("named", o.optString("title").let { it.isNotBlank() && it != Recording.defaultTitle(o.getLong("createdAt")) }),
                o.optInt("summaryTries"), o.optBoolean("summaryAsked"),
                o.optString("language"), o.optBoolean("languageSure"), o.optString("doubt"),
                o.optString("spoken"), o.optBoolean("heard"), o.optString("overruled"),
                o.optString("ext", "m4a").ifBlank { "m4a" })
        }.sortedByDescending { it.createdAt }
    }.getOrDefault(emptyList())

    @Synchronized private fun save(list: List<Recording>) {
        val arr = JSONArray()
        list.forEach { r ->
            val o = JSONObject().put("id", r.id).put("title", r.title).put("createdAt", r.createdAt).put("durationMs", r.durationMs)
                .put("uploaded", r.uploaded).put("cleaned", r.cleaned).put("transcribed", r.transcribed).put("error", r.error).put("via", r.via).put("named", r.named)
                .put("summaryTries", r.summaryTries).put("summaryAsked", r.summaryAsked)
                .put("language", r.language).put("languageSure", r.languageSure).put("doubt", r.doubt)
                .put("spoken", r.spoken).put("heard", r.heard).put("overruled", r.overruled)
            if (r.kind.isNotBlank()) o.put("kind", r.kind)
            if (r.ext != "m4a") o.put("ext", r.ext)
            arr.put(o)
        }
        val tmp = File(index.parentFile, "recordings.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(index)) { index.writeText(arr.toString()); tmp.delete() }
        _recordings.value = list.sortedByDescending { it.createdAt }
        onChange?.invoke()
    }

    fun get(id: String): Recording? = _recordings.value.firstOrNull { it.id == id }
    fun audio(r: Recording): File = File(dir, "${r.id}.${r.ext}")
    fun cleanAudio(r: Recording): File = listOf("m4a", "mp3").map { File(dir, "${r.id}.clean.$it") }.firstOrNull { it.exists() } ?: File(dir, "${r.id}.clean.mp3")
    fun cleanTarget(r: Recording, ext: String): File = File(dir, "${r.id}.clean.$ext")
    fun segmentsFile(r: Recording): File = File(dir, "${r.id}.segments.json")
    fun writeSegments(r: Recording, segments: List<com.freedomfighter.readers.speech.whisper.Segment>, language: String) {
        val arr = JSONArray(); segments.forEach { arr.put(JSONObject().put("start", it.startMs / 1000.0).put("end", it.endMs / 1000.0).put("text", it.text)) }
        segmentsFile(r).writeText(JSONObject().put("language", language).put("segments", arr).toString())
    }
    /** What plays: the cleaned copy when it is here, else the original. */
    fun playable(r: Recording): File = cleanAudio(r).takeIf { r.cleaned && it.exists() } ?: audio(r)
    fun transcriptFile(r: Recording): File = File(dir, "${r.id}.txt")
    fun transcript(r: Recording): String = transcriptFile(r).takeIf { it.exists() }?.readText() ?: ""
    /** The summary lives beside the transcript; its presence is the only record that it exists. */
    fun summaryFile(r: Recording): File = File(dir, "${r.id}.resume.txt")
    fun summary(r: Recording): String = summaryFile(r).takeIf { it.exists() }?.readText() ?: ""
    fun setSummary(r: Recording, text: String) { summaryFile(r).writeText(text) }

    /** The text to share or export as `.txt`: main points at the head when written, then the transcript. */
    fun exportText(r: Recording, summaryHeading: String): String {
        val tr = transcript(r).trim()
        val pts = summary(r).trim()
        if (pts.isEmpty()) return tr
        return summaryHeading.uppercase() + "\n" + pts + "\n\n\n" + tr
    }

    /** Count the attempt before making it, so a summary that kills the application still counts. */
    fun countSummaryTry(r: Recording) = update(r.id) { it.copy(summaryTries = it.summaryTries + 1) }
    /** Ask for the points by name: on a recording that used up its goes, or one older than the option. */
    fun retrySummary(r: Recording) = update(r.id) { it.copy(summaryTries = 0, summaryAsked = true) }

    fun add(r: Recording) = save(_recordings.value.filterNot { it.id == r.id } + r)
    fun update(r: Recording) = save(_recordings.value.map { if (it.id == r.id) r else it })
    fun update(id: String, f: (Recording) -> Recording) { get(id)?.let { update(f(it)) } }
    fun delete(id: String) {
        get(id)?.let { r -> audio(r).delete(); cleanTarget(r, "m4a").delete(); cleanTarget(r, "mp3").delete(); transcriptFile(r).delete(); segmentsFile(r).delete(); summaryFile(r).delete() }
        save(_recordings.value.filterNot { it.id == id })
    }
    /** Save the transcript; an automatic title becomes its first words. */
    fun setTranscript(r: Recording, text: String) {
        transcriptFile(r).writeText(text)
        val auto = if (r.named) r.title else Recording.titleFrom(text) ?: Recording.defaultTitle(r.createdAt)
        update(r.copy(transcribed = true, error = "", title = auto))
    }

    /** Clear an existing transcript (and its summary) so the phone transcribes this recording again in [language]. */
    fun prepareTranscribe(r: Recording, language: String) {
        transcriptFile(r).delete()
        segmentsFile(r).delete()
        summaryFile(r).delete()
        val title = if (r.named) r.title else Recording.defaultTitle(r.createdAt)
        update(r.copy(
            title = title,
            transcribed = false,
            error = "",
            doubt = "",
            languageSure = false,
            language = language.ifBlank { "auto" },
            spoken = "",
            heard = false,
            overruled = "",
            summaryTries = 0
        ))
    }

    /** A title typed by hand; blank goes back to automatic. */
    fun rename(r: Recording, title: String): Recording {
        val t = title.trim()
        val new = if (t.isEmpty()) r.copy(named = false, title = Recording.titleFrom(transcript(r)) ?: Recording.defaultTitle(r.createdAt)) else r.copy(named = true, title = t)
        update(new); return new
    }

    /**
     * Copy an external audio file into `files/recordings/` so it can be played, cleaned,
     * transcribed, summarised and synced like any microphone recording. Call off the main thread.
     */
    fun importAudio(context: Context, uri: Uri): Recording? {
        val cr = context.contentResolver
        val rawName = runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: ""
        val mime = cr.getType(uri) ?: ""
        val rawExt = rawName.substringAfterLast('.', "").lowercase()
        val mimeExt = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.lowercase().orEmpty()
        val ext = when {
            rawExt in Recording.KNOWN_AUDIO_EXTS -> rawExt
            mimeExt in Recording.KNOWN_AUDIO_EXTS -> mimeExt
            mime == "audio/mpeg" -> "mp3"
            mime == "audio/ogg" || mime == "application/ogg" -> "ogg"
            mime == "audio/wav" || mime == "audio/x-wav" -> "wav"
            mime == "audio/flac" || mime == "audio/x-flac" -> "flac"
            else -> "m4a"
        }
        val id = UUID.randomUUID().toString()
        val target = File(dir, "$id.$ext")
        val copied = runCatching {
            cr.openInputStream(uri)!!.use { input -> target.outputStream().use { out -> input.copyTo(out, 256 * 1024) } }
        }.isSuccess
        if (!copied || !target.exists() || target.length() == 0L) {
            target.delete()
            return null
        }
        val duration = measureDurationMs(target)
        if (duration <= 0L) {
            target.delete()
            return null
        }
        val now = System.currentTimeMillis()
        val stem = rawName.substringBeforeLast('.').ifBlank { rawName }.trim()
        val hasTitle = stem.isNotBlank() && !stem.equals("audio", ignoreCase = true)
        val rec = Recording(
            id = id,
            title = if (hasTitle) stem else Recording.defaultTitle(now),
            createdAt = now,
            durationMs = duration,
            named = hasTitle,
            ext = ext
        )
        add(rec)
        return rec
    }

    private fun measureDurationMs(file: File): Long {
        val fromMeta = runCatching {
            MediaMetadataRetriever().use { m ->
                m.setDataSource(file.absolutePath)
                m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            }
        }.getOrNull() ?: 0L
        if (fromMeta > 0L) return fromMeta
        return runCatching {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(file.absolutePath)
                var dur = 0L
                for (i in 0 until ex.trackCount) {
                    val fmt = ex.getTrackFormat(i)
                    if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true && fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        dur = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                        break
                    }
                }
                dur
            } finally {
                ex.release()
            }
        }.getOrDefault(0L)
    }
}
