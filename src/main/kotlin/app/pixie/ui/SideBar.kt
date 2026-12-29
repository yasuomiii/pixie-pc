package app.pixie.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import app.pixie.PixieApp
import app.pixie.pc.PcFeatures
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieAvatar
import app.pixie.ui.components.pressable
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie

/** Breites Fenster: Navigation links statt unten. */
val LocalWide = compositionLocalOf { false }

/** Holt ein ViewModel, das nur die App braucht. */
@Composable
inline fun <reified T : ViewModel> appViewModel(): T {
    val app = LocalContext.current.applicationContext as Application
    return viewModel { T::class.java.getConstructor(Application::class.java).newInstance(app) }
}

private class Entry(val icon: PIcon, val title: String, val route: String)

/** Die Seitenleiste am PC. Dieselben Bereiche wie die untere Leiste und das Menü der Handy-App. */
@Composable
fun SideBar(app: PixieApp, tab: Int, route: String?, onTab: (Int) -> Unit, onOpen: (String) -> Unit) {
    val c = Pixie.colors
    val name by app.prefs.agentName.collectAsState()
    val pending by remember { app.repo.actions.observePendingCount() }.collectAsState(0)
    val onMain = route == null || route == "main"
    Row(Modifier.width(236.dp).fillMaxHeight().background(c.surface1)) {
        Column(
            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(Modifier.padding(start = 6.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PixieAvatar(30.dp, accent = Accents.all[0], glow = false)
                PText(name, Pixie.type.headline, maxLines = 1)
            }
            listOf(PIcon.Chat to "Chat", PIcon.Tasks to "Aufgaben", PIcon.Check to "Ziele", PIcon.Grid to "Bibliothek").forEachIndexed { i, (icon, title) ->
                SideItem(icon, title, onMain && tab == i) { onTab(i) }
            }
            Spacer(Modifier.height(16.dp))
            buildList {
                add(Entry(PIcon.List, "Gespräche", "conversations")); add(Entry(PIcon.Shield, "Freigaben", "approvals"))
                add(Entry(PIcon.Heart, "Gedächtnis", "memory")); add(Entry(PIcon.Note, "Notizen", "notes")); add(Entry(PIcon.Folder, "Projekte", "projects"))
                if (PcFeatures.CALENDAR) add(Entry(PIcon.Clock, "Kalender", "calendar"))
                add(Entry(PIcon.Clock, "Aktivität", "activity"))
            }.forEach { e -> SideItem(e.icon, e.title, route == e.route, badge = if (e.route == "approvals") pending else 0) { onOpen(e.route) } }
            Spacer(Modifier.height(16.dp))
            SideItem(PIcon.Sparkles, "Personas", route == "personas" || route.orEmpty().startsWith("persona/")) { onOpen("personas") }
            if (PcFeatures.VOICE) SideItem(PIcon.Speaker, "Companion", route == "companion") { onOpen("companion") }
            SideItem(PIcon.Link, "Zusatzmodule", route == "modules") { onOpen("modules") }
            SideItem(PIcon.Sliders, "Einstellungen", route == "settings") { onOpen("settings") }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
    }
}

@Composable
private fun SideItem(icon: PIcon, title: String, active: Boolean, badge: Int = 0, onClick: () -> Unit) {
    val c = Pixie.colors
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().hoverable(source).pressable(pressedScale = 0.985f, onClick = onClick)
            .background(if (active) c.surface3 else if (hovered) c.surface2 else Color.Transparent, shape)
            .semantics { selected = active }.padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PIconView(icon, if (active) c.text else c.textSecondary, size = 19.dp)
        PText(title, Pixie.type.callout, Modifier.weight(1f), color = if (active) c.text else c.textSecondary, maxLines = 1)
        if (badge > 0) Box(Modifier.background(Accents.all[2].a, RoundedCornerShape(9.dp)).padding(horizontal = 7.dp, vertical = 1.dp)) {
            PText("$badge", Pixie.type.caption2, color = Color(0xFF0A0A10))
        }
    }
}
