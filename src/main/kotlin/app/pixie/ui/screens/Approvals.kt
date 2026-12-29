package app.pixie.ui.screens

import app.pixie.util.runCatchingC

import android.app.Application
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.actions.ExecResult
import app.pixie.data.ActionEntity
import app.pixie.data.ActionStatus
import app.pixie.data.ActionType
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.EmptyState
import app.pixie.ui.components.GroupCard
import app.pixie.ui.components.Hairline
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieSwitch
import app.pixie.ui.components.SettingRow
import app.pixie.ui.components.SubHeader
import app.pixie.ui.components.hairBorder
import app.pixie.ui.components.rememberCalendarRequest
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ApprovalsViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    val actions: StateFlow<List<ActionEntity>?> = pixie.repo.actions.observeAll()
        .map<List<ActionEntity>, List<ActionEntity>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val autoApprove = pixie.prefs.autoApprove
    val canWriteCalendar get() = pixie.calendar.canWrite() && pixie.calendar.canRead()

    fun approve(id: String, always: Boolean, onResult: (ExecResult) -> Unit) = viewModelScope.launch { onResult(pixie.actions.approve(id, always)) }
    fun reject(id: String) = viewModelScope.launch { pixie.actions.reject(id) }
    fun setAuto(type: String, on: Boolean) = pixie.prefs.setAutoApprove(type, on)
    fun clearDecided() = viewModelScope.launch { pixie.repo.actions.deleteDecided() }
}

@Composable
fun ApprovalsScreen(vm: ApprovalsViewModel, onBack: () -> Unit) {
    val c = Pixie.colors
    val list by vm.actions.collectAsState()
    val auto by vm.autoApprove.collectAsState()
    val ctx = LocalContext.current
    val notes = remember { mutableStateMapOf<String, String>() }
    var needCalendar by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    fun run(id: String, always: Boolean) {
        vm.approve(id, always) { r ->
            when (r) {
                is ExecResult.Done -> notes[id] = r.message
                is ExecResult.Launch -> { notes[id] = r.message; runCatchingC { ctx.startActivity(r.intent) }.onFailure { notes[id] = "Ich finde kein Mailprogramm auf dem PC." } }
                is ExecResult.Failed -> notes[id] = r.message
            }
        }
    }
    val askCalendar = rememberCalendarRequest { needCalendar?.let { (id, always) -> run(id, always) }; needCalendar = null }

    val pending = list?.filter { it.status == ActionStatus.PENDING }.orEmpty()
    val decided = list?.filter { it.status != ActionStatus.PENDING }.orEmpty()

    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubHeader("Freigaben", onBack)
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = 4.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "intro") {
                PText("Alles, was nach außen wirkt, zeige ich dir zuerst als Vorschau. Erst wenn du es erlaubst, passiert etwas. Bezahlen und Absenden bleiben bei dir.", Pixie.type.footnote, color = c.textSecondary)
            }
            if (pending.isEmpty()) item(key = "empty") {
                Box(Modifier.fillMaxWidth().padding(top = 16.dp), contentAlignment = Alignment.Center) {
                    EmptyState("Nichts wartet auf dich.", "Wenn ich einen Termin eintragen oder eine Mail vorbereiten will, landet die Vorschau hier.")
                }
            }
            items(pending, key = { it.id }) { a ->
                val shape = RoundedCornerShape(Radii.lg)
                Column(
                    Modifier.fillMaxWidth().animateItem().background(c.surface1, shape).hairBorder(c.line, shape).padding(Space.lg),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PIconView(if (a.type == ActionType.CALENDAR_EVENT) PIcon.Clock else PIcon.Note, c.textSecondary, size = 18.dp)
                        PText(ActionType.label(a.type).uppercase(), Pixie.type.caption2, color = c.textTertiary, maxLines = 1)
                    }
                    Box(Modifier.fillMaxWidth().background(c.surface2, RoundedCornerShape(Radii.md)).padding(Space.md)) {
                        // Immer vollständig: Was gelöscht oder verschickt wird, darf nie abgeschnitten sein.
                        PText(a.preview, Pixie.type.callout)
                    }
                    AnimatedVisibility(notes[a.id] != null, enter = Pixie.motion.unfold, exit = Pixie.motion.foldUp) {
                        PText(notes[a.id].orEmpty(), Pixie.type.footnote, color = c.danger, maxLines = 4)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PixieButton("Erlauben", {
                            if (ActionType.needsCalendar(a.type) && !vm.canWriteCalendar) { needCalendar = a.id to false; askCalendar() } else run(a.id, false)
                        }, Modifier.weight(1f), compact = true, icon = PIcon.Check)
                        PixieButton("Ablehnen", { vm.reject(a.id) }, kind = ButtonKind.Secondary, compact = true)
                    }
                    if (a.type !in ActionType.neverAlways) PixieButton("Immer erlauben für „${ActionType.label(a.type)}“", {
                        if (ActionType.needsCalendar(a.type) && !vm.canWriteCalendar) { needCalendar = a.id to true; askCalendar() } else run(a.id, true)
                    }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost, compact = true)
                }
            }
            item(key = "policy") {
                Column {
                    PText("ALLGEMEINE ERLAUBNISSE", Pixie.type.caption2, Modifier.padding(start = 4.dp, bottom = 8.dp, top = 8.dp), color = c.textTertiary)
                    GroupCard {
                        ActionType.all.forEachIndexed { i, t ->
                            if (i > 0) Hairline(Modifier.padding(start = Space.lg))
                            SettingRow(
                                ActionType.label(t), subtitle = if (t in auto) "Pixie darf das ohne Nachfrage tun." else "Pixie fragt jedes Mal nach.",
                                trailing = { PixieSwitch(t in auto, { vm.setAuto(t, it) }) },
                            )
                        }
                    }
                }
            }
            if (decided.isNotEmpty()) {
                item(key = "hist") { PText("ENTSCHIEDEN", Pixie.type.caption2, Modifier.padding(start = 4.dp, top = 8.dp), color = c.textTertiary) }
                items(decided.take(30), key = { "d" + it.id }) { a ->
                    val shape = RoundedCornerShape(Radii.md)
                    val ok = a.status == ActionStatus.DONE
                    Row(
                        Modifier.fillMaxWidth().background(c.surface1, shape).hairBorder(c.line, shape).padding(Space.md),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PIconView(if (ok) PIcon.Check else PIcon.Close, if (ok) c.success else c.textTertiary, size = 18.dp)
                        Column(Modifier.weight(1f)) {
                            PText(a.title, Pixie.type.callout, maxLines = 1)
                            PText((a.result ?: "") + " · " + SimpleDateFormat("d. MMM HH:mm", Locale.GERMAN).format(Date(a.decidedAt ?: a.createdAt)), Pixie.type.footnote, color = c.textSecondary, maxLines = 1)
                        }
                    }
                }
                item(key = "clear") { PixieButton("Verlauf aufräumen", { vm.clearDecided() }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, compact = true) }
            }
        }
    }
}
