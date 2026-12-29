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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.pc.PcFeatures
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.ChipScroller
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieChip
import app.pixie.ui.components.PixieSheet
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.components.hairBorder
import app.pixie.ui.components.pressable
import app.pixie.ui.components.staggerIn
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HubViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as PixieApp).repo
    val memories: StateFlow<Int> = repo.memories.observeAll().map { it.size }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val projects: StateFlow<Int> = repo.projects.observeAll().map { it.size }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val pending: StateFlow<Int> = repo.actions.observePendingCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val watching: StateFlow<Int> = repo.watches.observeAll().map { it.size }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val goals: StateFlow<Int> = repo.goals.observeAll().map { l -> l.count { !it.done } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val notes: StateFlow<Int> = repo.notes.observeAll().map { it.size }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
}

private class Row2(val icon: PIcon, val title: String, val sub: String, val accent: Int, val onClick: () -> Unit)

/** Die Einträge des Menüs in ihrer Reihenfolge: erst Einstellungen und Co., dann (mit Abstand) die Übersichten. Beobachten, Recherche, Stundenzettel und Ideen gibt es nur im Chat. */
object MenuEntries {
    val settingsGroup = listOf("Einstellungen", "Personas", "Zusatzmodule", "Companion")
    val libraryGroup = listOf("Gespräche", "Freigaben", "Gedächtnis", "Notizen", "Projekte", "Kalender", "Aktivität")
}

/** Das Menü hinter dem Symbol oben links im Chat, wie bei Muse: alles, was kein eigener Reiter ist. Nur zum Ansehen, Aufträge gibt man im Chat. */
@Composable
fun MenuSheet(
    vm: HubViewModel, onDismiss: () -> Unit,
    onConversations: () -> Unit, onMemory: () -> Unit, onProjects: () -> Unit, onNotes: () -> Unit,
    onPersonas: () -> Unit, onSettings: () -> Unit,
    onApprovals: () -> Unit, onActivity: () -> Unit, onCalendar: () -> Unit,
    onCompanion: () -> Unit, onModules: () -> Unit,
) {
    val c = Pixie.colors
    val mem by vm.memories.collectAsState()
    val proj by vm.projects.collectAsState()
    val notes by vm.notes.collectAsState()
    val pending by vm.pending.collectAsState()
    val byTitle = listOf(
        Row2(PIcon.Sliders, "Einstellungen", "Schlüssel, Design, Sicherung", 0, onSettings),
        Row2(PIcon.Sparkles, "Personas", "Wer spricht mit dir?", 5, onPersonas),
        Row2(PIcon.Link, "Zusatzmodule", "Notion und Slack verbinden", 1, onModules),
        Row2(PIcon.Speaker, "Companion", "Einfach mit mir reden", 5, onCompanion),
        Row2(PIcon.List, "Gespräche", "Nebenchats zu einzelnen Themen", 1, onConversations),
        Row2(PIcon.Shield, "Freigaben", if (pending == 0) "Nichts wartet auf dich" else if (pending == 1) "1 wartet auf dich" else "$pending warten auf dich", 2, onApprovals),
        Row2(PIcon.Heart, "Gedächtnis", if (mem == 0) "Noch leer" else "$mem gemerkt", 3, onMemory),
        Row2(PIcon.Note, "Notizen", if (notes == 0) "Noch keine" else "$notes Notizen", 2, onNotes),
        Row2(PIcon.Folder, "Projekte", if (proj == 0) "Keine" else "$proj Projekte", 1, onProjects),
        Row2(PIcon.Clock, "Kalender", "Termine und Konflikte", 1, onCalendar),
        Row2(PIcon.List, "Aktivität", "Was Pixie getan hat", 4, onActivity),
    ).filter { (PcFeatures.CALENDAR || it.title != "Kalender") && (PcFeatures.VOICE || it.title != "Companion") }.associateBy { it.title }
    val settings = MenuEntries.settingsGroup.mapNotNull { byTitle[it] }
    val library = MenuEntries.libraryGroup.mapNotNull { byTitle[it] }
    PixieSheet(onDismiss) { dismiss ->
        @Composable
        fun RowItem(t: Row2) {
            val acc = Accents.byId(t.accent)
            val shape = RoundedCornerShape(Radii.md)
            Row(
                Modifier.fillMaxWidth().pressable(pressedScale = 0.985f, haptic = true, onClick = { dismiss(); t.onClick() }).background(c.surface1, shape).hairBorder(c.line, shape).padding(horizontal = Space.md, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(36.dp).background(acc.brush, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) { PIconView(t.icon, Color(0xFF0A0A10), size = 20.dp) }
                Column(Modifier.weight(1f)) {
                    PText(t.title, Pixie.type.headline, maxLines = 1)
                    PText(t.sub, Pixie.type.footnote, color = c.textSecondary, maxLines = 1)
                }
                PIconView(PIcon.ChevronRight, c.textTertiary, size = 18.dp)
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PText("Menü", Pixie.type.title2)
            PText("Hier schaust du nach. Alles andere sagst du einfach im Chat.", Pixie.type.footnote, color = c.textSecondary)
            settings.forEach { RowItem(it) }
            Spacer(Modifier.height(6.dp))
            library.forEach { RowItem(it) }
            Spacer(Modifier.height(12.dp))
        }
    }
}
