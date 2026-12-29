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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.data.NoteEntity
import app.pixie.data.ProjectEntity
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.ChipScroller
import app.pixie.ui.components.EmptyState
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieChip
import app.pixie.ui.components.PixieIconButton
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.components.SubHeader
import app.pixie.ui.components.SwipeRow
import app.pixie.ui.components.UndoBar
import app.pixie.ui.components.hairBorder
import app.pixie.ui.components.pressable
import app.pixie.ui.components.shimmer
import app.pixie.ui.components.sharedBounds
import app.pixie.ui.components.staggerIn
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NotesViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    private val repo = pixie.repo

    val notes: StateFlow<List<NoteEntity>?> = repo.notes.observeAll()
        .map<List<NoteEntity>, List<NoteEntity>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val projects: StateFlow<List<ProjectEntity>> = repo.projects.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _undo = MutableStateFlow<NoteEntity?>(null)
    val undo: StateFlow<NoteEntity?> = _undo

    fun newId() = repo.newId()
    suspend fun get(id: String) = repo.notes.get(id)
    fun save(n: NoteEntity) = pixie.appScope.launch { repo.notes.upsert(n) }
    fun deleteNow(id: String) = pixie.appScope.launch { repo.notes.delete(id) }

    fun delete(n: NoteEntity) = viewModelScope.launch {
        repo.notes.delete(n.id)
        _undo.value = n
        delay(5000)
        if (_undo.value?.id == n.id) _undo.value = null
    }

    fun undoDelete() = viewModelScope.launch { _undo.value?.let { repo.notes.upsert(it) }; _undo.value = null }
}

@Composable
fun NotesScreen(vm: NotesViewModel, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val c = Pixie.colors
    val notes by vm.notes.collectAsState()
    val projects by vm.projects.collectAsState()
    val undo by vm.undo.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val projectMap = remember(projects) { projects.associateBy { it.id } }
    val shown = remember(notes, query, filter) {
        notes?.filter { n ->
            (filter == null || n.projectId == filter) &&
                (query.isBlank() || n.title.contains(query, true) || n.body.contains(query, true))
        }
    }
    var played by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(notes != null) { if (notes != null) { delay(700); played = true } }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            SubHeader("Notizen", onBack, trailing = { PixieIconButton(PIcon.Plus, { onOpen("new") }, "Neue Notiz", filled = true, modifier = Modifier.padding(end = 12.dp)) })
            Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PixieTextField(
                    query, { query = it }, placeholder = "Suchen …",
                    trailing = { PIconView(PIcon.Search, c.textTertiary, size = 20.dp) },
                )
                if (projects.isNotEmpty()) ChipScroller {
                    PixieChip("Alle", filter == null, { filter = null })
                    projects.forEach { p -> PixieChip(p.name, filter == p.id, { filter = p.id }, Accents.byId(p.accent)) }
                }
            }
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = 12.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val list = shown
                when {
                    list == null -> items(4, key = { "sk$it" }) { Box(Modifier.fillMaxWidth().height(84.dp).shimmer(RoundedCornerShape(Radii.lg))) }
                    list.isEmpty() -> item(key = "empty") {
                        Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                            EmptyState(
                                title = if (notes.isNullOrEmpty()) "Noch keine Notizen." else "Dazu finde ich nichts.",
                                text = if (notes.isNullOrEmpty()) "Schreib etwas auf oder sag mir im Chat „mach eine Notiz daraus“." else "Anderer Suchbegriff oder anderes Projekt?",
                                action = if (notes.isNullOrEmpty()) ({ PixieButton("Neue Notiz", { onOpen("new") }, icon = PIcon.Plus) }) else null,
                            )
                        }
                    }
                    else -> items(list, key = { it.id }) { n ->
                        SwipeRow(
                            onDelete = { vm.delete(n) },
                            modifier = Modifier.animateItem(fadeInSpec = Pixie.motion.enter(), placementSpec = Pixie.motion.spatial(), fadeOutSpec = Pixie.motion.exit()).staggerIn(list.indexOf(n), !played),
                        ) { NoteCard(n, projectMap[n.projectId], onClick = { onOpen(n.id) }) }
                    }
                }
            }
        }
        UndoBar(undo != null, "Notiz gelöscht", { vm.undoDelete() }, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp, start = Space.screen, end = Space.screen))
    }
}

@Composable
private fun NoteCard(n: NoteEntity, project: ProjectEntity?, onClick: () -> Unit) {
    val c = Pixie.colors
    val shape = RoundedCornerShape(Radii.lg)
    Column(
        Modifier.fillMaxWidth().sharedBounds("note-${n.id}").pressable(pressedScale = 0.98f, onClick = onClick)
            .background(c.surface1, shape).hairBorder(c.line, shape).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PText(n.title.ifBlank { "Ohne Titel" }, Pixie.type.headline, Modifier.weight(1f), maxLines = 1)
            PText(SimpleDateFormat("d. MMM", Locale.GERMAN).format(Date(n.updatedAt)), Pixie.type.numberSmall, color = c.textTertiary)
        }
        if (n.body.isNotBlank()) PText(n.body.replace('\n', ' '), Pixie.type.callout, color = c.textSecondary, maxLines = 2)
        if (project != null) PText(project.name, Pixie.type.caption, color = Accents.byId(project.accent).a, maxLines = 1)
    }
}

@Composable
fun NoteEditorScreen(vm: NotesViewModel, noteId: String, initialProject: String? = null, onClose: () -> Unit) {
    val c = Pixie.colors
    val isNew = noteId == "new"
    val id = remember { if (isNew) vm.newId() else noteId }
    val projects by vm.projects.collectAsState()
    var loaded by remember { mutableStateOf(isNew) }
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var projectId by rememberSaveable { mutableStateOf(initialProject) }
    var created by remember { mutableStateOf(0L) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleted by remember { mutableStateOf(false) }

    LaunchedEffect(noteId) {
        if (!isNew) vm.get(noteId)?.let { n -> title = n.title; body = n.body; projectId = n.projectId; created = n.createdAt }
        loaded = true
    }
    val latest by rememberUpdatedState(Triple(title, body, projectId))
    fun persist() {
        val (t, b, p) = latest
        if (deleted || !loaded || (t.isBlank() && b.isBlank())) return
        val now = System.currentTimeMillis()
        vm.save(NoteEntity(id, t.trim(), b, p, if (created == 0L) now else created, now))
        if (created == 0L) created = now
    }
    // Automatisch sichern: kurz nach dem Tippen und beim Verlassen.
    LaunchedEffect(title, body, projectId, loaded) { if (loaded) { delay(600); persist() } }
    DisposableEffect(Unit) { onDispose { persist() } }

    Column(Modifier.fillMaxSize().sharedBounds("note-$noteId").background(c.bg)) {
        SubHeader(
            if (isNew) "Neue Notiz" else "Notiz", onClose,
            trailing = { PixieIconButton(PIcon.Trash, { confirmDelete = true }, "Löschen", tint = c.textSecondary) },
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Space.screen)) {
            BasicTextField(
                title, { title = it.take(120) },
                textStyle = Pixie.type.title1.copy(color = c.text),
                cursorBrush = SolidColor(Accents.all[0].a),
                decorationBox = { inner -> Box { if (title.isEmpty()) PText("Titel", Pixie.type.title1, color = c.textTertiary); inner() } },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            if (projects.isNotEmpty()) {
                ChipScroller {
                    PixieChip("Kein Projekt", projectId == null, { projectId = null })
                    projects.forEach { p -> PixieChip(p.name, projectId == p.id, { projectId = p.id }, Accents.byId(p.accent)) }
                }
                Spacer(Modifier.height(10.dp))
            }
            BasicTextField(
                body, { body = it },
                textStyle = Pixie.type.body.copy(color = c.text),
                cursorBrush = SolidColor(Accents.all[0].a),
                decorationBox = { inner -> Box { if (body.isEmpty()) PText("Schreib los …", Pixie.type.body, color = c.textTertiary); inner() } },
                modifier = Modifier.fillMaxWidth().height(480.dp),
            )
            Spacer(Modifier.navigationBarsPadding())
        }
        AnimatedContent(confirmDelete, transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) }, label = "delNote") { sure ->
            if (sure) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(Space.screen), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PixieButton("Behalten", { confirmDelete = false }, Modifier.weight(1f), kind = ButtonKind.Secondary)
                    PixieButton("Ja, löschen", { deleted = true; vm.deleteNow(id); onClose() }, Modifier.weight(1f), kind = ButtonKind.Danger)
                }
            } else Spacer(Modifier.height(0.dp))
        }
    }
}
