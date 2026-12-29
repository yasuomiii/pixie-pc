package app.pixie.ui.screens

import android.app.Application
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.ai.AiException
import app.pixie.local.AccessCheck
import app.pixie.local.DownloadState
import app.pixie.local.LocalCatalog
import app.pixie.local.LocalModel
import app.pixie.local.LocalModels
import app.pixie.local.ModelFit
import app.pixie.local.Phase
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.ChipScroller
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieChip
import app.pixie.ui.components.PixieProgressBar
import app.pixie.ui.components.PixieProgressRing
import app.pixie.ui.components.PixieSwitch
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.components.SubHeader
import app.pixie.ui.components.hairBorder
import app.pixie.ui.components.pressable
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface CheckUi {
    data object Idle : CheckUi
    data object Running : CheckUi
    class Result(val ok: Boolean, val text: String) : CheckUi
}

class LocalViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    val models = pixie.localModels
    val prefs = pixie.prefs
    val inMemory: StateFlow<String?> = pixie.localLlm.loaded
    fun unload() = pixie.localLlm.release()
    val download: StateFlow<DownloadState> = models.state
    val tokenSaved: StateFlow<Set<String>> = pixie.secure.present

    private val _check = MutableStateFlow<CheckUi>(CheckUi.Idle)
    val check: StateFlow<CheckUi> = _check
    private val _test = MutableStateFlow<CheckUi>(CheckUi.Idle)
    val test: StateFlow<CheckUi> = _test
    private val _tick = MutableStateFlow(0)
    val tick: StateFlow<Int> = _tick

    fun refresh() { _tick.value++ }

    class ImportDone(val model: LocalModel, val canDeleteOriginal: Boolean)
    private val _lastImport = MutableStateFlow<ImportDone?>(null)
    val lastImport: StateFlow<ImportDone?> = _lastImport
    private var originalUri: android.net.Uri? = null

    fun importModel(uri: android.net.Uri) {
        _lastImport.value = null
        models.setImportState(DownloadState(null, 0, 0, Phase.Running))
        viewModelScope.launch {
            val r = models.importModel(uri) { d, t -> models.setImportState(DownloadState(null, d, t, Phase.Running)) }
            when (r) {
                is LocalModels.ImportResult.Ok -> { originalUri = uri; models.setImportState(DownloadState()); _lastImport.value = ImportDone(r.model, r.canDeleteOriginal); refresh() }
                is LocalModels.ImportResult.Failed -> models.setImportState(DownloadState(null, 0, 0, Phase.Failed, r.text))
            }
        }
    }

    fun deleteOriginal() { val u = originalUri ?: return; viewModelScope.launch { models.deleteOriginal(u); originalUri = null; _lastImport.value = _lastImport.value?.let { ImportDone(it.model, false) } } }
    fun keepOriginal() { originalUri = null; _lastImport.value = _lastImport.value?.let { ImportDone(it.model, false) } }

    fun saveAndCheck(token: String, m: LocalModel) {
        if (token.isNotBlank()) pixie.secure.set(LocalModels.SECRET, token)
        val t = pixie.secure.get(LocalModels.SECRET)
        if (t.isEmpty()) { _check.value = CheckUi.Result(false, "Bitte erst den Zugangsschlüssel einfügen."); return }
        _check.value = CheckUi.Running
        viewModelScope.launch {
            _check.value = when (val r = models.checkAccess(t, m)) {
                AccessCheck.Ok -> CheckUi.Result(true, "Alles klar: Schlüssel und Lizenz passen.")
                AccessCheck.BadToken -> CheckUi.Result(false, "Der Schlüssel wird nicht akzeptiert. Hast du ihn komplett kopiert und den Typ „Read“ gewählt?")
                AccessCheck.NoLicense -> CheckUi.Result(false, "Der Schlüssel ist gut, aber die Gemma-Lizenz ist noch nicht angenommen. Öffne die Modellseite (Schritt 1) und bestätige dort die Nutzungsbedingungen.")
                AccessCheck.Offline -> CheckUi.Result(false, "Kein Netz. Versuch es gleich nochmal.")
                is AccessCheck.Other -> CheckUi.Result(false, r.text)
            }
        }
    }

    fun start(m: LocalModel, wifiOnly: Boolean) = models.enqueue(m, allowMetered = !wifiOnly)
    fun cancel(m: LocalModel) = models.cancel(m)
    val meaningDownload: StateFlow<DownloadState> = models.meaningState
    fun deleteMeaning() = viewModelScope.launch { pixie.recall.index.clear(); models.file(LocalCatalog.meaning).delete(); refresh() }
    fun delete(m: LocalModel) { models.delete(m); _lastImport.value = null; refresh() }

    fun setMode(local: Boolean) = prefs.setMode(if (local) "local" else "cloud")

    fun runTest() {
        _test.value = CheckUi.Running
        viewModelScope.launch {
            val t0 = System.currentTimeMillis()
            val r = pixie.engine.test("local")
            _test.value = r.fold(
                { CheckUi.Result(true, "„$it“ (${(System.currentTimeMillis() - t0) / 1000.0} s)") },
                { CheckUi.Result(false, (it as? AiException)?.friendly() ?: "Das hat nicht geklappt.") },
            )
        }
    }
}

@Composable
fun LocalScreen(vm: LocalViewModel, onBack: () -> Unit) {
    val c = Pixie.colors
    val uri = LocalUriHandler.current
    val dl by vm.download.collectAsState()
    val check by vm.check.collectAsState()
    val test by vm.test.collectAsState()
    val saved by vm.tokenSaved.collectAsState()
    val mode by vm.prefs.mode.collectAsState()
    val selectedId by vm.prefs.localModel.collectAsState()
    val fallback by vm.prefs.localFallback.collectAsState()
    val cloudBg by vm.prefs.cloudForBackground.collectAsState()
    val backend by vm.prefs.localBackend.collectAsState()
    val tick by vm.tick.collectAsState()
    val inMemory by vm.inMemory.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val totalMem = remember { ModelFit.memory().totalMem }
    val importUi by vm.models.importState.collectAsState()
    val lastImport by vm.lastImport.collectAsState()
    val allModels = remember(tick, dl, selectedId, importUi) { vm.models.allModels() }
    val model = remember(allModels, selectedId) { vm.models.find(selectedId) ?: LocalCatalog.gemma1b }
    val ready = remember(dl, tick, selectedId) { vm.models.isReady(model) }
    var token by rememberSaveable { mutableStateOf("") }
    var wifiOnly by rememberSaveable { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf(false) }
    val acc = Accents.all[4]
    val busy = dl.phase == Phase.Running || dl.phase == Phase.Waiting || dl.phase == Phase.Verifying

    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubHeader("Lokal auf dem PC", onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Space.screen),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Card {
                PText("Pixie ohne Internet", Pixie.type.headline)
                PText("Ein Modell läuft direkt auf deinem PC und benutzt dieselben Werkzeuge wie die Cloud. Für Websuche und Browser braucht es Internet. Bei langen Aufgaben ist es schwächer als Gemini. Bilder verstehen die Gemma-4-Modelle. Nach fünf Minuten ohne Frage gibt Pixie den Arbeitsspeicher wieder frei.", Pixie.type.footnote, color = c.textSecondary)
            }

            PText("MODELL", Pixie.type.caption2, Modifier.padding(start = 4.dp), color = c.textTertiary)
            allModels.forEach { m ->
                val sel = m.id == model.id
                val shape = RoundedCornerShape(Radii.lg)
                Row(
                    Modifier.fillMaxWidth().pressable(pressedScale = 0.985f, haptic = true, onClick = { if (!busy) vm.prefs.setLocalModel(m.id) })
                        .background(c.surface1, shape).hairBorder(if (sel) acc.a.copy(alpha = 0.8f) else c.line, shape, if (sel) 1.dp else 0.5.dp).padding(Space.lg),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        PText(m.title + if (m.id == LocalCatalog.gemma1b.id) "  (klein, mit Anleitung)" else "", Pixie.type.headline, maxLines = 2)
                        PText(m.blurb, Pixie.type.footnote, color = c.textSecondary, maxLines = 3)
                        PText(m.sizeLabel + (if (vm.models.isReady(m)) " · auf dem PC" else "") + (if (inMemory == vm.models.file(m).absolutePath) " · im Arbeitsspeicher" else ""), Pixie.type.numberSmall, color = c.textTertiary)
                        val fit = ModelFit.check(m.bytes, totalMem)
                        PText(ModelFit.label(m.bytes, totalMem), Pixie.type.footnote, color = if (fit == ModelFit.Fit.TOO_BIG) c.danger else c.textTertiary, maxLines = 3)
                    }
                    if (sel) PIconView(PIcon.Check, acc.a, size = 22.dp, strokeWidth = 2.4f)
                }
            }

            // Eigene Modelldatei übernehmen
            val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.importModel(u) }
            Card {
                PText("Eigene Modelldatei", Pixie.type.headline)
                PText("Du hast schon ein Modell auf dem PC, als .gguf, .litertlm oder .task? Wähl die Datei aus, ich kopiere sie einmal in den App-Speicher. Das dauert ein bis zwei Minuten und braucht kurz doppelt so viel Platz.", Pixie.type.footnote, color = c.textSecondary)
                if (importUi.phase == Phase.Running) {
                    PixieProgressBar(importUi.fraction, accent = acc)
                    PText("Kopiere … ${importUi.done / 1_000_000} von ${importUi.total / 1_000_000} MB", Pixie.type.numberSmall, color = c.textSecondary)
                } else PixieButton("Datei auswählen", { pick.launch(arrayOf("*/*")) }, kind = ButtonKind.Secondary, compact = true, icon = PIcon.File)
                importUi.message?.let { if (importUi.phase == Phase.Failed) PText(it, Pixie.type.footnote, color = c.danger, maxLines = 5) }
                lastImport?.let { r ->
                    PText("„${r.model.title}“ ist übernommen und ausgewählt.", Pixie.type.footnote, color = c.success)
                    if (r.canDeleteOriginal) {
                        PText("Das Original liegt noch in deinen Dateien (${r.model.sizeLabel}). Soll ich es löschen, damit du den Platz nicht doppelt belegst?", Pixie.type.footnote, color = c.textSecondary, maxLines = 4)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PixieButton("Original löschen", { vm.deleteOriginal() }, compact = true, kind = ButtonKind.Danger)
                            PixieButton("Behalten", { vm.keepOriginal() }, compact = true, kind = ButtonKind.Secondary)
                        }
                    }
                }
            }

            if (!ready && !model.isCustom && model.gated) {
                StepCard(1, "Lizenz annehmen", done = check.let { it is CheckUi.Result && it.ok }) {
                    PText("Gemma ist ein Google-Modell mit eigenen Nutzungsbedingungen. Die musst du einmal bestätigen, das geht nur auf der Seite von Hugging Face (kostenloses Konto).", Pixie.type.footnote, color = c.textSecondary)
                    NumberedLine("1", "Tippe unten auf „Modellseite öffnen“ und melde dich an oder erstelle ein Konto.")
                    NumberedLine("2", "Auf der Seite erscheint ein Kasten mit den Gemma-Bedingungen. Lies sie und tippe auf „Acknowledge license“ (bestätigen).")
                    PixieButton("Modellseite öffnen", { uri.openUri(model.page) }, kind = ButtonKind.Secondary, compact = true, icon = PIcon.Link)
                }
                StepCard(2, "Zugangsschlüssel erstellen", done = check.let { it is CheckUi.Result && it.ok }) {
                    PText("Mit einem Schlüssel darf Pixie die Datei für dich laden. Er liegt verschlüsselt nur auf diesem PC.", Pixie.type.footnote, color = c.textSecondary, maxLines = 4)
                    NumberedLine("1", "Tippe auf „Schlüssel-Seite öffnen“ und dann auf „Create new token“.")
                    NumberedLine("2", "Wähle als Typ „Read“, gib einen Namen wie „Pixie“ ein und tippe auf „Create token“.")
                    NumberedLine("3", "Kopiere den langen Text (beginnt mit „hf_“) und füge ihn unten ein.")
                    PixieButton("Schlüssel-Seite öffnen", { uri.openUri("https://huggingface.co/settings/tokens/new?tokenType=read") }, kind = ButtonKind.Secondary, compact = true, icon = PIcon.Link)
                    PixieTextField(
                        token, { token = it.trim() },
                        placeholder = if (LocalModels.SECRET in saved) "•••••••• (gespeichert, zum Ersetzen neu einfügen)" else "hf_…",
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    PixieButton("Speichern und prüfen", { vm.saveAndCheck(token, model); token = "" }, compact = true, loading = check is CheckUi.Running, enabled = token.isNotBlank() || LocalModels.SECRET in saved)
                    (check as? CheckUi.Result)?.let { r -> ResultLine(r) }
                }
            }

            if (ready || !model.isCustom) StepCard(if (ready) 0 else if (model.gated) 3 else 1, if (ready) "Modell auf dem PC" else "Herunterladen", done = ready) {
                AnimatedContent(
                    targetState = if (ready) 2 else if (busy || dl.phase == Phase.Failed) 1 else 0,
                    transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) }, label = "dlState",
                ) { st ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when (st) {
                            0 -> {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        PText("Nur im WLAN laden", Pixie.type.body)
                                        PText("Die Datei ist ${model.sizeLabel} groß. Ohne WLAN wartet Pixie, bis eins da ist.", Pixie.type.footnote, color = c.textSecondary, maxLines = 3)
                                    }
                                    PixieSwitch(wifiOnly, { wifiOnly = it })
                                }
                                val ok = !model.gated || (check as? CheckUi.Result)?.ok == true
                                PixieButton("Herunterladen (${model.sizeLabel})", { vm.start(model, wifiOnly) }, Modifier.fillMaxWidth(), icon = PIcon.Download, accent = acc, enabled = ok && ModelFit.check(model.bytes, totalMem) != ModelFit.Fit.TOO_BIG)
                                if (!ok) PText("Erst Schritt 1 und 2 erledigen und prüfen lassen.", Pixie.type.footnote, color = c.textTertiary)
                            }
                            1 -> {
                                val running = dl.phase != Phase.Failed
                                PixieProgressBar(dl.fraction, accent = acc)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (running) PixieProgressRing(null, 18.dp, 2.dp, acc.a)
                                    PText(
                                        when (dl.phase) {
                                            Phase.Waiting -> dl.message ?: "Startet gleich …"
                                            Phase.Verifying -> "Ich prüfe die Datei …"
                                            Phase.Failed -> dl.message ?: "Das hat nicht geklappt."
                                            else -> "${dl.done / 1_000_000} von ${dl.total / 1_000_000} MB"
                                        },
                                        Pixie.type.numberSmall, Modifier.weight(1f), color = if (dl.phase == Phase.Failed) c.danger else c.textSecondary,
                                    )
                                    if (dl.phase == Phase.Running) PText("${(dl.fraction * 100).toInt()} %", Pixie.type.numberSmall, color = c.text)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (running) PixieButton("Pausieren", { vm.cancel(model) }, kind = ButtonKind.Secondary, compact = true)
                                    else PixieButton("Nochmal versuchen", { vm.start(model, wifiOnly) }, compact = true, accent = acc, icon = PIcon.Refresh)
                                }
                                PText("Du kannst die App schließen. Das Laden geht im Hintergrund weiter und macht nach einem Abbruch an derselben Stelle weiter.", Pixie.type.footnote, color = c.textTertiary, maxLines = 3)
                            }
                            else -> {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PIconView(PIcon.Check, c.success, size = 20.dp, strokeWidth = 2.4f)
                                    PText("${model.title} ist bereit.", Pixie.type.body, color = c.text)
                                }
                                PixieButton("Kurz testen", { vm.runTest() }, kind = ButtonKind.Secondary, compact = true, loading = test is CheckUi.Running, icon = PIcon.Sparkles)
                                (test as? CheckUi.Result)?.let { ResultLine(it) }
                                if (inMemory != null) PixieButton("Arbeitsspeicher freigeben", { vm.unload() }, kind = ButtonKind.Secondary, compact = true)
                            }
                        }
                    }
                }
            }

            if (ready) {
                Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            PText("Lokal-Modus benutzen", Pixie.type.body)
                            PText("Alle Antworten kommen dann vom PC, auch ohne Netz.", Pixie.type.footnote, color = c.textSecondary, maxLines = 3)
                        }
                        PixieSwitch(mode == "local", { vm.setMode(it) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            PText("Offline-Reserve", Pixie.type.body)
                            PText("Im Cloud-Modus antwortet das lokale Modell, wenn kein Netz da ist oder alle Anbieter ausfallen.", Pixie.type.footnote, color = c.textSecondary, maxLines = 4)
                        }
                        PixieSwitch(fallback, vm.prefs::setLocalFallback)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            PText("Cloud für Hintergrundaufgaben", Pixie.type.body)
                            PText("Aus: Morgenübersicht, Wach-Runde, Gedächtnis und automatische Aufgaben laufen nur lokal. Termine, Aufgaben und Gedächtnis gehen dann nicht ohne dein Okay an einen Cloud-Anbieter.", Pixie.type.footnote, color = c.textSecondary, maxLines = 5)
                        }
                        PixieSwitch(cloudBg, vm.prefs::setCloudForBackground)
                    }
                    if (model.file.endsWith(".gguf")) PText("GGUF-Modelle rechnen immer auf dem Prozessor.", Pixie.type.footnote, color = c.textTertiary)
                    else PText("Rechenweg", Pixie.type.subhead, color = c.textSecondary)
                    if (!model.file.endsWith(".gguf")) ChipScroller {
                        listOf("auto" to "Automatisch", "gpu" to "Grafikchip", "cpu" to "Prozessor").forEach { (k, l) -> PixieChip(l, backend == k, { vm.prefs.setLocalBackend(k); vm.refresh() }) }
                    }
                    if (!model.file.endsWith(".gguf")) PText("Wenn das Modell Probleme macht, probiere „Prozessor“.", Pixie.type.footnote, color = c.textTertiary)
                }
                AnimatedContent(confirmDelete, transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) }, label = "delModel") { sure ->
                    if (!sure) PixieButton("Modell vom PC löschen", { confirmDelete = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Danger, icon = PIcon.Trash)
                    else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PixieButton("Behalten", { confirmDelete = false }, Modifier.weight(1f), kind = ButtonKind.Secondary)
                        PixieButton("Ja, löschen", { vm.delete(model); vm.setMode(false); confirmDelete = false }, Modifier.weight(1f), kind = ButtonKind.Danger)
                    }
                }
            }
            MeaningCard(vm, wifiOnly, tick)
            Spacer(Modifier.height(24.dp).navigationBarsPadding())
        }
    }
}

/** Zusatzmodell für die Suche nach Bedeutung. */
@Composable
private fun MeaningCard(vm: LocalViewModel, wifiOnly: Boolean, tick: Int) {
    val c = Pixie.colors
    val m = LocalCatalog.meaning
    val dl by vm.meaningDownload.collectAsState()
    val ready = remember(dl, tick) { vm.models.isReady(m) }
    val busy = dl.phase == Phase.Running || dl.phase == Phase.Waiting || dl.phase == Phase.Verifying
    Card {
        PText(m.title, Pixie.type.headline)
        PText(m.blurb + " Läuft nur auf dem PC und ist nur beim Suchen kurz im Arbeitsspeicher.", Pixie.type.footnote, color = c.textSecondary, maxLines = 5)
        when {
            ready -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PIconView(PIcon.Check, c.success, size = 20.dp, strokeWidth = 2.4f)
                    PText("Bereit (${m.sizeLabel})", Pixie.type.body, Modifier.weight(1f))
                }
                PixieButton("Entfernen", { vm.deleteMeaning() }, kind = ButtonKind.Secondary, compact = true)
            }
            busy -> {
                PixieProgressBar(dl.fraction, accent = Accents.all[4])
                PText(if (dl.phase == Phase.Waiting) dl.message ?: "Startet gleich …" else if (dl.phase == Phase.Verifying) "Ich prüfe die Datei …" else "${dl.done / 1_000_000} von ${dl.total / 1_000_000} MB", Pixie.type.numberSmall, color = c.textSecondary)
                PixieButton("Pausieren", { vm.cancel(m) }, kind = ButtonKind.Secondary, compact = true)
            }
            else -> {
                if (dl.phase == Phase.Failed) PText(dl.message ?: "Das hat nicht geklappt.", Pixie.type.footnote, color = c.danger, maxLines = 3)
                PixieButton("Herunterladen (${m.sizeLabel})", { vm.start(m, wifiOnly) }, compact = true, icon = PIcon.Download, accent = Accents.all[4])
                if (wifiOnly) PText("Lädt nur im WLAN.", Pixie.type.footnote, color = c.textTertiary)
            }
        }
    }
}

@Composable
private fun Card(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val c = Pixie.colors
    val shape = RoundedCornerShape(Radii.lg)
    Column(Modifier.fillMaxWidth().background(c.surface1, shape).hairBorder(c.line, shape).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
private fun StepCard(n: Int, title: String, done: Boolean, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val c = Pixie.colors
    Card {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (n > 0) Box(Modifier.size(26.dp).background(if (done) c.success else c.surface3, CircleShape), contentAlignment = Alignment.Center) {
                if (done) PIconView(PIcon.Check, androidx.compose.ui.graphics.Color(0xFF0A0A10), size = 15.dp, strokeWidth = 2.6f) else PText("$n", Pixie.type.numberSmall, color = c.text)
            }
            PText(title, Pixie.type.headline, Modifier.weight(1f), maxLines = 1)
        }
        content()
    }
}

@Composable
private fun NumberedLine(n: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PText("$n.", Pixie.type.footnote.copy(fontFeatureSettings = "tnum"), color = Pixie.colors.textTertiary)
        PText(text, Pixie.type.footnote, Modifier.weight(1f))
    }
}

@Composable
private fun ResultLine(r: CheckUi.Result) {
    val c = Pixie.colors
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PIconView(if (r.ok) PIcon.Check else PIcon.Info, if (r.ok) c.success else c.danger, size = 18.dp)
        PText(r.text, Pixie.type.footnote, Modifier.weight(1f), color = if (r.ok) c.success else c.danger)
    }
}
