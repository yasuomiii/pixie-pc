package app.pixie.ui.screens

import android.app.Application
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.data.LogEntity
import app.pixie.data.LogKind
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.ChipScroller
import app.pixie.ui.components.EmptyState
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieChip
import app.pixie.ui.components.SubHeader
import app.pixie.ui.components.shimmer
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class ActivityViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as PixieApp).repo
    val entries: StateFlow<List<LogEntity>?> = repo.log.observe()
        .map<List<LogEntity>, List<LogEntity>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun clear() = viewModelScope.launch { repo.log.deleteAll() }
}

private fun iconFor(kind: String) = when (kind) {
    LogKind.TOOL -> PIcon.Sparkles
    LogKind.ACTION -> PIcon.Shield
    LogKind.REMINDER -> PIcon.Clock
    LogKind.SHARE -> PIcon.Download
    else -> PIcon.Info
}

@Composable
fun ActivityScreen(vm: ActivityViewModel, onBack: () -> Unit) {
    val c = Pixie.colors
    val entries by vm.entries.collectAsState()
    var filter by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    val kinds = listOf(null, LogKind.ACTION, LogKind.TOOL, LogKind.REMINDER)
    val shown = remember(entries, filter) { entries?.filter { kinds[filter] == null || it.kind == kinds[filter] } }
    val zone = ZoneId.systemDefault()
    val grouped = remember(shown) { shown?.groupBy { Instant.ofEpochMilli(it.ts).atZone(zone).toLocalDate() }?.toList() }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubHeader("Aktivität", onBack)
        Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PText("Alles, was Pixie getan hat oder tun wollte, zum Nachlesen.", Pixie.type.footnote, color = c.textSecondary)
            ChipScroller {
                listOf("Alles", "Aktionen", "Werkzeuge", "Erinnerungen").forEachIndexed { i, l -> PixieChip(l, filter == i, { filter = i }) }
            }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = 12.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val g = grouped
            when {
                g == null -> items(5, key = { "sk$it" }) { Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).height(44.dp).shimmer(RoundedCornerShape(Radii.md))) }
                g.isEmpty() -> item(key = "empty") { Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) { EmptyState("Noch nichts passiert.", "Sobald ich etwas für dich tue, steht es hier.") } }
                else -> {
                    g.forEach { (day, list) ->
                        item(key = "day-$day") {
                            val today = LocalDate.now(zone)
                            val label = when (day) { today -> "Heute"; today.minusDays(1) -> "Gestern"; else -> day.format(DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN)) }
                            PText(label.uppercase(), Pixie.type.caption2, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp), color = c.textTertiary)
                        }
                        items(list, key = { it.id }) { e ->
                            Row(Modifier.fillMaxWidth().animateItem().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                                Box(Modifier.padding(top = 2.dp)) {
                                    PIconView(iconFor(e.kind), when (e.status) { "fehler" -> c.danger; "wartet" -> androidx.compose.ui.graphics.Color(0xFFFFB454); "abgelehnt" -> c.textTertiary; else -> c.textSecondary }, size = 18.dp)
                                }
                                Column(Modifier.weight(1f)) {
                                    PText(e.text, Pixie.type.callout, maxLines = 3)
                                    PText(DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(e.ts).atZone(zone)) + if (e.status != "ok") " · ${e.status.replaceFirstChar { it.uppercase() }}" else "", Pixie.type.numberSmall, color = c.textTertiary)
                                }
                            }
                        }
                    }
                    item(key = "clear") {
                        AnimatedContent(confirm, transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) }, label = "clearLog") { sure ->
                            Box(Modifier.padding(top = 20.dp)) {
                                if (!sure) PixieButton("Protokoll leeren", { confirm = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = PIcon.Trash, compact = true)
                                else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    PixieButton("Behalten", { confirm = false }, Modifier.weight(1f), kind = ButtonKind.Secondary, compact = true)
                                    PixieButton("Ja, leeren", { vm.clear(); confirm = false }, Modifier.weight(1f), kind = ButtonKind.Danger, compact = true)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
