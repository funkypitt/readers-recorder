package com.freedomfighter.readersrecorder.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Save-then-share helper for exported audio copies and `.txt` transcripts: writes to the
 * document chosen by the user (`ACTION_CREATE_DOCUMENT`) and keeps a temporary copy in
 * `cache/exports` so the app can immediately offer Android's share sheet.
 */
object ExportCopy {
    private fun dir(context: Context) = File(context.cacheDir, "exports")

    fun cleanUp(context: Context) { dir(context).listFiles()?.forEach { it.delete() } }

    fun saveText(context: Context, uri: Uri, name: String, text: String): Boolean {
        cleanUp(context)
        val ok = runCatching {
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        }.isSuccess
        if (ok) File(dir(context).apply { mkdirs() }, name).writeText(text)
        return ok
    }

    fun saveFile(context: Context, uri: Uri, name: String, source: File): Boolean {
        cleanUp(context)
        if (!source.exists()) return false
        val ok = runCatching {
            source.inputStream().use { input ->
                context.contentResolver.openOutputStream(uri)!!.use { out -> input.copyTo(out, 256 * 1024) }
            }
        }.isSuccess
        if (ok) runCatching { source.copyTo(File(dir(context).apply { mkdirs() }, name), overwrite = true) }
        return ok
    }

    fun share(context: Context, name: String, mime: String, chooserTitle: String) {
        val file = File(dir(context), name)
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(name, uri)
        runCatching {
            context.startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }
}
