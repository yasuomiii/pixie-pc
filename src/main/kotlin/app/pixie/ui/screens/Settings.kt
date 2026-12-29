package app.pixie.ui.screens

import app.pixie.util.runCatchingC

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.pc.PcFeatures
import app.pixie.pc.PcPaths
import app.pixie.PixieApp
import app.pixie.ai.AiException
import app.pixie.data.ProviderIds
import app.pixie.ui.components.AnimatedCount
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.GroupCard
import app.pixie.ui.components.Hairline
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieSheet
import app.pixie.ui.components.PixieSwitch
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.components.SectionLabel
import app.pixie.ui.components.SegmentedControl
import app.pixie.ui.components.SettingRow
import app.pixie.ui.components.pressable
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import app.pixie.ui.theme.ThemeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface TestState {
    data object Idle : TestState
    data object Running : TestState
    data class Ok(val text: String) : TestState
    data class Fail(val text: String) : TestState
}

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    val prefs = pixie.prefs
    val keys = pixie.secure.present

    val messageCount: StateFlow<Int> = pixie.repo.observeMessageCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val conversationCount: StateFlow<Int> = pixie.repo.observeConversationCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val extraCount: StateFlow<Int> = kotlinx.coroutines.flow.combine(
        pixie.repo.memories.observeAll(), pixie.repo.notes.observeAll(), pixie.repo.tasks.observeAll(), pixie.repo.projects.observeAll(),
    ) { a, b, c2, d -> a.size + b.size + c2.size + d.size }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private val _tests = MutableStateFlow<Map<String, TestState>>(emptyMap())
    val tests: StateFlow<Map<String, TestState>> = _tests

    private val _note = MutableStateFlow<String?>(null)
    val note: StateFlow<String?> = _note

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    fun saveKey(provider: String, key: String) = pixie.secure.set(provider, key)

    fun test(provider: String) {
        _tests.value = _tests.value + (provider to TestState.Running)
        viewModelScope.launch {
            val r = pixie.engine.test(provider)
            val st = r.fold(
                onSuccess = { TestState.Ok(it.ifBlank { "Verbindung steht." }) },
                onFailure = { TestState.Fail((it as? AiException)?.friendly(ProviderIds.label(provider)) ?: "Das hat nicht geklappt.") },
            )
            _tests.value = _tests.value + (provider to st)
        }
    }

    fun clearTest(provider: String) { _tests.value = _tests.value - provider }

    fun export(uri: Uri) = viewModelScope.launch {
        _busy.value = true
        _note.value = runCatchingC { pixie.backup.export(uri) }.fold(
            { "Gesichert: ${it.conversations} Gespräche, ${it.messages} Nachrichten, ${it.extras} weitere Einträge." },
            { "Das Sichern hat nicht geklappt. Ist genug Platz da?" },
        )
        _busy.value = false
    }

    fun import(uri: Uri) = viewModelScope.launch {
        _busy.value = true
        _note.value = runCatchingC { pixie.backup.import(uri) }.fold(
            { "Zurückgeholt: ${it.conversations} Gespräche, ${it.messages} Nachrichten, ${it.extras} weitere Einträge." },
            { "Die Datei passt nicht zu Pixie oder ist beschädigt." },
        )
        _busy.value = false
    }
}

private fun providerBlurb(id: String) = when (id) {
    ProviderIds.GEMINI -> "Hauptanbieter · kostenlos über Google AI Studio"
    ProviderIds.GROQ -> "Reserve · sehr schnell"
    ProviderIds.OPENROUTER -> "Reserve · viele Gratis-Modelle"
    ProviderIds.CUSTOM -> "Jeder Dienst mit OpenAI-kompatibler Schnittstelle, auch ein eigener Server"
    else -> "Reserve · blitzschnell"
}

private fun ctxApp(c: android.content.Context) = c.applicationContext as PixieApp

@Composable
fun SettingsScreen(vm: SettingsViewModel, bottomPad: Dp, onBack: (() -> Unit)? = null, onOpenLocal: () -> Unit = {}) {
    val c = Pixie.colors
    val prefs = vm.prefs
    val agentName by prefs.agentName.collectAsState()
    val themeMode by prefs.themeMode.collectAsState()
    val haptics by prefs.haptics.collectAsState()
    val autoSpeak by prefs.autoSpeak.collectAsState()
    val subAgents by prefs.subAgents.collectAsState()
    val aiMode by prefs.mode.collectAsState()
    val ctxHere = androidx.compose.ui.platform.LocalContext.current
    val localReady = remember(aiMode) { ctxApp(ctxHere).localModels.readyModel() != null }
    val thinking by prefs.defaultThinking.collectAsState()
    val fallback by prefs.autoFallback.collectAsState()
    val keys by vm.keys.collectAsState()
    val tests by vm.tests.collectAsState()
    val models by prefs.models.collectAsState()
    val msgs by vm.messageCount.collectAsState()
    val convs by vm.conversationCount.collectAsState()
    val extras by vm.extraCount.collectAsState()
    val note by vm.note.collectAsState()
    val busy by vm.busy.collectAsState()
    val uri = LocalUriHandler.current
    var name by rememberSaveable(agentName) { mutableStateOf(agentName) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(name) {
        delay(600)
        if (name.isNotBlank() && name.trim() != agentName) prefs.setAgentName(name)
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u -> if (u != null) vm.export(u) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) pendingImport = u }

    LazyColumn(
        Modifier.fillMaxSize().background(c.bg),
        contentPadding = PaddingValues(start = Space.screen, end = Space.screen, bottom = bottomPad),
    ) {
        item {
            Column(Modifier.statusBarsPadding().padding(top = if (onBack != null) 0.dp else 18.dp, bottom = 4.dp)) {
                if (onBack != null) Row(Modifier.padding(top = 4.dp).offset(x = (-12).dp)) { app.pixie.ui.components.PixieIconButton(PIcon.ChevronLeft, onBack, "Zurück") }
                PText("Einstellungen", Pixie.type.largeTitle)
            }
        }
        item {
            SectionLabel("Dein Agent")
            GroupCard {
                Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PText("Wie soll dein Agent heißen?", Pixie.type.subhead, color = c.textSecondary)
                    PixieTextField(name, { name = it.take(24) }, placeholder = "Pixie")
                }
            }
        }
        if (PcFeatures.LOCAL_MODELS) item {
            SectionLabel("KI-Modus")
            GroupCard {
                Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SegmentedControl(listOf("Cloud", "Lokal"), if (aiMode == "local") 1 else 0, { i ->
                        if (i == 0) prefs.setMode("cloud")
                        else if (localReady) prefs.setMode("local") else onOpenLocal()
                    })
                    PText(
                        if (aiMode == "local") "Lokal: Das Modell läuft auf dem PC, auch ohne Netz, und kann Werkzeuge benutzen. Nur die Websuche braucht Internet und läuft über Gemini. Bei langen Aufgaben schwächer als die Cloud."
                        else "Cloud: Gemini mit Gratis-Reserve. Der Lokal-Modus direkt auf dem PC läuft auch ohne Netz.",
                        Pixie.type.footnote, color = c.textSecondary, maxLines = 4,
                    )
                    PixieButton(if (localReady) "Lokales Modell verwalten" else "Lokal einrichten", onOpenLocal, kind = ButtonKind.Secondary, compact = true, icon = PIcon.Phone)
                }
            }
        }
        item {
            SectionLabel("Anbieter und Schlüssel")
            GroupCard {
                ProviderIds.order.forEachIndexed { i, id ->
                    if (i > 0) Hairline(Modifier.padding(start = Space.lg))
                    ProviderRow(
                        id = id, hasKey = id in keys, expanded = expanded == id,
                        onToggle = { expanded = if (expanded == id) null else id },
                        test = tests[id] ?: TestState.Idle,
                        model = models[id].orEmpty(),
                        onModel = { prefs.setModel(id, it) },
                        onSave = { vm.saveKey(id, it) },
                        onRemove = { vm.saveKey(id, ""); vm.clearTest(id) },
                        onTest = { vm.test(id) },
                        onGetKey = if (id == ProviderIds.CUSTOM) null else ({ uri.openUri(ProviderIds.keyUrl(id)) }),
                        address = if (id == ProviderIds.CUSTOM) prefs.customUrl.collectAsState().value else null,
                        onAddress = prefs::setCustomUrl,
                    )
                }
            }
            PText(
                "Deine Schlüssel liegen verschlüsselt auf diesem PC, gesichert mit deinem Windows-Konto. Sie stehen nie im Code und nie im Installationsprogramm.",
                Pixie.type.footnote, color = c.textTertiary, modifier = Modifier.padding(start = Space.lg, end = Space.lg, top = 10.dp),
            )
        }
        item {
            SectionLabel("Erinnerungen und Mitteilungen")
            val digest by prefs.digestEnabled.collectAsState()
            val digestTime by prefs.digestTime.collectAsState()
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val sched = (ctx.applicationContext as app.pixie.PixieApp).scheduler
            GroupCard {
                SettingRow("Meldungen", subtitle = "Pixie meldet sich unten rechts. Das geht auch, wenn das Fenster zu ist. Nur nach „Beenden“ oder bei ausgeschaltetem PC nicht: Verpasste Erinnerungen kommen dann beim nächsten Start.", icon = PIcon.Info)
                Hairline(Modifier.padding(start = 54.dp))
                if (app.pixie.pc.Autostart.possible) {
                    var auto by remember { mutableStateOf(app.pixie.pc.Autostart.isOn()) }
                    SettingRow("Mit Windows starten", subtitle = "Pixie startet beim Anmelden leise unten rechts, damit keine Erinnerung verloren geht.", icon = PIcon.Refresh, trailing = {
                        PixieSwitch(auto, { on -> runCatchingC { app.pixie.pc.Autostart.set(on) }; auto = app.pixie.pc.Autostart.isOn() })
                    })
                    Hairline(Modifier.padding(start = 54.dp))
                }
                SettingRow(
                    "Tägliche Übersicht", subtitle = "Eine kurze Nachricht mit deinen Aufgaben für heute, nur wenn etwas ansteht.", icon = PIcon.Clock,
                    trailing = { PixieSwitch(digest, { on -> prefs.setDigest(on); sched.scheduleDigest(on, digestTime)}) },
                )
                androidx.compose.animation.AnimatedVisibility(digest, enter = Pixie.motion.unfold, exit = Pixie.motion.foldUp) {
                    Column(Modifier.padding(start = Space.lg, end = Space.lg, bottom = Space.lg)) {
                        app.pixie.ui.components.ChipScroller {
                            listOf(7 * 60 + 30 to "07:30", 8 * 60 + 30 to "08:30", 9 * 60 + 30 to "09:30", 12 * 60 to "12:00", 18 * 60 to "18:00").forEach { (m, l) ->
                                app.pixie.ui.components.PixieChip(l, digestTime == m, { prefs.setDigestTime(m); sched.scheduleDigest(true, m) })
                            }
                        }
                    }
                }
            }
        }
        item {
            SectionLabel("Verhalten")
            GroupCard {
                SettingRow("Denkmodus als Standard", subtitle = "Neue Gespräche starten gründlicher, antworten aber langsamer.", icon = PIcon.Bulb, trailing = { PixieSwitch(thinking, prefs::setDefaultThinking) })
                Hairline(Modifier.padding(start = 54.dp))
                SettingRow("Automatisch wechseln", subtitle = "Bei Limit oder Ausfall fragt Pixie den nächsten Gratis-Anbieter.", icon = PIcon.Refresh, trailing = { PixieSwitch(fallback, prefs::setAutoFallback) })
                Hairline(Modifier.padding(start = 54.dp))
                SettingRow("Unter-Agenten", subtitle = "Bis zu drei Helfer gleichzeitig: Recherche, Browser, Dateien, Programmieren, Planen und Prüfen. Gut für große Aufträge, verbraucht aber das Gratis-Limit deutlich schneller.", icon = PIcon.Grid, trailing = { PixieSwitch(subAgents, prefs::setSubAgents) })
                Hairline(Modifier.padding(start = 54.dp))
                val appF = androidx.compose.ui.platform.LocalContext.current.applicationContext as PixieApp
                val folder by prefs.folderUri.collectAsState()
                SettingRow("Ordner auf dem PC", subtitle = if (folder.isEmpty()) "Pixie darf dann in genau diesem Ordner suchen und lesen. Ändern nur nach deiner Freigabe, Gelöschtes landet im Papierkorb." else "Freigegeben: $folder. Änderungen nur nach deiner Freigabe.", icon = PIcon.Folder, trailing = {
                    PixieButton(if (folder.isEmpty()) "Auswählen" else "Trennen", { if (folder.isEmpty()) appF.folderRequest.value = true else app.pixie.files.Folders.choose(appF, null) }, kind = ButtonKind.Secondary, compact = true)
                })
                Hairline(Modifier.padding(start = 54.dp))
                if (PcFeatures.VOICE) SettingRow("Antworten vorlesen", subtitle = "Pixie liest neue Antworten laut vor. Einzelne Antworten kannst du auch per Lautsprecher-Symbol vorlesen lassen.", icon = PIcon.Speaker, trailing = { PixieSwitch(autoSpeak, prefs::setAutoSpeak) })
                Hairline(Modifier.padding(start = 54.dp))
            }
        }
        item {
            val autonomy by prefs.autonomy.collectAsState()
            val wake by prefs.wakeEnabled.collectAsState()
            val wakeHours by prefs.wakeHours.collectAsState()
            val qFrom by prefs.quietFrom.collectAsState()
            val qTo by prefs.quietTo.collectAsState()
            val ctxS = androidx.compose.ui.platform.LocalContext.current
            val appS = ctxS.applicationContext as PixieApp
            SectionLabel("Selbstständigkeit")
            GroupCard {
                Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SegmentedControl(
                        listOf("Nachfragen", "Ausgewogen", "Selbstständig"),
                        listOf("ask", "balanced", "auto").indexOf(autonomy).coerceAtLeast(0),
                        { prefs.setAutonomy(listOf("ask", "balanced", "auto")[it]) },
                    )
                    app.pixie.ui.components.PText(
                        when (autonomy) {
                            "ask" -> "Pixie schlägt vor und wartet auf dein Ja."
                            "auto" -> "Pixie erledigt auch Routinen mit Außenwirkung, die du schon einmal freigegeben hast. E-Mails, Löschen und Käufe bleiben immer bei dir."
                            else -> "Pixie erledigt Internes selbst und fragt bei allem mit Außenwirkung (E-Mail, Termin, Slack, Notion)."
                        },
                        style = Pixie.type.footnote, color = Pixie.colors.textSecondary,
                    )
                }
                Hairline(Modifier.padding(start = 54.dp))
                SettingRow("Wach-Runde", subtitle = "Pixie prüft alle paar Stunden selbst Termine, Fristen und Ziele und meldet sich nur, wenn es sich lohnt.", icon = PIcon.Refresh, trailing = { PixieSwitch(wake, { prefs.setWake(it); app.pixie.autopilot.Autopilot.schedule(appS) }) })
                androidx.compose.animation.AnimatedVisibility(wake, enter = Pixie.motion.unfold, exit = Pixie.motion.foldUp) {
                    Column(Modifier.padding(start = Space.lg, end = Space.lg, bottom = Space.lg), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        app.pixie.ui.components.PText("Wie oft", style = Pixie.type.footnote, color = Pixie.colors.textSecondary)
                        app.pixie.ui.components.ChipScroller {
                            listOf(1, 3, 6, 12).forEach { h -> app.pixie.ui.components.PixieChip("alle $h Std.", wakeHours == h, { prefs.setWakeHours(h); app.pixie.autopilot.Autopilot.schedule(appS) }) }
                        }
                        app.pixie.ui.components.PText("Ruhezeit (keine Meldungen): von ${"%02d".format(qFrom / 60)}:${"%02d".format(qFrom % 60)} bis ${"%02d".format(qTo / 60)}:${"%02d".format(qTo % 60)} Uhr", style = Pixie.type.footnote, color = Pixie.colors.textSecondary)
                        app.pixie.ui.components.ChipScroller {
                            listOf(20, 21, 22, 23).forEach { h -> app.pixie.ui.components.PixieChip("ab $h Uhr", qFrom == h * 60, { prefs.setQuiet(h * 60, qTo) }) }
                        }
                        app.pixie.ui.components.ChipScroller {
                            listOf(6, 7, 8, 9).forEach { h -> app.pixie.ui.components.PixieChip("bis $h Uhr", qTo == h * 60, { prefs.setQuiet(qFrom, h * 60) }) }
                        }
                    }
                }
            }
        }
        item {
            SectionLabel("Design")
            GroupCard {
                Column(Modifier.padding(Space.lg)) {
                    SegmentedControl(
                        listOf("System", "Dunkel", "Hell"),
                        ThemeMode.entries.indexOf(themeMode),
                        { prefs.setThemeMode(ThemeMode.entries[it]) },
                    )
                }
            }
        }
        item {
            SectionLabel("Sicherung")
            GroupCard {
                Row(Modifier.fillMaxWidth().padding(Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                    Column(Modifier.weight(1f)) {
                        AnimatedCount(convs + 1)
                        PText("Gespräche", Pixie.type.caption, color = c.textSecondary)
                    }
                    Column(Modifier.weight(1f)) {
                        AnimatedCount(extras)
                        PText("Gemerktes, Notizen, Aufgaben", Pixie.type.caption, color = c.textSecondary, maxLines = 2)
                    }
                    Column(Modifier.weight(1f)) {
                        AnimatedCount(msgs)
                        PText("Nachrichten", Pixie.type.caption, color = c.textSecondary)
                    }
                }
                Hairline()
                Row(Modifier.fillMaxWidth().padding(Space.lg), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val stamp = remember { SimpleDateFormat("yyyy-MM-dd", Locale.GERMAN).format(Date()) }
                    PixieButton("Sichern", { exportLauncher.launch("pixie-sicherung-$stamp.json") }, Modifier.weight(1f), kind = ButtonKind.Secondary, icon = PIcon.Upload, enabled = !busy, compact = true)
                    PixieButton("Zurückholen", { importLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }, Modifier.weight(1f), kind = ButtonKind.Secondary, icon = PIcon.Download, enabled = !busy, compact = true)
                }
                AnimatedVisibility(note != null, enter = Pixie.motion.unfold, exit = Pixie.motion.foldUp) {
                    PText(note.orEmpty(), Pixie.type.footnote, color = c.textSecondary, modifier = Modifier.padding(start = Space.lg, end = Space.lg, bottom = Space.lg), overflow = androidx.compose.ui.text.style.TextOverflow.Clip)
                }
            }
            PText(
                "Die Datei enthält Gespräche, Personas, Gedächtnis, Projekte, Notizen und Aufgaben, aber bewusst keine Schlüssel.",
                Pixie.type.footnote, color = c.textTertiary, modifier = Modifier.padding(start = Space.lg, end = Space.lg, top = 10.dp),
            )
        }
        item {
            SectionLabel("Über Pixie")
            GroupCard {
                SettingRow("Version", icon = PIcon.Info, trailing = { PText(PcPaths.version, Pixie.type.numberSmall, color = c.textSecondary) })
                Hairline(Modifier.padding(start = 54.dp))
                SettingRow("Datenschutz", subtitle = "Keine Tracker, keine Werbung. Deine Nachrichten gehen nur an den KI-Anbieter, den du eingetragen hast.", icon = PIcon.Lock)
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    pendingImport?.let { u ->
        PixieSheet(onDismiss = { pendingImport = null }) { dismiss ->
            Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                PText("Sicherung zurückholen?", Pixie.type.title2)
                PText("Alle jetzigen Gespräche und Personas werden durch den Inhalt der Datei ersetzt. Das lässt sich nicht rückgängig machen.", Pixie.type.callout, color = c.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PixieButton("Abbrechen", dismiss, Modifier.weight(1f), kind = ButtonKind.Secondary)
                    PixieButton("Ersetzen", { vm.import(u); dismiss() }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun ProviderRow(
    id: String,
    hasKey: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    test: TestState,
    model: String,
    onModel: (String) -> Unit,
    onSave: (String) -> Unit,
    onRemove: () -> Unit,
    onTest: () -> Unit,
    onGetKey: (() -> Unit)?,
    /** Nur beim eigenen Anbieter: die Adresse der Schnittstelle. */
    address: String? = null,
    onAddress: (String) -> Boolean = { true },
) {
    val c = Pixie.colors
    var draft by rememberSaveable(id) { mutableStateOf("") }
    var modelDraft by rememberSaveable(id, model) { mutableStateOf(model) }
    var addressDraft by rememberSaveable(id, address) { mutableStateOf(address.orEmpty()) }
    var addressBad by remember { mutableStateOf(false) }
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, Pixie.motion.unfoldSpec(), label = "chev")
    Column {
        Row(
            Modifier.fillMaxWidth().pressable(pressedScale = 0.985f, onClick = onToggle).padding(horizontal = Space.lg, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            Box(Modifier.size(10.dp).background(if (hasKey) c.success else c.surface3, CircleShape))
            Column(Modifier.weight(1f)) {
                PText(ProviderIds.label(id), Pixie.type.body)
                PText(if (hasKey) "Schlüssel gespeichert" else providerBlurb(id), Pixie.type.footnote, color = c.textSecondary, maxLines = 2)
            }
            Box(Modifier.graphicsLayer { rotationZ = chevron }) { PIconView(PIcon.ChevronDown, c.textTertiary, size = 18.dp) }
        }
        AnimatedVisibility(expanded, enter = Pixie.motion.unfold, exit = Pixie.motion.foldUp) {
            Column(Modifier.padding(start = Space.lg, end = Space.lg, bottom = Space.lg), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (address != null) {
                    PixieTextField(addressDraft, { addressDraft = it; addressBad = false }, placeholder = "Adresse, z. B. https://api.anbieter.de/v1", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    if (addressBad) PText("Das ist keine sichere Adresse. Sie muss mit https beginnen.", Pixie.type.footnote, color = c.danger, maxLines = 2)
                }
                PixieTextField(
                    draft, { draft = it },
                    placeholder = if (hasKey) "•••••••• (zum Ersetzen neu einfügen)" else "Schlüssel hier einfügen",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                PixieTextField(modelDraft, { modelDraft = it }, placeholder = "Modell")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PixieButton(
                        "Testen", {
                            if (address != null && addressDraft.trim() != address && !onAddress(addressDraft)) { addressBad = true; return@PixieButton }
                            if (draft.isNotBlank()) { onSave(draft); draft = "" }
                            if (modelDraft.trim() != model) onModel(modelDraft)
                            onTest()
                        },
                        compact = true, loading = test is TestState.Running, enabled = draft.isNotBlank() || hasKey,
                    )
                    if (onGetKey != null) PixieButton("Schlüssel holen", onGetKey, kind = ButtonKind.Secondary, compact = true)
                    if (hasKey) PixieButton("Entfernen", onRemove, kind = ButtonKind.Ghost, accent = Accents.all[3], compact = true)
                }
                AnimatedVisibility(test is TestState.Ok || test is TestState.Fail, enter = Pixie.motion.unfold, exit = Pixie.motion.foldUp) {
                    val ok = test is TestState.Ok
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PIconView(if (ok) PIcon.Check else PIcon.Info, if (ok) c.success else c.danger, size = 18.dp)
                        PText(
                            when (test) { is TestState.Ok -> "Klappt: „${test.text}“"; is TestState.Fail -> test.text; else -> "" },
                            Pixie.type.footnote, Modifier.weight(1f), color = if (ok) c.success else c.danger,
                        )
                    }
                }
            }
        }
    }
}

