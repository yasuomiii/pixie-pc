package app.pixie.ui.screens

import app.pixie.util.runCatchingC

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.pixie.PixieApp
import app.pixie.actions.ExecResult
import app.pixie.data.ActionStatus
import app.pixie.data.ActionType
import app.pixie.data.MessageEntity
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieSheet
import app.pixie.ui.components.rememberCalendarRequest
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import kotlinx.coroutines.launch

/**
 * Freigabe direkt im Chat: Sobald Pixie etwas vorschlägt, das nach außen wirkt, erscheint ein Fenster mit der Vorschau.
 * Das Ergebnis wird im Chat festgehalten. "Später" lässt den Vorschlag in der Warteschlange.
 */
@Composable
fun ApprovalPopup(app: PixieApp, conversationId: String) {
    val c = Pixie.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val list by remember { app.repo.actions.observeAll() }.collectAsState(emptyList())
    var snoozed by remember { mutableStateOf(setOf<String>()) }
    var note by remember { mutableStateOf<String?>(null) }
    var needCal by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val next = list.firstOrNull { it.status == ActionStatus.PENDING && it.id !in snoozed } ?: return

    fun say(text: String) { scope.launch { app.repo.addMessage(MessageEntity(app.repo.newId(), conversationId, "assistant", text, provider = "Freigabe", createdAt = System.currentTimeMillis())) } }
    fun run(id: String, always: Boolean, title: String) {
        scope.launch {
            when (val r = app.actions.approve(id, always)) {
                is ExecResult.Done -> say("Erledigt: $title. ${r.message}")
                is ExecResult.Launch -> { say("Übergeben: $title. ${r.message}"); runCatchingC { ctx.startActivity(r.intent) }.onFailure { say("Ich finde kein Mailprogramm auf dem PC.") } }
                is ExecResult.Failed -> { note = r.message }
            }
        }
    }
    val askCalendar = rememberCalendarRequest { needCal?.let { (id, always) -> run(id, always, next.title) }; needCal = null }

    PixieSheet(onDismiss = { snoozed = snoozed + next.id; note = null }) { dismiss ->
        Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PText("Pixie möchte etwas tun", Pixie.type.title2)
            PText(ActionType.label(next.type).uppercase(), Pixie.type.caption2, color = c.textTertiary)
            Box(Modifier.fillMaxWidth().background(c.surface2, RoundedCornerShape(Radii.md)).padding(Space.md)) {
                PText(next.preview, Pixie.type.callout, Modifier.heightIn(max = 340.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()))
            }
            note?.let { PText(it, Pixie.type.footnote, color = c.danger, maxLines = 4) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixieButton("Erlauben", {
                    if (ActionType.needsCalendar(next.type) && !(app.calendar.canWrite() && app.calendar.canRead())) { needCal = next.id to false; askCalendar() } else run(next.id, false, next.title)
                }, Modifier.weight(1f), icon = PIcon.Check)
                PixieButton("Ablehnen", { scope.launch { app.actions.reject(next.id); say("Abgelehnt: ${next.title}.") } }, kind = ButtonKind.Secondary)
            }
            if (next.type !in ActionType.neverAlways) PixieButton("Immer erlauben für „${ActionType.label(next.type)}“", {
                if (ActionType.needsCalendar(next.type) && !(app.calendar.canWrite() && app.calendar.canRead())) { needCal = next.id to true; askCalendar() } else run(next.id, true, next.title)
            }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost, compact = true)
            PixieButton("Später entscheiden", { dismiss() }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost, compact = true)
            Spacer(Modifier.height(4.dp))
        }
    }
}
