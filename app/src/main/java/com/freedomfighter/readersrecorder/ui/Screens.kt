package com.freedomfighter.readersrecorder.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.freedomfighter.readers.speech.summary.SummaryModel
import com.freedomfighter.readers.speech.whisper.Models
import com.freedomfighter.readersrecorder.App
import com.freedomfighter.readersrecorder.BuildConfig
import com.freedomfighter.readersrecorder.MainActivity
import com.freedomfighter.readersrecorder.PlayerService
import com.freedomfighter.readersrecorder.ProcessService
import com.freedomfighter.readersrecorder.R
import com.freedomfighter.readersrecorder.RecordService
import com.freedomfighter.readersrecorder.data.Credentials
import com.freedomfighter.readersrecorder.data.CredentialsShare
import com.freedomfighter.readersrecorder.data.ExportCopy
import com.freedomfighter.readersrecorder.data.FontChoice
import com.freedomfighter.readersrecorder.data.InstalledModels
import com.freedomfighter.readersrecorder.data.Palettes
import com.freedomfighter.readersrecorder.data.Prefs
import com.freedomfighter.readersrecorder.data.Recording
import com.freedomfighter.readersrecorder.data.TextSize
import com.freedomfighter.readersrecorder.data.ThemeMode
import com.freedomfighter.readersrecorder.notes.ToNotes
import com.freedomfighter.readersrecorder.sync.Sync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class Screen {
    data object List : Screen()
    data object Record : Screen()
    data class Detail(val id: String) : Screen()
    data class Settings(val setup: Boolean = false) : Screen()
    data object Models : Screen()
}

class Nav {
    val stack = mutableStateListOf<Screen>(Screen.List)
    val current: Screen get() = stack.last()
    fun push(s: Screen) { if (stack.last() != s) stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.size - 1) }
    fun home() { while (stack.size > 1) stack.removeAt(stack.size - 1) }
}

/** Pending export request (audio copy or `.txt` transcript) waiting for `ACTION_CREATE_DOCUMENT`. */
private class PendingSave(val name: String, val mime: String, val text: String? = null, val file: java.io.File? = null)

@Composable
private fun rememberExportSaver(): Pair<(PendingSave) -> Unit, @Composable () -> Unit> {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<PendingSave?>(null) }
    var saved by remember { mutableStateOf<Pair<String, String>?>(null) }
    val createAudio = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/*")) { uri ->
        val p = pending; pending = null
        if (uri != null && p?.file != null && ExportCopy.saveFile(context, uri, p.name, p.file)) {
            saved = p.name to p.mime
        }
    }
    val createText = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val p = pending; pending = null
        if (uri != null && p?.text != null && ExportCopy.saveText(context, uri, p.name, p.text)) {
            saved = p.name to p.mime
        }
    }
    val launch: (PendingSave) -> Unit = { req ->
        pending = req
        runCatching {
            if (req.text != null) createText.launch(req.name) else createAudio.launch(req.name)
        }
    }
    val sheet: @Composable () -> Unit = {
        saved?.let { (name, mime) ->
            val shareTitle = stringResource(R.string.share_export)
            TextMenu(stringResource(R.string.export_saved, name), listOf(
                MenuItem(shareTitle) { ExportCopy.share(context, name, mime, shareTitle) }
            ), onDismiss = { saved = null })
        }
    }
    return launch to sheet
}

/** The name of a theme, as the settings row and the menu show it. */
@Composable
fun themeName(m: ThemeMode): String = stringResource(when (m) {
    ThemeMode.DARK -> R.string.theme_dark; ThemeMode.LIGHT -> R.string.theme_light; ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LAVANDE -> R.string.theme_lavande; ThemeMode.SAUGE -> R.string.theme_sauge; ThemeMode.NORDIQUE -> R.string.theme_nordique
    ThemeMode.TERRACOTTA -> R.string.theme_terracotta; ThemeMode.COQUETTE -> R.string.theme_coquette; ThemeMode.MILITANTE -> R.string.theme_militante
    ThemeMode.TORRIDE -> R.string.theme_torride; ThemeMode.NATURE -> R.string.theme_nature
})

@Composable
fun statusLabel(r: Recording, configured: Boolean): String = (when {
    ProcessService.Live.id == r.id -> ProcessService.phaseLabel(LocalContext.current, ProcessService.Live.phase, ProcessService.Live.percent)
    r.error.isNotBlank() -> r.error
    r.transcribed -> stringResource(R.string.status_transcribed)
    r.cleaned -> stringResource(R.string.status_cleaned)
    r.uploaded -> stringResource(R.string.status_uploaded)
    configured -> stringResource(R.string.status_waiting)
    else -> stringResource(R.string.status_phone)
}) + (if (r.via.isNotBlank()) " · " + stringResource(if (r.via == "cloud") R.string.via_short_cloud else R.string.via_short_phone) else "")

/** A hairline, [fraction] of it in the foreground colour. */
@Composable
fun Progress(fraction: Float, modifier: Modifier = Modifier) {
    val colors = LocalColors.current
    Canvas(modifier.fillMaxWidth().height(3.dp)) {
        drawRect(colors.rule, topLeft = Offset(0f, size.height / 3), size = Size(size.width, size.height / 3))
        drawRect(colors.fg, size = Size(size.width * fraction.coerceIn(0f, 1f), size.height))
    }
}

/** Moving dots while playback starts so a tap never looks ignored. */
@Composable
fun waitingLabel(): String {
    val step by produceState(0) { while (true) { delay(400); value = (value + 1) % 3 } }
    return "▶ " + "· ".repeat(step + 1).trim()
}

@Composable
private fun PlayerControl(label: String, modifier: Modifier = Modifier, inverted: Boolean = false, onClick: () -> Unit) {
    val colors = LocalColors.current
    val typo = LocalTypo.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val bg = when {
        inverted -> colors.accent
        colors.tiles && pressed -> colors.press
        colors.tiles -> colors.tile
        else -> Color.Transparent
    }
    Box(
        modifier
            .height(64.dp)
            .tileCard(bg)
            .background(if (inverted) colors.accent else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        T(label, size = typo.title, color = if (inverted) colors.onAccent else colors.fg, align = TextAlign.Center, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------------------------
// The list, and the two ways in at the bottom: ● record | + import
// ---------------------------------------------------------------------------------------------

@Composable
fun ListScreen(nav: Nav, app: App, activity: MainActivity) {
    val context = LocalContext.current
    val typo = LocalTypo.current
    val settings by app.prefs.settings.collectAsState()
    val all by app.store.recordings.collectAsState()
    val status by app.status.collectAsState()
    val live = RecordService.Live
    var menu by remember { mutableStateOf(false) }
    var viaMenu by remember { mutableStateOf(false) }
    var rowMenu by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var choosingLanguageFor by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()
    val (launchSave, exportSheet) = rememberExportSaver()
    val summaryHeading = stringResource(R.string.summary_title)
    BackHandler(enabled = selecting) { selecting = false; selected.clear() }
    fun deleteMany(ids: List<String>) {
        val s = settings
        if (PlayerService.Live.id in ids) PlayerService.stop(context)
        val gone = ids.mapNotNull { app.store.get(it) }
        gone.forEach { app.store.delete(it.id) }
        scope.launch(Dispatchers.IO) { gone.forEach { runCatching { Sync.deleteRemote(it, s) } } }
        selecting = false; selected.clear()
    }
    val recordings = all.filter { it.durationMs > 0 || it.id == live.id }
    Page {
        Column(Modifier.fillMaxSize()) {
            if (selecting) ScreenTitle(stringResource(R.string.selected_n, selected.size), onBack = { selecting = false; selected.clear() })
            else ScreenTitle(stringResource(R.string.app_title), onBack = null, trailing = "⋯", onTrailing = { menu = true })
            LazyColumn(Modifier.weight(1f)) {
                if (recordings.isEmpty()) item { Small(stringResource(R.string.empty), Modifier.padding(horizontal = rowPadH, vertical = 16.dp), maxLines = 4) }
                items(recordings, key = { it.id }) { r ->
                    val isLive = r.id == live.id && live.recording
                    val checked = r.id in selected
                    val interaction = remember { MutableInteractionSource() }
                    Box(Modifier.fillMaxWidth().pressable(
                        interaction = interaction,
                        onClick = {
                            when {
                                isLive -> nav.push(Screen.Record)
                                selecting -> if (checked) selected.remove(r.id) else selected.add(r.id)
                                else -> nav.push(Screen.Detail(r.id))
                            }
                        },
                        onLongPress = { if (!isLive) { if (selecting) { if (!checked) selected.add(r.id) } else rowMenu = r.id } }
                    )) {
                        TextRow(
                            (if (selecting && !isLive) (if (checked) "☑  " else "☐  ") else "") + r.title,
                            inverted = isLive,
                            interaction = interaction,
                            secondary = if (isLive) stringResource(R.string.notif_recording) + " · " + RecordService.clock(live.elapsedMs)
                            else r.whenPrefix + RecordService.clock(r.durationMs) + " · " + statusLabel(r, settings.configured)
                        )
                    }
                }
            }
            if (activity.notice.isNotBlank()) {
                Small(
                    activity.notice,
                    Modifier.padding(horizontal = rowPadH).padding(bottom = 6.dp).noRippleClickable { activity.notice = "" },
                    color = LocalColors.current.fg,
                    maxLines = 2
                )
            } else {
                Small(
                    when {
                        ProcessService.Live.busy ->
                            ProcessService.phaseLabel(LocalContext.current, ProcessService.Live.phase, ProcessService.Live.percent)
                        settings.configured -> status.ifBlank { stringResource(R.string.synced_folder, settings.folder) }
                        else -> stringResource(R.string.local_only_phone)
                    },
                    Modifier.padding(horizontal = rowPadH).padding(bottom = 6.dp).noRippleClickable {
                        if (settings.configured) app.sync() else nav.push(Screen.Settings())
                    },
                    maxLines = 2
                )
            }
            Rule()
            if (live.recording) {
                TextRow("■  " + stringResource(R.string.notif_recording) + " · " + RecordService.clock(live.elapsedMs), inverted = true) {
                    nav.push(Screen.Record)
                }
            } else if (selecting) {
                TextRow(stringResource(R.string.delete_selected, selected.size), inverted = selected.isNotEmpty()) {
                    if (selected.isNotEmpty()) deleteMany(selected.toList())
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    val recInteraction = remember { MutableInteractionSource() }
                    Box(Modifier.weight(1f)) {
                        Side(end = false) {
                            Box(Modifier.fillMaxWidth().pressable(
                                interaction = recInteraction,
                                onClick = { activity.record() },
                                onLongPress = {
                                    if (settings.configured && BuildConfig.PRIVATE) viaMenu = true else activity.record()
                                }
                            )) {
                                TextRow("●  " + stringResource(R.string.record), inverted = true, size = typo.title, interaction = recInteraction)
                            }
                        }
                    }
                    Box(Modifier.width(IntrinsicSize.Max)) {
                        Side(start = false) {
                            TextRow(stringResource(R.string.import_audio), size = typo.title) { activity.pickAudioFiles() }
                        }
                    }
                }
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
        rowMenu?.let { id ->
            val r = all.firstOrNull { it.id == id }
            if (r == null) rowMenu = null else {
                val transcript = app.store.transcript(r)
                val fullText = remember(r.id, transcript) { app.store.exportText(r, summaryHeading) }
                val playable = app.store.playable(r)
                TextMenu(r.title, buildList {
                    add(MenuItem(stringResource(R.string.rename)) { renaming = r.id })
                    add(MenuItem(stringResource(R.string.share_audio)) { shareFile(context, playable, "audio/*", r.title) })
                    add(MenuItem(stringResource(R.string.save_audio)) {
                        val ext = playable.extension.ifBlank { r.ext }
                        launchSave(PendingSave("${Recording.safeFileName(r.title)}.$ext", "audio/*", file = playable))
                    })
                    if (transcript.isNotBlank()) {
                        add(MenuItem(stringResource(R.string.share_transcript)) { shareText(context, fullText, r.title) })
                        add(MenuItem(stringResource(R.string.save_transcript)) {
                            launchSave(PendingSave("${Recording.safeFileName(r.title)}.txt", "text/plain", text = fullText))
                        })
                    }
                    makeNoteItem(context, app, activity, r, transcript)?.let { add(it) }
                    if (r.mode(settings.processing) == "phone" && ProcessService.Live.id != r.id) {
                        add(MenuItem(stringResource(if (r.transcribed) R.string.retranscribe else R.string.transcribe_now)) {
                            choosingLanguageFor = r.id
                        })
                    }
                    add(MenuItem(stringResource(R.string.delete), secondary = if (r.uploaded) stringResource(R.string.delete_hint_server) else null) { deleteMany(listOf(r.id)) })
                    add(MenuItem(stringResource(R.string.select_several)) { selecting = true; selected.clear(); selected.add(r.id) })
                }, onDismiss = { rowMenu = null })
            }
        }
        choosingLanguageFor?.let { id ->
            val r = all.firstOrNull { it.id == id }
            if (r == null) choosingLanguageFor = null else {
                LanguagePickerMenu(settings.language, onPick = { code ->
                    val s = settings
                    app.store.prepareTranscribe(r, code)
                    if (r.uploaded && s.configured) scope.launch(Dispatchers.IO) { Sync.deleteRemoteTranscript(r, s) }
                    choosingLanguageFor = null
                    ProcessService.kick(context)
                }, onDismiss = { choosingLanguageFor = null })
            }
        }
        renaming?.let { id ->
            val r = all.firstOrNull { it.id == id }
            if (r == null) renaming = null else TextPrompt(stringResource(R.string.rename), initial = r.title, onDone = { t ->
                val s = settings
                val new = app.store.rename(r, t)
                scope.launch(Dispatchers.IO) { runCatching { Sync.renameRemote(r, new, s) } }
                renaming = null
            }, onCancel = { renaming = null })
        }
        if (viaMenu) TextMenu(stringResource(R.string.via_title), listOf(
            MenuItem(stringResource(R.string.via_phone), secondary = if (settings.processing == "phone") stringResource(R.string.via_default) else null) { activity.record("phone") },
            MenuItem(stringResource(R.string.via_cloud), secondary = if (settings.processing == "cloud") stringResource(R.string.via_default) else null) { activity.record("cloud") }
        ), onDismiss = { viaMenu = false })
        if (menu) TextMenu(null, buildList {
            add(MenuItem(stringResource(R.string.import_audio_menu)) { activity.pickAudioFiles() })
            if (settings.configured) add(MenuItem(stringResource(R.string.sync_now)) { app.sync() })
        }, onDismiss = { menu = false }, footer = listOf(
            MenuItem(themeName(Palettes.next(settings.theme))) { app.prefs.nextTheme() },
            MenuItem(stringResource(R.string.settings)) { nav.push(Screen.Settings()) }
        ))
        exportSheet()
    }
}

// ---------------------------------------------------------------------------------------------
// Recording: the running time, large; level bar; pause and stop
// ---------------------------------------------------------------------------------------------

@Composable
fun RecordScreen(nav: Nav, app: App) {
    val context = LocalContext.current
    val typo = LocalTypo.current
    val live = RecordService.Live
    val tick = rememberTick()
    BackHandler { nav.pop() }
    LaunchedEffect(live.recording) { if (!live.recording) { delay(300); if (!live.recording) nav.home() } }
    val current = app.store.get(live.id)
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(stringResource(if (live.paused) R.string.notif_paused else R.string.notif_recording), onBack = { nav.pop() })
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                Column(Modifier.fillMaxWidth().padding(horizontal = rowPadH)) {
                    T(RecordService.clock(live.elapsedMs), size = typo.big, align = TextAlign.Start, maxLines = 1)
                    Progress(if (live.paused) 0f else (live.amplitude / 20000f).coerceIn(0f, 1f), Modifier.padding(top = 10.dp, bottom = 18.dp))
                    Small(current?.title ?: "", maxLines = 1)
                }
            }
            Rule()
            Row(Modifier.fillMaxWidth()) {
                Box(Modifier.weight(1f)) { Side(end = false) { TextRow(stringResource(if (live.paused) R.string.resume else R.string.pause)) { tick(); if (live.paused) RecordService.resume(context) else RecordService.pause(context) } } }
                Box(Modifier.weight(1f)) { Side(start = false) { TextRow("■  " + stringResource(R.string.stop), inverted = true) { tick(); RecordService.stop(context); nav.home() } } }
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// One recording: play (−5 s · ▶/❚❚ · +10 s), selectable transcript, retranscribe, save/share
// ---------------------------------------------------------------------------------------------

@Composable
fun DetailScreen(nav: Nav, app: App, activity: MainActivity, id: String) {
    val context = LocalContext.current
    val colors = LocalColors.current
    val typo = LocalTypo.current
    val tick = rememberTick()
    val settings by app.prefs.settings.collectAsState()
    val all by app.store.recordings.collectAsState()
    val r = all.firstOrNull { it.id == id }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var choosingLanguage by remember { mutableStateOf(false) }
    val (launchSave, exportSheet) = rememberExportSaver()
    val summaryHeading = stringResource(R.string.summary_title)
    val pl = PlayerService.Live
    val isThis = pl.id == id
    val playing = isThis && pl.playing
    var tapped by remember(id) { mutableStateOf(false) }
    LaunchedEffect(tapped, playing) { if (tapped) { if (!playing) delay(2000); tapped = false } }
    val waiting = !playing && tapped
    val position = if (isThis) pl.positionMs.toInt() else 0
    val duration = if (isThis && pl.durationMs > 0) pl.durationMs.toInt() else (r?.durationMs ?: 0L).toInt()
    BackHandler { nav.pop() }
    if (r == null) { LaunchedEffect(Unit) { nav.pop() }; return }
    val transcript = remember(r.transcribed, r.spoken, all) { app.store.transcript(r) }
    val points = remember(r.id, transcript, all) { app.store.summary(r) }
    val fullText = remember(r.id, transcript, points) { app.store.exportText(r, summaryHeading) }
    val selectionColors = remember(colors.fg) { TextSelectionColors(handleColor = colors.fg, backgroundColor = colors.fg.copy(alpha = 0.25f)) }
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(r.title, onBack = { nav.pop() }, trailing = "⋯", onTrailing = { menu = true })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth().padding(horizontal = rowPadH, vertical = rowPadV * 0.6f)) {
                    T(
                        RecordService.clock(position.toLong()) + " / " + RecordService.clock((if (duration > 0) duration else r.durationMs.toInt()).toLong()),
                        maxLines = 1,
                        align = TextAlign.Start
                    )
                    Small(
                        r.whenPrefix + statusLabel(r, settings.configured) +
                            (if (r.cleaned && app.store.cleanAudio(r).exists()) " · " + stringResource(R.string.playing_cleaned) else ""),
                        maxLines = 2
                    )
                }
                Box(Modifier.padding(horizontal = rowPadH).fillMaxWidth().height(36.dp).noRippleClickable { }, contentAlignment = Alignment.Center) {
                    var width by remember { mutableIntStateOf(1) }
                    Progress(if (duration > 0) position.toFloat() / duration else 0f, Modifier.onSizeChanged { width = it.width }
                        .pointerInput(duration, isThis) {
                            detectTapGestures { o: Offset ->
                                if (duration > 0) {
                                    val p = (o.x / width * duration).toInt().coerceIn(0, duration)
                                    if (isThis) PlayerService.seek(context, p) else PlayerService.play(context, r.id, p)
                                }
                            }
                        })
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Box(Modifier.weight(1f)) {
                        Side(end = false) {
                            PlayerControl(stringResource(R.string.back5), Modifier.fillMaxWidth()) {
                                tick()
                                PlayerService.seekBy(context, r.id, -5_000)
                            }
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        Side(start = false, end = false) {
                            PlayerControl(
                                when { playing -> "❚❚"; waiting -> waitingLabel(); else -> "▶" },
                                Modifier.fillMaxWidth(),
                                inverted = playing || waiting
                            ) {
                                tick()
                                if (!playing) tapped = true
                                PlayerService.toggle(context, r.id)
                            }
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        Side(start = false) {
                            PlayerControl(stringResource(R.string.fwd10), Modifier.fillMaxWidth()) {
                                tick()
                                PlayerService.seekBy(context, r.id, 10_000)
                            }
                        }
                    }
                }
                if (activity.notice.isNotBlank()) {
                    Small(
                        activity.notice,
                        Modifier.padding(horizontal = rowPadH, vertical = 4.dp).noRippleClickable { activity.notice = "" },
                        color = colors.fg,
                        maxLines = 2
                    )
                }
                Rule(Modifier.padding(top = 8.dp))
                // ---- selectable main points & transcript ----
                CompositionLocalProvider(LocalTextSelectionColors provides selectionColors) {
                    if (points.isNotBlank()) {
                        Small(stringResource(R.string.summary_title), Modifier.padding(horizontal = rowPadH).padding(top = 16.dp))
                        SelectionContainer {
                            T(points, Modifier.padding(horizontal = rowPadH, vertical = 8.dp), size = typo.title, align = TextAlign.Start, lineHeightMul = 1.4f)
                        }
                        Rule(Modifier.padding(vertical = 8.dp))
                    }
                    if (transcript.isNotBlank() && r.spoken.isNotBlank()) {
                        Small(spokenLine(context, r), Modifier.padding(horizontal = rowPadH).padding(top = 16.dp), maxLines = 3)
                    }
                    when {
                        transcript.isNotBlank() -> SelectionContainer {
                            T(transcript, Modifier.padding(horizontal = rowPadH, vertical = 16.dp), size = typo.title, align = TextAlign.Start, lineHeightMul = 1.4f)
                        }
                        !r.transcribed && r.doubt.isNotBlank() && ProcessService.Live.id != r.id -> LanguageQuestion(app, r)
                        ProcessService.Live.id == r.id -> Small(ProcessService.phaseLabel(context, ProcessService.Live.phase, ProcessService.Live.percent), Modifier.padding(horizontal = rowPadH, vertical = 16.dp), maxLines = 3)
                        r.error.isNotBlank() -> Small(r.error, Modifier.padding(horizontal = rowPadH, vertical = 16.dp).noRippleClickable { app.store.update(r.copy(error = "")); ProcessService.kick(context) }, maxLines = 6)
                        r.mode(settings.processing) == "phone" -> Small(stringResource(R.string.transcript_phone_pending), Modifier.padding(horizontal = rowPadH, vertical = 16.dp).noRippleClickable { ProcessService.kick(context) }, maxLines = 4)
                        r.mode(settings.processing) == "off" -> Small(stringResource(R.string.transcript_off), Modifier.padding(horizontal = rowPadH, vertical = 16.dp).noRippleClickable { nav.push(Screen.Settings()) }, maxLines = 4)
                        settings.configured -> Small(stringResource(if (r.uploaded) R.string.transcript_pending else R.string.transcript_not_yet_uploaded), Modifier.padding(horizontal = rowPadH, vertical = 16.dp), maxLines = 4)
                        else -> Small(stringResource(R.string.transcript_needs_folder), Modifier.padding(horizontal = rowPadH, vertical = 16.dp).noRippleClickable { nav.push(Screen.Settings(setup = true)) }, maxLines = 5)
                    }
                }
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
        if (menu) {
            val playable = app.store.playable(r)
            TextMenu(r.title, buildList {
                add(MenuItem(stringResource(R.string.rename)) { renaming = true })
                add(MenuItem(stringResource(R.string.share_audio)) { shareFile(context, playable, "audio/*", r.title) })
                add(MenuItem(stringResource(R.string.save_audio)) {
                    val ext = playable.extension.ifBlank { r.ext }
                    launchSave(PendingSave("${Recording.safeFileName(r.title)}.$ext", "audio/*", file = playable))
                })
                if (transcript.isNotBlank()) {
                    add(MenuItem(stringResource(R.string.share_transcript)) { shareText(context, fullText, r.title) })
                    add(MenuItem(stringResource(R.string.save_transcript)) {
                        launchSave(PendingSave("${Recording.safeFileName(r.title)}.txt", "text/plain", text = fullText))
                    })
                }
                makeNoteItem(context, app, activity, r, transcript)?.let { add(it) }
                if (settings.configured && !r.uploaded) add(MenuItem(stringResource(R.string.upload_now)) { app.sync() })
                if (settings.configured && r.uploaded && r.error.isNotBlank()) add(MenuItem(stringResource(R.string.retry)) { app.store.update(r.copy(error = "")); app.sync() })
                if (r.mode(settings.processing) == "phone" && ProcessService.Live.id != r.id) {
                    add(MenuItem(stringResource(if (r.transcribed) R.string.retranscribe else R.string.transcribe_now)) { choosingLanguage = true })
                }
                if (settings.summaryOnPhone && r.transcribed && !app.store.summaryFile(r).exists() &&
                    r.mode(settings.processing) == "phone" && SummaryModel.isDownloaded(context) && ProcessService.Live.id != r.id) {
                    add(MenuItem(stringResource(R.string.summarise_now)) { app.store.retrySummary(r); ProcessService.kick(context) })
                }
                if (ProcessService.Live.id == r.id) add(MenuItem(stringResource(R.string.stop)) { ProcessService.cancel(context) })
                add(MenuItem(stringResource(R.string.delete), secondary = if (r.uploaded) stringResource(R.string.delete_hint_server) else null) {
                    if (isThis) PlayerService.stop(context)
                    val s = settings
                    scope.launch(Dispatchers.IO) { Sync.deleteRemote(r, s) }
                    app.store.delete(r.id); nav.pop()
                })
            }, onDismiss = { menu = false })
        }
        if (choosingLanguage) {
            LanguagePickerMenu(settings.language, onPick = { code ->
                val s = settings
                app.store.prepareTranscribe(r, code)
                if (r.uploaded && s.configured) scope.launch(Dispatchers.IO) { Sync.deleteRemoteTranscript(r, s) }
                choosingLanguage = false
                ProcessService.kick(context)
            }, onDismiss = { choosingLanguage = false })
        }
        if (renaming) TextPrompt(stringResource(R.string.rename), initial = r.title, onDone = { t ->
            val s = settings
            val new = app.store.rename(r, t)
            scope.launch(Dispatchers.IO) { runCatching { Sync.renameRemote(r, new, s) } }
            renaming = false
        }, onCancel = { renaming = false })
        exportSheet()
    }
}

@Composable
private fun LanguagePickerMenu(defaultLanguage: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val codes = Prefs.languages().let { all -> listOf(defaultLanguage) + all.filter { it != defaultLanguage } }
    TextMenu(stringResource(R.string.language_title), codes.map { code ->
        MenuItem(stringResource(R.string.transcribe_lang, Prefs.spokenName(context, code))) { onPick(code) }
    }, onDismiss = onDismiss)
}

/** Above the transcript: the language it is written in, and how that language was settled. */
fun spokenLine(context: Context, r: Recording): String {
    val name = Prefs.spokenName(context, r.spoken)
    return when {
        r.overruled.isNotBlank() -> context.getString(R.string.heard_setting_line, name, Prefs.spokenName(context, r.overruled))
        r.heard -> context.getString(R.string.heard_line, name)
        else -> context.getString(R.string.chosen_line, name)
    }
}

@Composable
private fun LanguageQuestion(app: App, r: Recording) {
    val context = LocalContext.current
    val chosen = r.chosenLanguage(app.prefs.settings.value.language).first
    Column(Modifier.padding(vertical = 16.dp)) {
        Small(context.getString(R.string.language_doubt, Prefs.spokenName(context, r.doubt), Prefs.spokenName(context, chosen)),
            Modifier.padding(horizontal = rowPadH).padding(bottom = 8.dp), color = LocalColors.current.fg, maxLines = 4)
        for (code in listOf(r.doubt, chosen)) {
            TextRow(context.getString(R.string.transcribe_lang, Prefs.spokenName(context, code)), inverted = code == r.doubt) {
                app.store.update(r.copy(language = code, languageSure = true, doubt = "", error = ""))
                ProcessService.kick(context)
            }
        }
    }
}

fun shareFile(context: Context, file: java.io.File, mime: String, title: String) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(Intent.createChooser(i, null)) }
}

/** « make it a note », only once there is a transcript and only when Reader's Notes is on the phone. */
@Composable
fun makeNoteItem(context: Context, app: App, activity: MainActivity, r: Recording, transcript: String): MenuItem? {
    if (transcript.isBlank() || !ToNotes.installed(context)) return null
    val heading = stringResource(R.string.summary_title)
    val failed = stringResource(R.string.make_note_failed)
    return MenuItem(stringResource(R.string.make_note)) {
        if (!ToNotes.make(context, ToNotes.text(r, app.store.summary(r), heading, transcript))) {
            activity.notice = failed
        }
    }
}

fun shareText(context: Context, text: String, title: String) {
    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, title)
    runCatching { context.startActivity(Intent.createChooser(i, null)) }
}

// ---------------------------------------------------------------------------------------------
// Settings: the optional folder, transcription, installed models, the look, privacy policy
// ---------------------------------------------------------------------------------------------

@Composable
fun SettingsScreen(nav: Nav, app: App, setup: Boolean = false) {
    val context = LocalContext.current
    val s by app.prefs.settings.collectAsState()
    val typo = LocalTypo.current
    val status by app.status.collectAsState()
    val syncing by app.syncing.collectAsState()
    var prompt by remember { mutableStateOf<String?>(if (setup && !s.configured) "server" else null) }
    var draft by remember { mutableStateOf(Triple(s.server, s.username, s.password)) }
    var credMessage by remember { mutableStateOf("") }
    val notCredentials = stringResource(R.string.credentials_not_a_file)
    val nothingForUs = stringResource(R.string.credentials_nothing, stringResource(R.string.app_name))
    val imported = stringResource(R.string.credentials_imported)
    val importedFrom = stringResource(R.string.credentials_imported_from, "Reader's Notes")
    var saved by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val cur = app.prefs.settings.value
        saved = CredentialsShare.save(context, uri, Credentials.FILE_NAME, Credentials.build(cur.server, cur.folder, cur.username, cur.password))
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        credMessage = try {
            val got = Credentials.read(CredentialsShare.readText(context, uri))
            val a = got.account; val cur = app.prefs.settings.value
            app.prefs.setAccount(a.server ?: cur.server, a.folder ?: cur.folder, a.username ?: cur.username, a.password ?: cur.password)
            app.sync()
            if (got.fromFallback) importedFrom else imported
        } catch (_: Credentials.NotCredentials) { notCredentials
        } catch (_: Credentials.NothingForUs) { nothingForUs
        } catch (_: Exception) { notCredentials }
    }
    val whisperDownloading by Models.downloading.collectAsState()
    val summaryDownloading by SummaryModel.downloading.collectAsState()
    var modelsVersion by remember { mutableIntStateOf(0) }
    val ownMb = remember(whisperDownloading, summaryDownloading, modelsVersion) { InstalledModels.ownTotalMb(context) }
    val sharedPkg = remember(whisperDownloading, summaryDownloading, modelsVersion) {
        InstalledModels.whisperSharedFrom(context) ?: InstalledModels.summarySharedFrom(context)
    }
    val enoughRam = remember { Prefs.hasRecommendedRam(context) }
    BackHandler { nav.pop() }
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(stringResource(R.string.settings), onBack = { nav.pop() })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Small(stringResource(if (BuildConfig.PRIVATE) R.string.cloud_hint else R.string.cloud_hint_export), Modifier.padding(horizontal = rowPadH).padding(top = 16.dp, bottom = 4.dp), maxLines = 8)
                var guide by remember { mutableStateOf(false) }
                if (!s.configured) {
                    TextRow(stringResource(R.string.cloud_setup), secondary = stringResource(R.string.local_only_short)) { draft = Triple("", "", ""); prompt = "server" }
                    TextRow(stringResource(R.string.cloud_how), size = typo.title) { guide = !guide }
                    if (guide) Small(stringResource(if (BuildConfig.PRIVATE) R.string.cloud_guide else R.string.cloud_guide_export), Modifier.padding(horizontal = rowPadH).padding(bottom = 10.dp), maxLines = 40)
                } else {
                    TextRow(s.server.removePrefix("https://"), secondary = stringResource(R.string.server) + " · " + s.username) { draft = Triple(s.server, s.username, s.password); prompt = "server" }
                    TextRow(s.folder, secondary = stringResource(R.string.folder)) { prompt = "folder" }
                    TextRow(if (syncing) stringResource(R.string.syncing) else status.ifBlank { stringResource(R.string.sync_now) }, secondary = stringResource(R.string.sync_now)) { app.sync() }
                    if (BuildConfig.PRIVATE)
                        TextRow(if (s.fetchCleaned) stringResource(R.string.on) else stringResource(R.string.off), secondary = stringResource(R.string.fetch_cleaned)) { app.prefs.setFetchCleaned(!s.fetchCleaned) }
                    TextRow(stringResource(R.string.forget_server), size = typo.title) { app.prefs.setAccount("", s.folder, "", ""); app.prefs.setProcessing("phone") }
                    TextRow(stringResource(R.string.cloud_how), size = typo.title) { guide = !guide }
                    if (guide) Small(stringResource(if (BuildConfig.PRIVATE) R.string.cloud_guide else R.string.cloud_guide_export), Modifier.padding(horizontal = rowPadH).padding(bottom = 10.dp), maxLines = 40)
                }
                if (s.configured) TextRow(stringResource(R.string.export_credentials), secondary = stringResource(R.string.export_credentials_hint)) {
                    runCatching { save.launch(Credentials.FILE_NAME) }
                }
                TextRow(stringResource(R.string.import_credentials), secondary = credMessage.ifBlank { null }, size = typo.title) {
                    credMessage = ""
                    pick.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
                }
                Rule(Modifier.padding(vertical = 8.dp))
                val modes = if (s.configured && BuildConfig.PRIVATE)
                    listOf("phone", "cloud", "off") else listOf("phone", "off")
                TextRow(stringResource(when (s.processing) { "cloud" -> R.string.processing_cloud; "off" -> R.string.processing_off; else -> R.string.processing_phone }), secondary = stringResource(R.string.processing)) {
                    val next = modes[(modes.indexOf(s.processing).coerceAtLeast(0) + 1) % modes.size]
                    app.prefs.setProcessing(next); if (next == "phone") ProcessService.kick(context)
                }
                if (s.processing == "phone" && !enoughRam) {
                    Small(
                        stringResource(R.string.low_ram_warning, SummaryModel.phoneMemoryGb(context)),
                        Modifier.padding(horizontal = rowPadH, vertical = 6.dp),
                        color = LocalColors.current.fg,
                        maxLines = 5
                    )
                }
                if (s.processing != "off") {
                    TextRow(Prefs.spokenName(context, s.language), secondary = stringResource(R.string.language)) { prompt = "language" }
                }
                if (s.processing == "phone") {
                    TextRow(if (s.cleanOnPhone) stringResource(R.string.on) else stringResource(R.string.off), secondary = stringResource(R.string.clean_on_phone)) { app.prefs.setCleanOnPhone(!s.cleanOnPhone) }
                    val roomy = remember { SummaryModel.phoneCanHoldIt(context) }
                    val here = remember(summaryDownloading, modelsVersion) { SummaryModel.isDownloaded(context) }
                    val sharedFrom = remember(summaryDownloading, modelsVersion) { SummaryModel.sharedFrom(context) }
                    val part = remember(summaryDownloading, modelsVersion) { SummaryModel.partPercent(context) }
                    val modelFailed by app.modelError.collectAsState()
                    if (!roomy) {
                        TextRow(stringResource(R.string.off), secondary = stringResource(R.string.summary_on_phone) + " · " +
                            stringResource(R.string.summary_needs_memory, SummaryModel.phoneMemoryGb(context)))
                    } else {
                        val summaryState = when {
                            here || summaryDownloading >= 0 || part > 0 -> ""
                            else -> " · " + stringResource(R.string.model_not_yet)
                        }
                        TextRow(
                            when {
                                summaryDownloading >= 0 -> stringResource(R.string.phase_model, summaryDownloading)
                                s.summaryOnPhone && here -> stringResource(R.string.on)
                                else -> stringResource(R.string.off)
                            },
                            secondary = when {
                                !here && modelFailed.isNotBlank() -> modelFailed
                                !here && summaryDownloading < 0 && part > 0 -> stringResource(R.string.model_resume, part)
                                sharedFrom != null -> stringResource(R.string.summary_on_phone) + " · " + stringResource(R.string.model_shared, InstalledModels.siblingName(context, sharedFrom))
                                else -> stringResource(R.string.summary_on_phone) + " · " + stringResource(R.string.size_mb, SummaryModel.MB) + summaryState
                            },
                        ) {
                            if (here) { app.prefs.setSummaryOnPhone(!s.summaryOnPhone); if (!s.summaryOnPhone) ProcessService.kick(context) }
                            else app.fetchSummaryModel()
                        }
                    }
                }
                if (s.processing == "phone" || ownMb > 0) {
                    val modelsSub = when {
                        whisperDownloading >= 0 -> stringResource(R.string.phase_model, whisperDownloading)
                        summaryDownloading >= 0 -> stringResource(R.string.phase_model, summaryDownloading)
                        ownMb > 0 -> stringResource(R.string.models_on_phone_mb, ownMb)
                        sharedPkg != null -> stringResource(R.string.model_shared, InstalledModels.siblingName(context, sharedPkg))
                        else -> stringResource(R.string.models_none)
                    }
                    TextRow(stringResource(R.string.installed_models), secondary = modelsSub) {
                        modelsVersion++
                        nav.push(Screen.Models)
                    }
                }
                Rule(Modifier.padding(vertical = 8.dp))
                TextRow(themeName(s.theme), secondary = stringResource(R.string.colours)) { app.prefs.nextTheme() }
                TextRow(when (s.textSize) { TextSize.SMALL -> "S"; TextSize.MEDIUM -> "M"; TextSize.LARGE -> "L" }, secondary = stringResource(R.string.text_size)) {
                    app.prefs.setTextSize(when (s.textSize) { TextSize.SMALL -> TextSize.MEDIUM; TextSize.MEDIUM -> TextSize.LARGE; TextSize.LARGE -> TextSize.SMALL })
                }
                TextRow(when (s.font) { FontChoice.SANS -> "sans-serif"; FontChoice.SERIF -> "serif"; FontChoice.MONO -> "mono" }, secondary = stringResource(R.string.font)) {
                    app.prefs.setFont(when (s.font) { FontChoice.SANS -> FontChoice.SERIF; FontChoice.SERIF -> FontChoice.MONO; FontChoice.MONO -> FontChoice.SANS })
                }
                TextRow(if (s.haptics) stringResource(R.string.on) else stringResource(R.string.off), secondary = stringResource(R.string.haptics)) { app.prefs.setHaptics(!s.haptics) }
                Rule(Modifier.padding(vertical = 8.dp))
                TextRow(stringResource(R.string.app_name), secondary = stringResource(R.string.about)) { }
                TextRow(stringResource(R.string.privacy_policy), size = typo.title) {
                    val file = if (Prefs.deviceLanguage() == "fr") "PRIVACY.fr.md" else "PRIVACY.md"
                    val url = "https://github.com/funkypitt/readers-recorder/blob/main/$file"
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }
                TextRow(stringResource(R.string.credits)) { }
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
        if (saved) {
            val shareTitle = stringResource(R.string.share_export)
            TextMenu(stringResource(R.string.export_saved, Credentials.FILE_NAME), listOf(MenuItem(shareTitle) {
                CredentialsShare.share(context, Credentials.FILE_NAME, "application/json", shareTitle)
            }), onDismiss = { saved = false })
        }
        when (prompt) {
            "server" -> TextPrompt(stringResource(R.string.ask_server), initial = draft.first, confirm = stringResource(R.string.next),
                onDone = { v -> draft = Triple(v, draft.second, draft.third); prompt = "username" }, onCancel = { prompt = null })
            "username" -> TextPrompt(stringResource(R.string.ask_username), initial = draft.second, confirm = stringResource(R.string.next),
                onDone = { v -> draft = Triple(draft.first, v, draft.third); prompt = "password" }, onCancel = { prompt = null })
            "password" -> TextPrompt(stringResource(R.string.ask_password), initial = draft.third, password = true, confirm = stringResource(R.string.connect),
                onDone = { v ->
                    app.prefs.setAccount(draft.first, s.folder, draft.second, v)
                    if (BuildConfig.PRIVATE) app.prefs.setProcessing("cloud")
                    prompt = null
                    app.sync()
                }, onCancel = { prompt = null })
            "folder" -> TextPrompt(stringResource(R.string.folder), initial = s.folder, onDone = { v -> app.prefs.setAccount(s.server, v, s.username, s.password); prompt = null; app.sync() }, onCancel = { prompt = null })
            "language" -> TextMenu(stringResource(R.string.language_title), Prefs.languages().map { code ->
                MenuItem((if (code == s.language) "● " else "") + Prefs.spokenName(context, code)) { app.prefs.setLanguage(code); prompt = null }
            }, onDismiss = { prompt = null })
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Installed models: view disk space, download/resume, delete local copies
// ---------------------------------------------------------------------------------------------

@Composable
fun ModelsScreen(nav: Nav, app: App) {
    val context = LocalContext.current
    val whisperFetching by Models.downloading.collectAsState()
    val summaryFetching by SummaryModel.downloading.collectAsState()
    val whisperFailed by app.whisperError.collectAsState()
    val summaryFailed by app.modelError.collectAsState()
    var refreshTick by remember { mutableIntStateOf(0) }
    var actionFor by remember { mutableStateOf<String?>(null) }
    var importingLocal by remember { mutableStateOf(false) }
    var importMsg by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importingLocal = true
        importMsg = ""
        scope.launch {
            val slot = withContext(Dispatchers.IO) { InstalledModels.importLocalModel(context, uri) }
            importingLocal = false
            refreshTick++
            if (slot != null) {
                if (slot == InstalledModels.WHISPER.file) {
                    app.whisperError.value = ""
                    ProcessService.kick(context)
                } else {
                    app.modelError.value = ""
                }
                importMsg = context.getString(R.string.local_model_imported, slot)
            } else {
                importMsg = context.getString(R.string.local_model_unrecognised)
            }
        }
    }

    val ownWhisper = remember(whisperFetching, refreshTick) { InstalledModels.hasOwnWhisper(context) }
    val whisperShared = remember(whisperFetching, refreshTick) { InstalledModels.whisperSharedFrom(context) }
    val whisperPart = remember(whisperFetching, refreshTick) { InstalledModels.whisperPartPercent(context) }
    val ownWhisperMb = remember(whisperFetching, refreshTick) { InstalledModels.ownWhisperMb(context) }

    val roomySummary = remember { SummaryModel.phoneCanHoldIt(context) }
    val ownSummary = remember(summaryFetching, refreshTick) { InstalledModels.hasOwnSummary(context) }
    val summaryShared = remember(summaryFetching, refreshTick) { InstalledModels.summarySharedFrom(context) }
    val summaryPart = remember(summaryFetching, refreshTick) { InstalledModels.summaryPartPercent(context) }
    val ownSummaryMb = remember(summaryFetching, refreshTick) { InstalledModels.ownSummaryMb(context) }

    val enoughRam = remember { Prefs.hasRecommendedRam(context) }
    val busy = ProcessService.Live.busy

    BackHandler { nav.pop() }
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(stringResource(R.string.installed_models), onBack = { nav.pop() })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Small(
                    stringResource(R.string.models_intro),
                    Modifier.padding(horizontal = rowPadH).padding(top = 16.dp, bottom = 8.dp),
                    maxLines = 10
                )
                if (!enoughRam) {
                    Small(
                        stringResource(R.string.low_ram_warning, SummaryModel.phoneMemoryGb(context)),
                        Modifier.padding(horizontal = rowPadH).padding(bottom = 8.dp),
                        color = LocalColors.current.fg,
                        maxLines = 5
                    )
                }
                Rule(Modifier.padding(vertical = 8.dp))

                // 1. Speech transcription model (574 MB)
                val whisperSub = when {
                    whisperFetching >= 0 -> stringResource(R.string.phase_model, whisperFetching) + " · " + stringResource(R.string.stop)
                    ownWhisper -> stringResource(R.string.size_mb, InstalledModels.WHISPER.mb) + " · " +
                        (if (busy && ProcessService.Live.phase != "summary") stringResource(R.string.model_in_use) else stringResource(R.string.model_installed))
                    whisperShared != null -> stringResource(R.string.size_mb, InstalledModels.WHISPER.mb) + " · " +
                        stringResource(R.string.model_shared, InstalledModels.siblingName(context, whisperShared))
                    whisperFailed.isNotBlank() -> whisperFailed
                    whisperPart > 0 -> stringResource(R.string.model_resume, whisperPart)
                    else -> stringResource(R.string.size_mb, InstalledModels.WHISPER.mb) + " · " + stringResource(R.string.model_download_now)
                }
                TextRow(
                    stringResource(R.string.model_transcription_title),
                    secondary = whisperSub,
                    onClick = {
                        when {
                            whisperFetching >= 0 -> ProcessService.cancel(context)
                            ownWhisper -> if (!busy || ProcessService.Live.phase == "summary") actionFor = "whisper"
                            whisperShared != null -> Unit
                            whisperPart > 0 -> actionFor = "whisper_part"
                            else -> app.fetchWhisperModel()
                        }
                    }
                )

                // 2. Main points model (2105 MB)
                val summarySub = when {
                    !roomySummary -> stringResource(R.string.size_mb, SummaryModel.MB) + " · " +
                        stringResource(R.string.summary_needs_memory, SummaryModel.phoneMemoryGb(context))
                    summaryFetching >= 0 -> stringResource(R.string.phase_model, summaryFetching) + " · " + stringResource(R.string.stop)
                    ownSummary -> stringResource(R.string.size_mb, SummaryModel.MB) + " · " +
                        (if (busy && ProcessService.Live.phase == "summary") stringResource(R.string.model_in_use) else stringResource(R.string.model_installed))
                    summaryShared != null -> stringResource(R.string.size_mb, SummaryModel.MB) + " · " +
                        stringResource(R.string.model_shared, InstalledModels.siblingName(context, summaryShared))
                    summaryFailed.isNotBlank() -> summaryFailed
                    summaryPart > 0 -> stringResource(R.string.model_resume, summaryPart)
                    else -> stringResource(R.string.size_mb, SummaryModel.MB) + " · " + stringResource(R.string.model_download_now)
                }
                TextRow(
                    stringResource(R.string.model_summary_title),
                    secondary = summarySub,
                    onClick = if (!roomySummary) null else ({
                        when {
                            summaryFetching >= 0 -> ProcessService.cancel(context)
                            ownSummary -> if (!busy || ProcessService.Live.phase != "summary") actionFor = "summary"
                            summaryShared != null -> Unit
                            summaryPart > 0 -> actionFor = "summary_part"
                            else -> app.fetchSummaryModel()
                        }
                    })
                )
                Rule(Modifier.padding(vertical = 8.dp))
                TextRow(
                    stringResource(R.string.import_local_model),
                    secondary = when {
                        importingLocal -> stringResource(R.string.importing_local_model)
                        importMsg.isNotBlank() -> importMsg
                        else -> stringResource(R.string.import_local_model_hint)
                    },
                    onClick = if (importingLocal) null else ({ pickModel.launch(arrayOf("*/*")) })
                )
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }

        when (actionFor) {
            "whisper" -> TextMenu(stringResource(R.string.model_transcription_title), listOf(
                MenuItem(stringResource(R.string.model_delete, ownWhisperMb.coerceAtLeast(InstalledModels.WHISPER.mb))) {
                    InstalledModels.removeWhisper(context)
                    app.whisperError.value = ""
                    refreshTick++
                }
            ), onDismiss = { actionFor = null })
            "whisper_part" -> TextMenu(stringResource(R.string.model_transcription_title), listOf(
                MenuItem(stringResource(R.string.model_download_now)) { app.fetchWhisperModel() },
                MenuItem(stringResource(R.string.model_delete, ownWhisperMb.coerceAtLeast(1))) {
                    InstalledModels.removeWhisper(context)
                    app.whisperError.value = ""
                    refreshTick++
                }
            ), onDismiss = { actionFor = null })
            "summary" -> TextMenu(stringResource(R.string.model_summary_title), listOf(
                MenuItem(stringResource(R.string.model_delete, ownSummaryMb.coerceAtLeast(SummaryModel.MB))) {
                    InstalledModels.removeSummary(context)
                    app.modelError.value = ""
                    if (!SummaryModel.isDownloaded(context)) app.prefs.setSummaryOnPhone(false)
                    refreshTick++
                }
            ), onDismiss = { actionFor = null })
            "summary_part" -> TextMenu(stringResource(R.string.model_summary_title), listOf(
                MenuItem(stringResource(R.string.model_download_now)) { app.fetchSummaryModel() },
                MenuItem(stringResource(R.string.model_delete, ownSummaryMb.coerceAtLeast(1))) {
                    InstalledModels.removeSummary(context)
                    app.modelError.value = ""
                    refreshTick++
                }
            ), onDismiss = { actionFor = null })
        }
    }
}
