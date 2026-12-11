package com.freedomfighter.readersrecorder

import android.app.Application
import com.freedomfighter.readersrecorder.data.CredentialsShare
import com.freedomfighter.readersrecorder.data.ExportCopy
import com.freedomfighter.readersrecorder.data.InstalledModels
import com.freedomfighter.readersrecorder.data.Prefs
import com.freedomfighter.readersrecorder.data.Store
import com.freedomfighter.readersrecorder.provider.StateProvider
import com.freedomfighter.readersrecorder.sync.Sync
import com.freedomfighter.readersrecorder.widget.ListenWidgets
import com.freedomfighter.readersrecorder.widget.RecordWidgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Date

class App : Application() {
    // lazy: the provider and the widget can run before Application.onCreate
    val prefs: Prefs by lazy { Prefs(this) }
    val store: Store by lazy { Store(this).also { s -> s.onChange = { RecordWidgets.refresh(this); ListenWidgets.refresh(this); StateProvider.notify(this) } } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncLock = Mutex()
    /** One line for the status row: "syncing…", "synced 21:03", or the error. */
    val status = MutableStateFlow("")
    /** Empty, or why the transcription model could not be fetched. */
    val whisperError = MutableStateFlow("")
    /** Empty, or why the model that writes the main points could not be fetched. */
    val modelError = MutableStateFlow("")
    val syncing = MutableStateFlow(false)

    override fun onCreate() {
        super.onCreate(); prefs; store
        CredentialsShare.cleanUp(this)   // a leftover export holds the password
        ExportCopy.cleanUp(this)
        Thread { runCatching { InstalledModels.cleanupRetired(this) } }.start()
    }

    /** Fetch the transcription model in the foreground processing service. */
    fun fetchWhisperModel() {
        if (com.freedomfighter.readers.speech.whisper.Models.downloading.value >= 0) return
        ProcessService.fetchWhisper(this)
    }

    /** Fetch the model that writes the main points, then turn the setting on. */
    fun fetchSummaryModel() {
        if (com.freedomfighter.readers.speech.summary.SummaryModel.downloading.value >= 0) return
        ProcessService.fetchModel(this)
    }

    /** Upload what is new, fetch transcripts and cleaned audio that have appeared. */
    fun sync() {
        val s = prefs.settings.value
        if (!s.configured) { status.value = ""; return }
        scope.launch {
            if (syncLock.isLocked) return@launch
            syncLock.withLock {
                syncing.value = true; status.value = getString(R.string.syncing)
                status.value = try {
                    val r = Sync.run(this@App, store, s)
                    getString(R.string.synced_at, android.text.format.DateFormat.getTimeFormat(this@App).format(Date())) + listOf(r.uploaded to "↑", r.transcripts to "✎", r.cleaned to "♪").filter { it.first > 0 }.joinToString("") { " ${it.first}${it.second}" }
                } catch (e: Exception) { Errors.describe(this@App, e, R.string.error_sync) }
                syncing.value = false
            }
        }
    }
}
