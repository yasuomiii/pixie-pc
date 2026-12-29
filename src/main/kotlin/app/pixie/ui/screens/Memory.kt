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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import app.pixie.data.MemoryEntity
import app.pixie.data.MemoryKind
import app.pixie.data.ProjectEntity
import app.pixie.ui.components.AnimatedCount
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.ChipScroller
import app.pixie.ui.components.EmptyState
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieChip
import app.pixie.ui.components.PixieIconButton
import app.pixie.ui.components.PixieSheet
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.components.SubHeader
import app.pixie.ui.components.SwipeRow
import app.pixie.ui.components.UndoBar
import app.pixie.ui.components.hairBorder
import app.pixie.ui.components.pressable
import app.pixie.ui.components.shimmer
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

class MemoryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as PixieApp).repo

    val memories: StateFlow<List<MemoryEntity>?> = repo.memories.observeAll()
        .map<List<MemoryEntity>, List<MemoryEntity>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val projects: StateFlow<List<ProjectEntity>> = repo.projects.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _undo = MutableStateFlow<MemoryEntity?>(null)
    val undo: StateFlow<MemoryEntity?> = _undo

    fun save(id: String?, text: String, kind: String, projectId: String?) = viewModelScope.launch {
        val now = System.currentTimeMillis()
        val old = id?.let { repo.memories.get(it) }
        repo.memories.upsert((old ?: MemoryEntity(repo.newId(), "", kind, null, now, now)).copy(text = text.trim().take(400), kind = kind, projectId = projectId, updatedAt = now))
    }

    fun delete(m: MemoryEntity) = viewModelScope.launch {
        repo.memories.delete(m.id)
        _undo.value = m
        delay(5000)
        if (_undo.value?.id == m.id) _undo.value = null
    }

    fun undoDelete() = viewModelScope.launch { _undo.value?.let { repo.memories.upsert(it) }; _undo.value = null }
    fun forgetAll() = viewModelScope.launch { repo.memories.deleteAll() }
}

@Composable
fun MemoryScreen(vm: MemoryViewModel, onBack: () -> Unit) {
    val c = Pixie.colors
    val list by vm.memories.collectAsState()
    val projects by vm.projects.collectAsState()
    val undo by vm.undo.collectAsState()
    var editing by remember { mutableStateOf<MemoryEntity?>(null) }
    var adding by remember { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    val projectMap = remember(projects) { projects.associateBy { it.id } }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            SubHeader("Gedächtnis", onBack, trailing = { PixieIconButton(PIcon.Plus, { adding = true }, "Etwas merken", filled = true, modifier = Modifier.padding(end = 12.dp)) })
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = 4.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "intro") {
                    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AnimatedCount(list?.size ?: 0)
                            PText("Dinge gemerkt", Pixie.type.callout, Modifier.padding(bottom = 4.dp), color = c.textSecondary)
                        }
                        PText("Das weiß ich über dich. Alles hier kannst du ändern oder löschen. Im Privatmodus merke ich mir nichts.", Pixie.type.footnote, color = c.textSecondary)
                    }
                }
                val l = list?.let { all -> if (filter.isBlank()) all else all.filter { it.text.contains(filter.trim(), true) } }
                if ((list?.size ?: 0) > 8) item(key = "search") { PixieTextField(filter, { filter = it }, placeholder = "Suchen") }
                when {
                    l == null -> items(4, key = { "sk$it" }) { Box(Modifier.fillMaxWidth().height(56.dp).shimmer(RoundedCornerShape(Radii.lg))) }
                    l.isEmpty() && !list.isNullOrEmpty() -> item(key = "none") { PText("Dazu habe ich mir nichts gemerkt.", Pixie.type.body, Modifier.padding(top = 16.dp), color = c.textSecondary) }
                    l.isEmpty() -> item(key = "empty") {
                        Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) {
                            EmptyState(
                                title = "Noch ein leeres Köpfchen.",
                                text = "Erzähl mir im Chat etwas über dich oder tipp hier selbst etwas ein. Ich merke mir, was wichtig ist.",
                                action = { PixieButton("Etwas merken", { adding = true }, icon = PIcon.Plus) },
                            )
                        }
                    }
                    else -> MemoryKind.all.forEach { kind ->
                        val group = l.filter { it.kind == kind }
                        if (group.isNotEmpty()) {
                            item(key = "label-$kind") { PText(MemoryKind.label(kind).uppercase(), Pixie.type.caption2, Modifier.padding(start = 4.dp, top = 12.dp), color = c.textTertiary) }
                            items(group, key = { it.id }) { m ->
                                SwipeRow(onDelete = { vm.delete(m) }, modifier = Modifier.animateItem(fadeInSpec = Pixie.motion.enter(), placementSpec = Pixie.motion.spatial(), fadeOutSpec = Pixie.motion.exit())) {
                                    val shape = RoundedCornerShape(Radii.lg)
                                    Column(
                                        Modifier.fillMaxWidth().background(c.surface1, shape).hairBorder(c.line, shape).pressable(pressedScale = 0.985f, onClick = { editing = m }).padding(Space.lg),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        PText(m.text, Pixie.type.body, maxLines = 4)
                                        if (app.pixie.memory.MemoryLogic.outdated(m, System.currentTimeMillis())) PText("Vielleicht überholt", Pixie.type.caption, color = c.textTertiary)
                                        projectMap[m.projectId]?.let { PText(it.name, Pixie.type.caption, color = Accents.byId(it.accent).a) }
                                    }
                                }
                            }
                        }
                    }
                }
                if (!l.isNullOrEmpty() && filter.isBlank()) item(key = "all") {
                    AnimatedContent(confirmAll, transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) }, label = "forgetAll") { sure ->
                        Box(Modifier.padding(top = 16.dp)) {
                            if (!sure) PixieButton("Alles vergessen", { confirmAll = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Danger, icon = PIcon.Trash)
                            else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                PixieButton("Doch nicht", { confirmAll = false }, Modifier.weight(1f), kind = ButtonKind.Secondary)
                                PixieButton("Ja, vergessen", { vm.forgetAll(); confirmAll = false }, Modifier.weight(1f), kind = ButtonKind.Danger)
                            }
                        }
                    }
                }
            }
        }
        UndoBar(undo != null, "Vergessen", { vm.undoDelete() }, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp, start = Space.screen, end = Space.screen))
    }

    if (adding || editing != null) {
        val m = editing
        var text by rememberSaveable { mutableStateOf(m?.text.orEmpty()) }
        var kind by rememberSaveable { mutableStateOf(m?.kind ?: MemoryKind.FACT) }
        var projectId by rememberSaveable { mutableStateOf(m?.projectId) }
        PixieSheet({ adding = false; editing = null }) { dismiss ->
            Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PText(if (m == null) "Etwas merken" else "Eintrag ändern", Pixie.type.title2)
                PixieTextField(text, { text = it.take(400) }, placeholder = "Zum Beispiel: Ich esse kein Fleisch.", singleLine = false, minLines = 2, maxLines = 5)
                ChipScroller { MemoryKind.all.forEach { k -> PixieChip(MemoryKind.label(k), kind == k, { kind = k }) } }
                if (projects.isNotEmpty()) {
                    PText("Gilt für", Pixie.type.subhead, color = c.textSecondary)
                    ChipScroller {
                        PixieChip("Überall", projectId == null, { projectId = null })
                        projects.forEach { p -> PixieChip(p.name, projectId == p.id, { projectId = p.id }, Accents.byId(p.accent)) }
                    }
                }
                Spacer(Modifier.height(4.dp))
                PixieButton("Sichern", { vm.save(m?.id, text, kind, projectId); dismiss() }, Modifier.fillMaxWidth(), enabled = text.isNotBlank())
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}
