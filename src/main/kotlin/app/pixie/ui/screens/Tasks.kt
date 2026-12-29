package app.pixie.ui.screens

import android.app.Application
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.data.ProjectEntity
import app.pixie.data.Repeat
import app.pixie.data.TaskEntity
import app.pixie.data.TaskLogic
import app.pixie.ui.components.AnimatedCount
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.ChipScroller
import app.pixie.ui.components.EmptyState
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieCheck
import app.pixie.ui.components.PixieChip
import app.pixie.ui.components.PixieIconButton
import app.pixie.ui.components.PixieSheet
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.components.SegmentedControl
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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class TasksViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    private val repo = pixie.repo

    val tasks: StateFlow<List<TaskEntity>?> = repo.tasks.observeAll()
        .map<List<TaskEntity>, List<TaskEntity>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val projects: StateFlow<List<ProjectEntity>> = repo.projects.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _undo = MutableStateFlow<TaskEntity?>(null)
    val undo: StateFlow<TaskEntity?> = _undo

    fun newId() = repo.newId()
    fun save(t: TaskEntity) = viewModelScope.launch { repo.saveTask(t) }
    fun complete(t: TaskEntity) = viewModelScope.launch { repo.completeTask(t.id) }
    fun reopen(t: TaskEntity) = viewModelScope.launch { repo.saveTask(t.copy(done = false, doneAt = null)) }

    fun delete(t: TaskEntity) = viewModelScope.launch {
        repo.removeTask(t.id)
        _undo.value = t
        delay(5000)
        if (_undo.value?.id == t.id) _undo.value = null
    }

    fun undoDelete() = viewModelScope.launch {
        _undo.value?.let { repo.saveTask(it) }
        _undo.value = null
    }

    fun clearDone() = viewModelScope.launch { tasks.value?.filter { it.done }?.forEach { repo.removeTask(it.id) } }
}

private val zone: ZoneId get() = ZoneId.systemDefault()

fun dueLabel(t: TaskEntity): String? {
    val due = t.dueAt ?: return null
    val d = Instant.ofEpochMilli(due).atZone(zone)
    val today = LocalDate.now(zone)
    val day = when (d.toLocalDate()) {
        today -> "Heute"
        today.plusDays(1) -> "Morgen"
        today.minusDays(1) -> "Gestern"
        else -> d.format(DateTimeFormatter.ofPattern(if (d.year == today.year) "EEE, d. MMM" else "d. MMM yyyy", Locale.GERMAN))
    }
    return if (t.hasTime) "$day, ${d.format(DateTimeFormatter.ofPattern("HH:mm"))}" else day
}

fun dayLabel(t: TaskEntity): String = dueLabel(t.copy(hasTime = false)).orEmpty()

@Composable
fun TasksScreen(vm: TasksViewModel, bottomPad: Dp) {
    val c = Pixie.colors
    val tasks by vm.tasks.collectAsState()
    val projects by vm.projects.collectAsState()
    val undo by vm.undo.collectAsState()
    var tab by rememberSaveable { mutableStateOf(0) }
    var projectFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<TaskEntity?>(null) }
    var creating by remember { mutableStateOf(false) }
    val projectMap = remember(projects) { projects.associateBy { it.id } }

    val visible = remember(tasks, projectFilter) { tasks?.filter { projectFilter == null || it.projectId == projectFilter } }
    val buckets = remember(visible) { visible?.groupBy { TaskLogic.bucket(it) }.orEmpty() }
    val openCount = (visible?.count { !it.done } ?: 0)

    Box(Modifier.fillMaxSize().background(c.bg)) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = Space.screen, end = Space.screen, bottom = bottomPad),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "header") {
                Column(Modifier.statusBarsPadding().padding(top = 18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            PText("Aufgaben", Pixie.type.largeTitle)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                AnimatedCount(openCount, Pixie.type.numberSmall, c.textSecondary)
                                PText(if (openCount == 1) "offen" else "offen", Pixie.type.footnote, color = c.textSecondary)
                            }
                        }
                        PixieIconButton(PIcon.Plus, { creating = true }, "Neue Aufgabe", filled = true)
                    }
                    Spacer(Modifier.height(14.dp))
                    SegmentedControl(listOf("Heute", "Anstehend", "Erledigt"), tab, { tab = it })
                    if (projects.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        ChipScroller {
                            PixieChip("Alle", projectFilter == null, { projectFilter = null })
                            projects.forEach { p -> PixieChip(p.name, projectFilter == p.id, { projectFilter = p.id }, Accents.byId(p.accent)) }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            if (tasks == null) {
                items(4, key = { "sk$it" }) { Box(Modifier.fillMaxWidth().height(64.dp).shimmer(RoundedCornerShape(Radii.lg))) }
            } else {
                val sections: List<Pair<String?, List<TaskEntity>>> = when (tab) {
                    0 -> listOf(
                        "Überfällig" to buckets[TaskLogic.Bucket.Overdue].orEmpty(),
                        "Heute" to buckets[TaskLogic.Bucket.Today].orEmpty(),
                        "Ohne Datum" to buckets[TaskLogic.Bucket.NoDate].orEmpty(),
                    )
                    1 -> buckets[TaskLogic.Bucket.Upcoming].orEmpty().sortedBy { it.dueAt }.groupBy { dayLabel(it) }.map { (k, v) -> k to v }
                    else -> listOf(null to buckets[TaskLogic.Bucket.Done].orEmpty().sortedByDescending { it.doneAt ?: 0L })
                }
                val total = sections.sumOf { it.second.size }
                if (total == 0) {
                    item(key = "empty") {
                        Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                            EmptyState(
                                title = when (tab) { 0 -> "Heute ist alles frei."; 1 -> "Nichts in Sicht."; else -> "Noch nichts erledigt." },
                                text = when (tab) { 0 -> "Nichts fällig. Genieß es oder leg etwas Neues an. Du kannst mir auch im Chat sagen, was ich eintragen soll."; 1 -> "Hier landen Aufgaben mit Termin in der Zukunft, auch die wiederkehrenden."; else -> "Abgehakte Aufgaben wohnen hier." },
                                action = if (tab != 2) ({ PixieButton("Neue Aufgabe", { creating = true }, icon = PIcon.Plus) }) else null,
                            )
                        }
                    }
                }
                sections.forEach { (label, list) ->
                    if (list.isEmpty()) return@forEach
                    if (label != null) item(key = "label-$tab-$label") {
                        PText(
                            label.uppercase(), Pixie.type.caption2,
                            Modifier.padding(start = 4.dp, top = 10.dp),
                            color = if (label == "Überfällig") c.danger else c.textTertiary,
                        )
                    }
                    items(list, key = { it.id }) { t ->
                        SwipeRow(
                            onDelete = { vm.delete(t) },
                            onComplete = if (!t.done) ({ vm.complete(t) }) else null,
                            modifier = Modifier.animateItem(fadeInSpec = Pixie.motion.enter(), placementSpec = Pixie.motion.spatial(), fadeOutSpec = Pixie.motion.exit()),
                        ) {
                            TaskRow(t, projectMap[t.projectId], onToggle = { if (t.done) vm.reopen(t) else vm.complete(t) }, onClick = { editing = t })
                        }
                    }
                }
                if (tab == 2 && total > 0) item(key = "clear") {
                    PixieButton("Erledigte aufräumen", { vm.clearDone() }, Modifier.fillMaxWidth().padding(top = 8.dp), kind = ButtonKind.Secondary, icon = PIcon.Trash)
                }
            }
        }
        UndoBar(undo != null, "Aufgabe gelöscht", { vm.undoDelete() }, Modifier.align(Alignment.BottomCenter).padding(bottom = bottomPad + 8.dp, start = Space.screen, end = Space.screen))
    }

    if (creating || editing != null) {
        TaskEditorSheet(
            task = editing, projects = projects,
            onDismiss = { creating = false; editing = null },
            onSave = { vm.save(it) },
            onDelete = { vm.delete(it) },
            newId = vm::newId,
        )
    }
}

@Composable
private fun TaskRow(t: TaskEntity, project: ProjectEntity?, onToggle: () -> Unit, onClick: () -> Unit) {
    val c = Pixie.colors
    val shape = RoundedCornerShape(Radii.lg)
    val label = dueLabel(t)
    val overdue = TaskLogic.bucket(t) == TaskLogic.Bucket.Overdue
    val titleColor by animateColorAsState(if (t.done) c.textTertiary else c.text, Pixie.motion.effects(), label = "taskColor")
    Row(
        Modifier.fillMaxWidth().background(c.surface1, shape).hairBorder(c.line, shape).pressable(pressedScale = 0.985f, onClick = onClick).padding(start = 6.dp, end = Space.lg, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PixieCheck(t.done, onToggle, accent = Accents.byId(project?.accent ?: 0))
        Column(Modifier.weight(1f).padding(vertical = 8.dp, horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text1(t.title, titleColor, t.done)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (label != null) PText(label, Pixie.type.footnote, color = if (overdue) c.danger else c.textSecondary, maxLines = 1)
                if (t.remind && t.dueAt != null && !t.done) PIconView(PIcon.Clock, c.textSecondary, size = 13.dp)
                if (t.repeat != Repeat.NONE) {
                    PIconView(PIcon.Repeat, c.textSecondary, size = 13.dp)
                    PText(Repeat.label(t.repeat), Pixie.type.footnote, color = c.textSecondary, maxLines = 1)
                }
                if (project != null) PText(project.name, Pixie.type.footnote, color = Accents.byId(project.accent).a, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Text1(text: String, color: androidx.compose.ui.graphics.Color, struck: Boolean) {
    androidx.compose.material3.Text(
        text, color = color, style = Pixie.type.body.copy(textDecoration = if (struck) TextDecoration.LineThrough else null),
        maxLines = 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
    )
}

@Composable
fun TaskEditorSheet(
    task: TaskEntity?,
    projects: List<ProjectEntity>,
    onDismiss: () -> Unit,
    onSave: (TaskEntity) -> Unit,
    onDelete: (TaskEntity) -> Unit,
    newId: () -> String,
    goalId: String? = null,
) {
    val c = Pixie.colors
    var title by rememberSaveable { mutableStateOf(task?.title.orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(task?.notes.orEmpty()) }
    var date by remember { mutableStateOf(task?.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }) }
    var time by remember { mutableStateOf(if (task?.hasTime == true) task.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalTime().withSecond(0).withNano(0) } else null) }
    var repeat by rememberSaveable { mutableStateOf(task?.repeat ?: Repeat.NONE) }
    var remind by rememberSaveable { mutableStateOf(task?.remind ?: true) }
    var projectId by rememberSaveable { mutableStateOf(task?.projectId) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val today = LocalDate.now(zone)

    PixieSheet(onDismiss) { dismiss ->
        Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PText(if (task == null) "Neue Aufgabe" else "Aufgabe bearbeiten", Pixie.type.title2)
            PixieTextField(title, { title = it.take(160) }, placeholder = "Was ist zu tun?")
            PixieTextField(notes, { notes = it.take(1000) }, placeholder = "Notizen (optional)", singleLine = false, minLines = 2, maxLines = 4)
            PText("Wann?", Pixie.type.subhead, color = c.textSecondary)
            ChipScroller {
                PixieChip("Kein Datum", date == null, { date = null; time = null; repeat = Repeat.NONE })
                PixieChip("Heute", date == today, { date = today })
                PixieChip("Morgen", date == today.plusDays(1), { date = today.plusDays(1) })
                PixieChip("Nächste Woche", date == today.plusWeeks(1), { date = today.plusWeeks(1) })
                PixieChip(
                    if (date != null && date != today && date != today.plusDays(1) && date != today.plusWeeks(1)) date!!.format(DateTimeFormatter.ofPattern("d. MMM yyyy", Locale.GERMAN)) else "Datum wählen …",
                    date != null && date != today && date != today.plusDays(1) && date != today.plusWeeks(1), { pickDate = true }, icon = PIcon.Clock,
                )
            }
            if (date != null) {
                PText("Uhrzeit", Pixie.type.subhead, color = c.textSecondary)
                ChipScroller {
                    PixieChip("Ohne", time == null, { time = null })
                    listOf(LocalTime.of(9, 0), LocalTime.of(12, 0), LocalTime.of(15, 0), LocalTime.of(18, 0)).forEach { t ->
                        PixieChip(t.format(DateTimeFormatter.ofPattern("HH:mm")), time == t, { time = t })
                    }
                    val custom = time != null && time !in listOf(LocalTime.of(9, 0), LocalTime.of(12, 0), LocalTime.of(15, 0), LocalTime.of(18, 0))
                    PixieChip(if (custom) time!!.format(DateTimeFormatter.ofPattern("HH:mm")) else "Andere …", custom, { pickTime = true })
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    PText("Erinnern", Pixie.type.subhead, Modifier.weight(1f), color = c.textSecondary)
                    app.pixie.ui.components.PixieSwitch(remind, { remind = it })
                }
                PText("Wiederholen", Pixie.type.subhead, color = c.textSecondary)
                ChipScroller { Repeat.all.forEach { r -> PixieChip(Repeat.label(r), repeat == r, { repeat = r }, icon = if (r == Repeat.NONE) null else PIcon.Repeat) } }
            }
            if (projects.isNotEmpty()) {
                PText("Projekt", Pixie.type.subhead, color = c.textSecondary)
                ChipScroller {
                    PixieChip("Keins", projectId == null, { projectId = null })
                    projects.forEach { p -> PixieChip(p.name, projectId == p.id, { projectId = p.id }, Accents.byId(p.accent)) }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (task != null) PixieButton("Löschen", { onDelete(task); dismiss() }, kind = ButtonKind.Danger, icon = PIcon.Trash)
                PixieButton(
                    "Sichern", {
                        val due = date?.let { d -> (time ?: LocalTime.of(9, 0)).let { tm -> d.atTime(tm).atZone(zone).toInstant().toEpochMilli() } }
                        onSave(
                            (task ?: TaskEntity(newId(), "", createdAt = System.currentTimeMillis(), goalId = goalId)).copy(
                                title = title.trim(), notes = notes.trim(), dueAt = due, hasTime = date != null && time != null,
                                repeat = if (due == null) Repeat.NONE else repeat, projectId = projectId, remind = remind,
                            ),
                        )
                        dismiss()
                    },
                    Modifier.weight(1f), enabled = title.isNotBlank(),
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }

    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (date ?: today).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                PixieButton("Übernehmen", {
                    state.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate() }
                    pickDate = false
                }, kind = ButtonKind.Ghost, compact = true)
            },
            dismissButton = { PixieButton("Abbrechen", { pickDate = false }, kind = ButtonKind.Ghost, compact = true) },
        ) { DatePicker(state) }
    }
    if (pickTime) {
        val state = rememberTimePickerState(time?.hour ?: 9, time?.minute ?: 0, true)
        Dialog(onDismissRequest = { pickTime = false }) {
            Column(
                Modifier.background(c.surface1, RoundedCornerShape(Radii.xl)).hairBorder(c.line, RoundedCornerShape(Radii.xl)).padding(Space.xl),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TimePicker(state)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PixieButton("Abbrechen", { pickTime = false }, kind = ButtonKind.Secondary, compact = true)
                    PixieButton("Übernehmen", { time = LocalTime.of(state.hour, state.minute); pickTime = false }, compact = true)
                }
            }
        }
    }
}
