package app.pixie.ui.screens

import android.app.Application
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.data.ConversationEntity
import app.pixie.data.NoteEntity
import app.pixie.data.ProjectEntity
import app.pixie.data.TaskEntity
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.EmptyState
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieAvatar
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieIconButton
import app.pixie.ui.components.PixieSheet
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.components.SubHeader
import app.pixie.ui.components.hairBorder
import app.pixie.ui.components.pressable
import app.pixie.ui.components.shimmer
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

class ProjectStat(val project: ProjectEntity, val chats: Int, val openTasks: Int, val notes: Int)

class ProjectsViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    private val repo = pixie.repo

    val stats: StateFlow<List<ProjectStat>?> = combine(
        repo.projects.observeAll(), repo.conversations.observeSide(), repo.tasks.observeAll(), repo.notes.observeAll(),
    ) { ps, cs, ts, ns ->
        ps.map { p -> ProjectStat(p, cs.count { it.projectId == p.id }, ts.count { it.projectId == p.id && !it.done }, ns.count { it.projectId == p.id }) }
    }.map<List<ProjectStat>, List<ProjectStat>?> { it }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun save(id: String?, name: String, context: String, accent: Int) = viewModelScope.launch {
        val old = id?.let { repo.projects.get(it) }
        repo.projects.upsert((old ?: ProjectEntity(repo.newId(), "", "", accent, System.currentTimeMillis())).copy(name = name.trim(), context = context.trim(), accent = accent))
    }

    fun delete(id: String) = viewModelScope.launch { repo.deleteProject(id) }

    // Detail
    fun project(id: String) = repo.projects.observe(id)
    fun chats(id: String) = repo.conversations.observeSide().map { l -> l.filter { it.projectId == id } }
    fun tasks(id: String) = repo.tasks.observeAll().map { l -> l.filter { it.projectId == id && !it.done } }
    fun notes(id: String) = repo.notes.observeAll().map { l -> l.filter { it.projectId == id } }

    fun newChat(projectId: String, onCreated: (String) -> Unit) = viewModelScope.launch {
        val c = repo.createConversation(pixie.prefs.defaultPersona.value, pixie.prefs.defaultThinking.value, projectId)
        onCreated(c.id)
    }
}

@Composable
fun ProjectsScreen(vm: ProjectsViewModel, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val c = Pixie.colors
    val stats by vm.stats.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var played by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubHeader("Projekte", onBack, trailing = { PixieIconButton(PIcon.Plus, { creating = true }, "Neues Projekt", filled = true, modifier = Modifier.padding(end = 12.dp)) })
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = 4.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "intro") {
                PText("Eigene Bereiche mit eigenem Kontext, zum Beispiel Schule oder Hobby. Pixie kennt den Kontext in jedem Gespräch des Projekts.", Pixie.type.footnote, color = c.textSecondary, modifier = Modifier.padding(bottom = 6.dp))
            }
            val l = stats
            when {
                l == null -> items(3, key = { "sk$it" }) { Box(Modifier.fillMaxWidth().height(96.dp).shimmer(RoundedCornerShape(Radii.lg))) }
                l.isEmpty() -> item(key = "empty") {
                    Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) {
                        EmptyState("Noch keine Projekte.", "Lege einen Bereich an, etwa „Schule“ oder „Garten“. Gespräche, Aufgaben und Notizen können dort wohnen.", action = { PixieButton("Neues Projekt", { creating = true }, icon = PIcon.Plus) })
                    }
                }
                else -> items(l, key = { it.project.id }) { s ->
                    val acc = Accents.byId(s.project.accent)
                    val shape = RoundedCornerShape(Radii.lg)
                    Row(
                        Modifier.fillMaxWidth().animateItem().staggerIn(l.indexOf(s), !played).pressable(pressedScale = 0.98f, onClick = { onOpen(s.project.id) })
                            .background(c.surface1, shape).hairBorder(c.line, shape).padding(Space.lg),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(Modifier.size(44.dp).background(acc.brush, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) { PIconView(PIcon.Folder, androidx.compose.ui.graphics.Color(0xFF0A0A10), size = 22.dp) }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            PText(s.project.name, Pixie.type.headline, maxLines = 2)
                            PText(projectSummary(s.chats, s.openTasks, s.notes), Pixie.type.footnote, color = c.textSecondary, maxLines = 2)
                        }
                        PIconView(PIcon.ChevronRight, c.textTertiary, size = 18.dp)
                    }
                }
            }
        }
    }
    if (creating) ProjectEditorSheet(null, { creating = false }) { name, ctx, acc -> vm.save(null, name, ctx, acc) }
}

@Composable
fun ProjectEditorSheet(project: ProjectEntity?, onDismiss: () -> Unit, onSave: (String, String, Int) -> Unit) {
    val c = Pixie.colors
    var name by rememberSaveable { mutableStateOf(project?.name.orEmpty()) }
    var ctx by rememberSaveable { mutableStateOf(project?.context.orEmpty()) }
    var accent by rememberSaveable { mutableIntStateOf(project?.accent ?: 0) }
    PixieSheet(onDismiss) { dismiss ->
        Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PText(if (project == null) "Neues Projekt" else "Projekt bearbeiten", Pixie.type.title2)
            PixieTextField(name, { name = it.take(40) }, placeholder = "Name, zum Beispiel Schule", accent = Accents.byId(accent))
            PixieTextField(ctx, { ctx = it.take(2000) }, placeholder = "Kontext: Worum geht es? Was soll Pixie hier immer wissen?", singleLine = false, minLines = 4, maxLines = 8, accent = Accents.byId(accent))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Accents.all.forEach { a ->
                    Box(
                        Modifier.size(34.dp).pressable(pressedScale = 0.9f, onClick = { accent = a.id }).background(a.brush, CircleShape)
                            .then(if (a.id == accent) Modifier.hairBorder(c.text, CircleShape, 2.dp) else Modifier),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            PixieButton("Sichern", { onSave(name, ctx, accent); dismiss() }, Modifier.fillMaxWidth(), accent = Accents.byId(accent), enabled = name.isNotBlank())
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
fun ProjectDetailScreen(
    vm: ProjectsViewModel, projectId: String, onBack: () -> Unit, onOpenChat: (String) -> Unit, onOpenNote: (String) -> Unit,
) {
    val c = Pixie.colors
    val project by remember(projectId) { vm.project(projectId) }.collectAsState(null)
    val chats by remember(projectId) { vm.chats(projectId) }.collectAsState(emptyList<ConversationEntity>())
    val tasks by remember(projectId) { vm.tasks(projectId) }.collectAsState(emptyList<TaskEntity>())
    val notes by remember(projectId) { vm.notes(projectId) }.collectAsState(emptyList<NoteEntity>())
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val p = project
    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubHeader(p?.name ?: "Projekt", onBack, trailing = { PixieIconButton(PIcon.Edit, { editing = true }, "Bearbeiten") })
        if (p == null) return@Column
        val acc = Accents.byId(p.accent)
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = 4.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                val shape = RoundedCornerShape(Radii.lg)
                Column(Modifier.fillMaxWidth().background(c.surface1, shape).hairBorder(c.line, shape).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PText("KONTEXT", Pixie.type.caption2, color = c.textTertiary)
                    PText(p.context.ifBlank { "Noch kein Kontext. Tipp auf den Stift und erzähl Pixie, worum es hier geht." }, Pixie.type.callout, color = if (p.context.isBlank()) c.textTertiary else c.text, maxLines = 12)
                }
            }
            item { PixieButton("Neues Gespräch im Projekt", { vm.newChat(projectId, onOpenChat) }, Modifier.fillMaxWidth().padding(vertical = 4.dp), accent = acc, icon = PIcon.Chat) }
            if (chats.isNotEmpty()) {
                item { PText("GESPRÄCHE", Pixie.type.caption2, Modifier.padding(start = 4.dp, top = 8.dp), color = c.textTertiary) }
                items(chats, key = { "c" + it.id }) { ch -> SimpleRow(PIcon.Chat, ch.title) { onOpenChat(ch.id) } }
            }
            if (tasks.isNotEmpty()) {
                item { PText("OFFENE AUFGABEN", Pixie.type.caption2, Modifier.padding(start = 4.dp, top = 8.dp), color = c.textTertiary) }
                items(tasks, key = { "t" + it.id }) { t -> SimpleRow(PIcon.Tasks, t.title, dueLabel(t), null) }
            }
            if (notes.isNotEmpty()) {
                item { PText("NOTIZEN", Pixie.type.caption2, Modifier.padding(start = 4.dp, top = 8.dp), color = c.textTertiary) }
                items(notes, key = { "n" + it.id }) { n -> SimpleRow(PIcon.Note, n.title.ifBlank { "Ohne Titel" }) { onOpenNote(n.id) } }
            }
            item {
                if (!confirmDelete) PixieButton("Projekt löschen", { confirmDelete = true }, Modifier.fillMaxWidth().padding(top = 16.dp), kind = ButtonKind.Danger, icon = PIcon.Trash)
                else Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PText("Gespräche, Aufgaben und Notizen bleiben erhalten, gehören dann aber zu keinem Projekt.", Pixie.type.footnote, color = c.textSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PixieButton("Behalten", { confirmDelete = false }, Modifier.weight(1f), kind = ButtonKind.Secondary)
                        PixieButton("Ja, löschen", { vm.delete(projectId); onBack() }, Modifier.weight(1f), kind = ButtonKind.Danger)
                    }
                }
            }
        }
        if (editing) ProjectEditorSheet(p, { editing = false }) { n, x, a -> vm.save(projectId, n, x, a) }
    }
}

@Composable
private fun SimpleRow(icon: PIcon, title: String, sub: String? = null, onClick: (() -> Unit)?) {
    val c = Pixie.colors
    val shape = RoundedCornerShape(Radii.md)
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.pressable(pressedScale = 0.985f, onClick = onClick) else Modifier).background(c.surface1, shape).hairBorder(c.line, shape).padding(horizontal = Space.lg, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PIconView(icon, c.textSecondary, size = 20.dp)
        PText(title, Pixie.type.body, Modifier.weight(1f), maxLines = 1)
        if (sub != null) PText(sub, Pixie.type.footnote, color = c.textSecondary, maxLines = 1)
    }
}

/** Nur nennen, was es gibt, und in der richtigen Form. */
internal fun projectSummary(chats: Int, tasks: Int, notes: Int): String = listOfNotNull(
    when (chats) { 0 -> null; 1 -> "1 Gespräch"; else -> "$chats Gespräche" },
    when (tasks) { 0 -> null; 1 -> "1 offene Aufgabe"; else -> "$tasks offene Aufgaben" },
    when (notes) { 0 -> null; 1 -> "1 Notiz"; else -> "$notes Notizen" },
).joinToString(" · ").ifEmpty { "Noch leer" }
