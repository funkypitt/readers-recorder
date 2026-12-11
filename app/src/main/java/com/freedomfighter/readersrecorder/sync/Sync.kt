package com.freedomfighter.readersrecorder.sync

import android.content.Context
import com.freedomfighter.readersrecorder.BuildConfig
import com.freedomfighter.readersrecorder.Errors
import com.freedomfighter.readersrecorder.R
import com.freedomfighter.readersrecorder.data.Recording
import com.freedomfighter.readersrecorder.data.Settings
import com.freedomfighter.readersrecorder.data.Store
import com.freedomfighter.readersrecorder.data.encodeSegment
import org.json.JSONObject

/**
 * The phone's side of the pipeline. Up: every finished recording goes to the WebDAV
 * folder as `<base>.m4a` with a `<base>.json` beside it (title, kind, language, duration).
 * Down: when the workstation's worker has left `<base>.txt` (the transcript) and
 * `<base>_nettoye.mp3` (the cleaned, loudness-normalised audio), they are fetched.
 * Nothing is ever deleted on the server by a sync; deleting a recording is explicit.
 */
object Sync {
    data class Result(val uploaded: Int, val transcripts: Int, val cleaned: Int)

    /** [ctx] puts a failure into the user's words before it is stored on the recording. */
    fun run(ctx: Context, store: Store, s: Settings): Result {
        val dav = WebDav(s.username, s.password)
        val folder = s.folderUrl
        dav.mkcol(folder)
        var up = 0; var tr = 0; var cl = 0
        // ---- up ----
        for (r in store.recordings.value.filter { !it.uploaded && it.durationMs > 0 }) {
            val f = store.audio(r)
            if (!f.exists()) continue
            try {
                dav.putFile(folder + encodeSegment("${r.base}.${r.ext}"), f, mimeForExt(r.ext))
                dav.put(folder + encodeSegment(r.base + ".json"), meta(r, s).toString(2))
                // Transcribed here already: send the text along, so the workstation leaves this one alone.
                if (r.transcribed) dav.put(folder + encodeSegment(r.base + ".txt"), store.transcript(r))
                putPhoneClean(dav, folder, store, r)
                putPhoneSummary(dav, folder, store, r)
                store.update(r.copy(uploaded = true, error = "")); up++
            } catch (e: Exception) { store.update(r.copy(error = Errors.describe(ctx, e, R.string.error_upload))) }
        }
        // ---- the export catches up ----
        // A recording is usually uploaded before the phone has finished transcribing and cleaning it,
        // so what came later is sent on a following sync. The server listing decides, which keeps this
        // stateless: whatever is missing up there and ready down here goes up.
        val late = store.recordings.value.filter { it.uploaded && (it.transcribed || it.cleaned) }
        if (late.isNotEmpty()) {
            val names = runCatching { dav.list(folder).map { it.name }.toSet() }.getOrNull() ?: emptySet()
            for (r in late) runCatching {
                if (r.transcribed && r.base + ".txt" !in names) dav.put(folder + encodeSegment(r.base + ".txt"), store.transcript(r))
                if (r.base + "_nettoye.m4a" !in names) putPhoneClean(dav, folder, store, r)
                // The points the phone wrote itself land well after the transcript, hence here.
                if (r.base + ".resume.txt" !in names) putPhoneSummary(dav, folder, store, r)
            }
        }
        // ---- down ----
        // Only the private build expects anything back: the workstation's transcript, cleaned audio
        // and summary. The public build's folder is an export and nothing is ever fetched from it.
        // A summary is written after the transcript, and can appear long after it: a recording
        // stays on the list until its points are here, otherwise they would never be fetched.
        val waiting = if (!BuildConfig.PRIVATE) emptyList() else
            store.recordings.value.filter {
                it.mode(s.processing) == "cloud" && it.uploaded &&
                    (!it.transcribed || (s.fetchCleaned && !it.cleaned) || !store.summaryFile(it).exists())
            }
        if (waiting.isNotEmpty()) {
            val names = dav.list(folder).map { it.name }.toSet()
            for (r in waiting) {
                try {
                    if (!r.transcribed && r.base + ".txt" in names) {
                        store.setTranscript(r, dav.get(folder + encodeSegment(r.base + ".txt"))); tr++
                        // The language the computer heard, said on the recording's page as the phone's own is.
                        if (r.base + ".segments.json" in names) runCatching {
                            val o = org.json.JSONObject(dav.get(folder + encodeSegment(r.base + ".segments.json")))
                            val spoken = o.optString("language")
                            if (spoken.isNotBlank()) store.update(r.id) { it.copy(spoken = spoken, heard = o.optBoolean("heard", true), overruled = o.optString("language_setting")) }
                        }
                    }
                    if (!store.summaryFile(r).exists() && r.base + ".resume.txt" in names) {
                        store.setSummary(r, dav.get(folder + encodeSegment(r.base + ".resume.txt")))
                    }
                    if (s.fetchCleaned && !r.cleaned && r.base + "_nettoye.mp3" in names) {
                        if (dav.download(folder + encodeSegment(r.base + "_nettoye.mp3"), store.cleanTarget(r, "mp3"))) { store.update(r.id) { it.copy(cleaned = true) }; cl++ }
                    }
                    if (!r.transcribed && r.base + ".error.txt" in names) {
                        // The worker's own words, which this app cannot translate: said to come from the computer.
                        val why = dav.get(folder + encodeSegment(r.base + ".error.txt")).lines().firstOrNull()?.trim()?.take(120)
                        store.update(r.id) { it.copy(error = if (why.isNullOrBlank()) ctx.getString(R.string.error_worker) else ctx.getString(R.string.error_worker_says, why)) }
                    }
                } catch (e: Exception) { store.update(r.id) { it.copy(error = Errors.describe(ctx, e, R.string.error_sync)) } }
            }
        }
        return Result(up, tr, cl)
    }

    /** The listening copy the phone itself made, beside the original as `<base>_nettoye.m4a`. */
    private fun putPhoneClean(dav: WebDav, folder: String, store: Store, r: Recording) {
        val clean = store.cleanTarget(r, "m4a")
        if (clean.exists()) dav.putFile(folder + encodeSegment(r.base + "_nettoye.m4a"), clean, "audio/mp4")
    }

    /**
     * The main points the phone wrote, beside the transcript. Only ever the phone's own work:
     * a recording the workstation handles is never summarised here, so this can never overwrite
     * the far better summary the computer writes under the same name.
     */
    private fun putPhoneSummary(dav: WebDav, folder: String, store: Store, r: Recording) {
        if (store.summaryFile(r).exists()) dav.put(folder + encodeSegment(r.base + ".resume.txt"), store.summary(r))
    }

    private fun mimeForExt(ext: String): String = when (ext.lowercase()) {
        "mp3" -> "audio/mpeg"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "aac" -> "audio/aac"
        "webm" -> "audio/webm"
        else -> "audio/mp4"
    }

    fun meta(r: Recording, s: Settings): JSONObject = JSONObject()
        .put("title", r.title).put("createdAt", r.createdAt).put("durationMs", r.durationMs)
        .apply { if (r.kind.isNotBlank()) put("kind", r.kind) }
        // "" = the computer finds the language by listening, as the phone does.
        .put("language", r.chosenLanguage(s.language).first).put("app", "readers-recorder")

    /** Remove the recording's files from the server (best effort). */
    fun deleteRemote(r: Recording, s: Settings) {
        if (!s.configured) return
        val dav = WebDav(s.username, s.password)
        for (suffix in (setOf(".${r.ext}", ".m4a", ".json", ".txt", "_nettoye.m4a", "_nettoye.mp3", "_nettoyage.json", ".segments.json", ".resume.txt", ".error.txt")))
            runCatching { dav.delete(s.folderUrl + encodeSegment(r.base + suffix)) }
    }

    /** Remove only the remote transcript and summary before a re-transcription, so the catch-up uploads the new text. */
    fun deleteRemoteTranscript(r: Recording, s: Settings) {
        if (!s.configured || !r.uploaded) return
        val dav = WebDav(s.username, s.password)
        for (suffix in listOf(".txt", ".resume.txt", ".segments.json", ".error.txt"))
            runCatching { dav.delete(s.folderUrl + encodeSegment(r.base + suffix)) }
    }

    /** After a rename the server files must follow the new base. */
    fun renameRemote(old: Recording, new: Recording, s: Settings) {
        if (!s.configured || old.base == new.base || !old.uploaded) return
        val dav = WebDav(s.username, s.password)
        for (suffix in (setOf(".${old.ext}", ".m4a", ".json", ".txt", "_nettoye.m4a", "_nettoye.mp3", "_nettoyage.json", ".segments.json", ".resume.txt")))
            runCatching { dav.move(s.folderUrl + encodeSegment(old.base + suffix), s.folderUrl + encodeSegment(new.base + suffix)) }
    }
}
