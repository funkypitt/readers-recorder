package com.freedomfighter.readersrecorder

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.freedomfighter.readersrecorder.ui.DetailScreen
import com.freedomfighter.readersrecorder.ui.ListScreen
import com.freedomfighter.readersrecorder.ui.LocalColors
import com.freedomfighter.readersrecorder.ui.ModelsScreen
import com.freedomfighter.readersrecorder.ui.Nav
import com.freedomfighter.readersrecorder.ui.ReaderTheme
import com.freedomfighter.readersrecorder.ui.RecordScreen
import com.freedomfighter.readersrecorder.ui.Screen
import com.freedomfighter.readersrecorder.ui.SettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val nav = Nav()
    var notice by mutableStateOf("")
    /** Set once the microphone is granted, so a tap that asked for it can go on. */
    private var pendingStart: String? = null
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { g ->
        val via = pendingStart
        if (g[Manifest.permission.RECORD_AUDIO] == true && via != null) { pendingStart = null; RecordService.start(this, via); nav.push(Screen.Record) }
    }

    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) importUris(uris)
    }

    fun micGranted() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** The frequent action: start recording now, asking for the microphone only the first time. */
    fun record(via: String = "") {
        notice = ""
        if (micGranted()) { RecordService.start(this, via); nav.push(Screen.Record) }
        else { pendingStart = via; askPermissions() }
    }

    /** Pick one or more audio files from the phone to transcribe them here. */
    fun pickAudioFiles() {
        notice = ""
        runCatching { pickAudio.launch(arrayOf("audio/*")) }
    }

    private fun importUris(uris: List<Uri>) {
        val app = application as App
        lifecycleScope.launch {
            val imported = withContext(Dispatchers.IO) { uris.mapNotNull { app.store.importAudio(this@MainActivity, it) } }
            if (imported.isEmpty()) {
                notice = getString(R.string.import_failed)
            } else {
                notice = ""
                ProcessService.kick(this@MainActivity)
                app.sync()
                if (imported.size == 1) {
                    nav.home()
                    nav.push(Screen.Detail(imported[0].id))
                }
            }
        }
    }

    private fun askPermissions() {
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) askMic.launch(wanted.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val app = application as App
        askPermissions()
        handle(intent)
        setContent {
            val settings by app.prefs.settings.collectAsState()
            ReaderTheme(settings) {
                Bars()
                when (val s = nav.current) {
                    Screen.List -> ListScreen(nav, app, this)
                    Screen.Record -> RecordScreen(nav, app)
                    is Screen.Detail -> DetailScreen(nav, app, this, s.id)
                    is Screen.Settings -> SettingsScreen(nav, app, s.setup)
                    Screen.Models -> ModelsScreen(nav, app)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handle(intent) }

    override fun onResume() {
        super.onResume()
        (application as App).sync()
        ProcessService.kick(this)
        // Opened while recording (from the notification or the widget): straight to the recording page.
        if (RecordService.Live.recording && nav.current == Screen.List) nav.push(Screen.Record)
    }

    // content://…/recordings/<id> opens that recording; /record starts one; ACTION_SEND audio imports it.
    private fun handle(intent: Intent?) {
        intent ?: return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("audio/") == true) {
            val uri = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
            intent.action = null
            if (uri != null) importUris(listOf(uri))
            return
        }
        val data = intent.data ?: return
        if (intent.action == Intent.ACTION_VIEW) {
            if (data.authority == "com.freedomfighter.readersrecorder") {
                val app = application as App
                val id = data.lastPathSegment
                nav.home()
                if (id == "record") record() else if (id != null && app.store.get(id) != null) nav.push(Screen.Detail(id))
            } else {
                importUris(listOf(data))
            }
            intent.action = null
        }
    }

    @Composable
    private fun Bars() {
        val view = LocalView.current
        val colors = LocalColors.current
        LaunchedEffect(colors.isDark) {
            val c = WindowInsetsControllerCompat(window, view)
            c.isAppearanceLightStatusBars = !colors.isDark
            c.isAppearanceLightNavigationBars = !colors.isDark
        }
    }
}
