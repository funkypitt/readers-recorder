package com.freedomfighter.readersrecorder.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.freedomfighter.readers.speech.share.Download
import com.freedomfighter.readers.speech.share.ModelFiles
import com.freedomfighter.readers.speech.summary.SummaryModel
import com.freedomfighter.readers.speech.whisper.Models
import java.io.File

/**
 * The local AI models this app uses: one transcription model (Whisper large-v3-turbo, 574 MB)
 * and one optional summary model (Qwen 2.5 3B, 2105 MB). Models may live in this app's storage
 * or be read from a sibling Reader's app signed with the same key without copying them.
 */
object InstalledModels {
    val WHISPER = Models.HIGH
    private const val WHISPER_MIN_BYTES = 500_000_000L
    private const val WHISPER_NEEDED_BYTES = 620_000_000L
    private const val SUMMARY_MIN_BYTES = 1_500_000_000L

    fun ownWhisperFile(ctx: Context): File = Models.file(ctx, WHISPER)
    fun hasOwnWhisper(ctx: Context): Boolean = ownWhisperFile(ctx).let { it.isFile && it.length() >= WHISPER_MIN_BYTES }
    fun whisperAvailable(ctx: Context): Boolean = ModelFiles.available(ctx, WHISPER.file, WHISPER_MIN_BYTES)
    fun whisperSharedFrom(ctx: Context): String? = ModelFiles.holder(ctx, WHISPER.file, WHISPER_MIN_BYTES)?.takeIf { it != ctx.packageName }
    fun whisperPartBytes(ctx: Context): Long = Download.partBytes(ownWhisperFile(ctx))
    fun whisperPartPercent(ctx: Context): Int = (whisperPartBytes(ctx) * 100 / (WHISPER.mb * 1_000_000L)).toInt().coerceIn(0, 99)

    fun checkWhisperSpace(ctx: Context) {
        val have = whisperPartBytes(ctx)
        if (Models.dir(ctx).usableSpace < WHISPER_NEEDED_BYTES - have)
            throw IllegalStateException("not enough space: ${(WHISPER_NEEDED_BYTES - have) / 1_000_000} MB needed")
    }

    fun ownSummaryFile(ctx: Context): File = SummaryModel.file(ctx)
    fun hasOwnSummary(ctx: Context): Boolean = ownSummaryFile(ctx).let { it.isFile && it.length() >= SUMMARY_MIN_BYTES }
    fun summaryAvailable(ctx: Context): Boolean = SummaryModel.isDownloaded(ctx)
    fun summarySharedFrom(ctx: Context): String? = SummaryModel.sharedFrom(ctx)
    fun summaryPartBytes(ctx: Context): Long = Download.partBytes(ownSummaryFile(ctx))
    fun summaryPartPercent(ctx: Context): Int = SummaryModel.partPercent(ctx)

    fun ownWhisperMb(ctx: Context): Int = ((ownWhisperFile(ctx).takeIf { it.isFile }?.length() ?: 0L) + whisperPartBytes(ctx)).let { (it / 1_000_000L).toInt() }
    fun ownSummaryMb(ctx: Context): Int = ((ownSummaryFile(ctx).takeIf { it.isFile }?.length() ?: 0L) + summaryPartBytes(ctx)).let { (it / 1_000_000L).toInt() }
    fun ownTotalMb(ctx: Context): Int = ownWhisperMb(ctx) + ownSummaryMb(ctx)

    /** Delete our own copy (and any partial download) of the transcription model. */
    fun removeWhisper(ctx: Context): Boolean {
        val f = ownWhisperFile(ctx)
        val p = File(f.parentFile, f.name + ".part")
        val a = f.delete()
        val b = p.delete()
        ModelFiles.refresh()
        return a || b
    }

    /** Delete our own copy (and any partial download) of the summary model. */
    fun removeSummary(ctx: Context): Boolean {
        val f = ownSummaryFile(ctx)
        val p = File(f.parentFile, f.name + ".part")
        val a = SummaryModel.remove(ctx)
        val b = p.delete()
        ModelFiles.refresh()
        return a || b
    }

    /** Remove retired Whisper models (such as the old `small` model) from this app's storage. */
    fun cleanupRetired(ctx: Context) {
        val keep = setOf(WHISPER.file, WHISPER.file + ".part")
        Models.dir(ctx).listFiles()?.forEach { f ->
            if ((f.name.endsWith(".bin") || f.name.endsWith(".bin.part")) && f.name !in keep) f.delete()
        }
        ModelFiles.refresh()
    }

    /** Import a user-picked local Whisper large-v3-turbo (.bin) or Qwen 2.5 3B (.gguf) file. */
    fun importLocalModel(ctx: Context, uri: Uri): String? {
        val allowed = setOf(WHISPER.file, SummaryModel.FILE)
        val allSlots = listOf(Models.NORMAL.file, Models.HIGH.file, SummaryModel.FILE, "gemma-3-4b-it-Q4_K_M.gguf")
        val preExisting = allSlots.filter { ModelFiles.own(ctx, it).isFile }.toSet()
        val hint = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        val slot = ModelFiles.importLocalUri(ctx, uri, hint) ?: return null
        if (slot !in allowed) {
            if (slot !in preExisting) {
                ModelFiles.own(ctx, slot).delete()
                ModelFiles.refresh()
            }
            return null
        }
        return slot
    }

    /** Human-readable name of a sibling Reader's package holding a shared model. */
    fun siblingName(ctx: Context, pkg: String): String = ModelFiles.siblingDisplayName(ctx, pkg)
}
