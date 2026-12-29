package app.pixie.ui.screens

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import app.pixie.modules.ModuleIds
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.components.SubHeader
import app.pixie.ui.components.hairBorder
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class ModulesViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    val present: StateFlow<Set<String>> = pixie.secure.present
    private val _result = MutableStateFlow<Map<String, Pair<Boolean, String>>>(emptyMap())
    val result: StateFlow<Map<String, Pair<Boolean, String>>> = _result
    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy

    fun connect(id: String, token: String) {
        if (token.isNotBlank()) pixie.secure.set(id, token)
        _busy.value = id
        viewModelScope.launch {
            val r = try {
                val who = if (id == ModuleIds.NOTION) pixie.modules.notionTest() else pixie.modules.slackTest()
                true to "Verbunden: $who"
            } catch (e: AiException) {
                false to (e.detail.ifBlank { e.friendly() })
            } catch (e: Exception) {
                false to "Das hat nicht geklappt."
            }
            _result.value = _result.value + (id to r)
            _busy.value = null
        }
    }

    fun disconnect(id: String) { pixie.secure.set(id, ""); _result.value = _result.value - id }
}

@Composable
fun ModulesScreen(vm: ModulesViewModel, onBack: () -> Unit) {
    val c = Pixie.colors
    val present by vm.present.collectAsState()
    val results by vm.result.collectAsState()
    val busy by vm.busy.collectAsState()
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubHeader("Zusatzmodule", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PText("Jedes Modul hat seinen eigenen Zugang. Du gibst Pixie einen Schlüssel (Token) des Dienstes, er liegt verschlüsselt nur auf diesem PC. Lesen darf Pixie sofort, Schreiben (Seite anlegen, Nachricht senden) landet immer zuerst unter Freigaben.", Pixie.type.footnote, color = c.textSecondary)
            ModuleCard(
                id = ModuleIds.NOTION, title = "Notion", accent = 1, connected = ModuleIds.NOTION in present, busy = busy == ModuleIds.NOTION, result = results[ModuleIds.NOTION],
                steps = listOf(
                    "Tippe auf „Integrationen öffnen“ und dann auf „Neue Integration“. Name zum Beispiel „Pixie“.",
                    "Kopiere den „Internal Integration Secret“ (beginnt mit „ntn_“ oder „secret_“) und füge ihn unten ein.",
                    "Öffne in Notion eine Seite, tippe oben rechts auf die drei Punkte → „Verbindungen“ und füge „Pixie“ hinzu. Nur diese Seiten sieht Pixie.",
                ),
                linkLabel = "Integrationen öffnen", onLink = { uri.openUri("https://www.notion.so/profile/integrations") },
                onConnect = { vm.connect(ModuleIds.NOTION, it) }, onDisconnect = { vm.disconnect(ModuleIds.NOTION) },
            )
            ModuleCard(
                id = ModuleIds.SLACK, title = "Slack", accent = 3, connected = ModuleIds.SLACK in present, busy = busy == ModuleIds.SLACK, result = results[ModuleIds.SLACK],
                steps = listOf(
                    "Tippe auf „Slack-Apps öffnen“, dann „Create New App“ → „From scratch“ und wähle deinen Arbeitsbereich.",
                    "Unter „OAuth & Permissions“ bei „Bot Token Scopes“ ergänzen: chat:write, channels:read, channels:history, groups:read, groups:history.",
                    "Auf „Install to Workspace“ tippen und den „Bot User OAuth Token“ (beginnt mit „xoxb-“) hier einfügen.",
                    "Schreib in jedem Kanal, den Pixie nutzen soll: /invite @Pixie",
                ),
                linkLabel = "Slack-Apps öffnen", onLink = { uri.openUri("https://api.slack.com/apps") },
                onConnect = { vm.connect(ModuleIds.SLACK, it) }, onDisconnect = { vm.disconnect(ModuleIds.SLACK) },
            )
            Spacer(Modifier.height(24.dp).navigationBarsPadding())
        }
    }
}

@Composable
private fun ModuleCard(
    id: String, title: String, accent: Int, connected: Boolean, busy: Boolean, result: Pair<Boolean, String>?,
    steps: List<String>, linkLabel: String, onLink: () -> Unit, onConnect: (String) -> Unit, onDisconnect: () -> Unit,
) {
    val c = Pixie.colors
    val acc = Accents.byId(accent)
    var token by rememberSaveable(id) { mutableStateOf("") }
    val shape = RoundedCornerShape(Radii.lg)
    Column(Modifier.fillMaxWidth().background(c.surface1, shape).hairBorder(if (connected) c.success.copy(alpha = 0.5f) else c.line, shape).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(36.dp).background(acc.brush, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) { PText(title.take(1), Pixie.type.headline, color = androidx.compose.ui.graphics.Color(0xFF0A0A10)) }
            PText(title, Pixie.type.headline, Modifier.weight(1f))
            Box(Modifier.size(10.dp).background(if (connected) c.success else c.surface3, CircleShape))
            PText(if (connected) "Verbunden" else "Aus", Pixie.type.footnote, color = c.textSecondary)
        }
        if (!connected) {
            steps.forEachIndexed { i, t ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PText("${i + 1}.", Pixie.type.footnote.copy(fontFeatureSettings = "tnum"), color = c.textTertiary)
                    PText(t, Pixie.type.footnote, Modifier.weight(1f))
                }
            }
            PixieButton(linkLabel, onLink, kind = ButtonKind.Secondary, compact = true, icon = PIcon.Link)
            PixieTextField(token, { token = it.trim() }, placeholder = "Schlüssel hier einfügen", visualTransformation = PasswordVisualTransformation())
            PixieButton("Verbinden und prüfen", { onConnect(token); token = "" }, compact = true, loading = busy, enabled = token.isNotBlank(), accent = acc)
        } else {
            PText(if (id == ModuleIds.NOTION) "Pixie kann jetzt Notion-Seiten suchen und lesen und neue Seiten (nach deiner Freigabe) anlegen." else "Pixie kann jetzt Kanäle und Nachrichten lesen und Nachrichten (nach deiner Freigabe) senden.", Pixie.type.footnote, color = c.textSecondary, maxLines = 4)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixieButton("Erneut prüfen", { onConnect("") }, kind = ButtonKind.Secondary, compact = true, loading = busy)
                PixieButton("Trennen", onDisconnect, kind = ButtonKind.Danger, compact = true)
            }
        }
        result?.let { (ok, text) ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PIconView(if (ok) PIcon.Check else PIcon.Info, if (ok) c.success else c.danger, size = 18.dp)
                PText(text, Pixie.type.footnote, Modifier.weight(1f), color = if (ok) c.success else c.danger)
            }
        }
    }
}
