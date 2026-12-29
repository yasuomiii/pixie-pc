package app.pixie.ui.screens

import android.app.Application
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.ai.AiException
import app.pixie.ai.AiExceptionWithProvider
import app.pixie.ai.GoalPlanner
import app.pixie.data.GoalEntity
import app.pixie.data.MessageEntity
import app.pixie.data.ProviderIds
import app.pixie.data.TaskEntity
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
import app.pixie.ui.components.PixieSwitch
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.components.SubHeader
import app.pixie.ui.components.SwipeRow
import app.pixie.ui.components.hairBorder
import app.pixie.ui.components.pressable
import app.pixie.ui.components.shimmer
import app.pixie.ui.components.staggerIn
import app.pixie.ui.theme.AccentPalette
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

class GoalStat(val goal: GoalEntity, val done: Int, val total: Int) {
    val fraction get() = if (total == 0) 0f else done.toFloat() / total
}

class GoalsViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    private val repo = pixie.repo

    val stats: StateFlow<List<GoalStat>?> = combine(repo.goals.observeAll(), repo.tasks.observeAll()) { gs, ts ->
        gs.map { g -> val st = ts.filter { it.goalId == g.id }; GoalStat(g, st.count { it.done }, st.size) }
    }.map<List<GoalStat>, List<GoalStat>?> { it }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val projects = repo.projects.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _planning = MutableStateFlow(false)
    val planning: StateFlow<Boolean> = _planning
    private val _note = MutableStateFlow<String?>(null)
    val note: StateFlow<String?> = _note

    fun newId() = repo.newId()

    fun create(title: String, why: String, target: Long?, plan: Boolean, onCreated: (String) -> Unit) = viewModelScope.launch {
        val g = GoalEntity(repo.newId(), title.trim(), why.trim(), target, accent = (0..5).random(), createdAt = System.currentTimeMillis())
        repo.goals.upsert(g)
        onCreated(g.id)
        if (plan) plan(g)
    }

    fun save(g: GoalEntity) = viewModelScope.launch { repo.goals.upsert(g) }
    fun delete(id: String) = viewModelScope.launch { repo.deleteGoal(id) }

    fun plan(g: GoalEntity) {
        if (_planning.value) return
        _planning.value = true; _note.value = null
        viewModelScope.launch {
            try {
                val existing = repo.tasks.getAll().filter { it.goalId == g.id }.map { it.title }
                val steps = GoalPlanner.plan(pixie.engine, g, existing)
                if (steps.isEmpty()) _note.value = "Daraus habe ich keinen Plan bekommen. Versuch es nochmal oder füge Schritte selbst hinzu."
                else GoalPlanner.save(repo, g, steps)
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                _note.value = when (e) {
                    is AiExceptionWithProvider -> e.error.friendly(ProviderIds.label(e.provider))
                    is AiException -> e.friendly()
                    else -> "Das Planen hat nicht geklappt."
                }
            }
            _planning.value = false
        }
    }

    // Detail
    fun goal(id: String) = repo.goals.observe(id)
    fun events(id: String) = repo.goalEvents.observe(id)
    fun steps(id: String) = repo.tasks.observeAll().map { l -> l.filter { it.goalId == id }.sortedWith(compareBy({ it.done }, { it.dueAt ?: Long.MAX_VALUE })) }
    fun complete(t: TaskEntity) = viewModelScope.launch { repo.completeTask(t.id) }
    fun reopen(t: TaskEntity) = viewModelScope.launch { repo.saveTask(t.copy(done = false, doneAt = null)) }
    fun saveTask(t: TaskEntity) = viewModelScope.launch { repo.saveTask(t) }
    fun deleteTask(t: TaskEntity) = viewModelScope.launch { repo.removeTask(t.id) }

    fun discuss(g: GoalEntity, steps: List<TaskEntity>, onCreated: (String) -> Unit) = viewModelScope.launch {
        val conv = repo.createConversation(pixie.prefs.defaultPersona.value, false, g.projectId)
        val text = buildString {
            append("Ich arbeite an meinem Ziel „${g.title}“.")
            if (g.why.isNotBlank()) append(" Mir ist das wichtig, weil: ${g.why}.")
            append("\nStand: ${steps.count { it.done }} von ${steps.size} Schritten erledigt.")
            steps.filter { !it.done }.take(6).forEach { append("\n- offen: ${it.title}") }
            append("\nHilf mir, dranzubleiben: Was ist jetzt der beste nächste Schritt?")
        }
        repo.addMessage(MessageEntity(repo.newId(), conv.id, "user", text, createdAt = System.currentTimeMillis()))
        onCreated(conv.id)
    }
}

private val zone get() = ZoneId.systemDefault()

fun daysLeftLabel(target: Long?): String? {
    val t = target ?: return null
    val d = ChronoUnit.DAYS.between(LocalDate.now(zone), Instant.ofEpochMilli(t).atZone(zone).toLocalDate())
    return when {
        d < 0 -> "seit ${-d} Tag${if (-d == 1L) "" else "en"} überfällig"
        d == 0L -> "heute fällig"
        d == 1L -> "noch 1 Tag"
        d < 60 -> "noch $d Tage"
        else -> "noch ${d / 30} Monate"
    }
}

@Composable
fun ProgressRingBig(fraction: Float, accent: AccentPalette, size: Dp, stroke: Dp, content: @Composable () -> Unit) {
    val p by androidx.compose.animation.core.animateFloatAsState(fraction.coerceIn(0f, 1f), Pixie.motion.slow(700), label = "goalRing")
    val track = Pixie.colors.surface3
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val w = stroke.toPx()
            val tl = Offset(w / 2, w / 2); val sz = Size(this.size.width - w, this.size.height - w)
            drawArc(track, 0f, 360f, false, tl, sz, style = Stroke(w))
            if (p > 0.001f) drawArc(accent.brush, -90f, 360f * p, false, tl, sz, style = Stroke(w, cap = StrokeCap.Round))
        }
        content()
    }
}

@Composable
fun GoalsScreen(vm: GoalsViewModel, onBack: (() -> Unit)?, onOpen: (String) -> Unit, bottomPad: Dp = 40.dp) {
    val c = Pixie.colors
    val stats by vm.stats.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var played by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(stats != null) { if (stats != null) { kotlinx.coroutines.delay(700); played = true } }
    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubHeader("Ziele", onBack, trailing = { PixieIconButton(PIcon.Plus, { creating = true }, "Neues Ziel", filled = true, modifier = Modifier.padding(end = 12.dp)) })
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = 4.dp, bottom = bottomPad), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "intro") { PText("Große Ziele zerlege ich mit dir in kleine Schritte. Jeder Schritt wird eine Aufgabe, an die ich dich erinnere.", Pixie.type.footnote, color = c.textSecondary, modifier = Modifier.padding(bottom = 4.dp)) }
            val l = stats
            when {
                l == null -> items(3, key = { "sk$it" }) { Box(Modifier.fillMaxWidth().height(96.dp).shimmer(RoundedCornerShape(Radii.lg))) }
                l.isEmpty() -> item(key = "empty") {
                    Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) {
                        EmptyState("Was willst du schaffen?", "Ein Marathon, ein Referat, ein aufgeräumter Keller: Sag mir dein Ziel und ich baue einen Plan.", action = { PixieButton("Neues Ziel", { creating = true }, icon = PIcon.Plus) })
                    }
                }
                else -> items(l, key = { it.goal.id }) { s ->
                    val acc = Accents.byId(s.goal.accent)
                    val shape = RoundedCornerShape(Radii.lg)
                    if (s.goal.tracking) {
                        Column(
                            Modifier.fillMaxWidth().animateItem().pressable(pressedScale = 0.98f, onClick = { onOpen(s.goal.id) })
                                .background(c.surface1, shape).hairBorder(c.line, shape).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(8.dp).background(androidx.compose.ui.graphics.Color(0xFF34D399), androidx.compose.foundation.shape.CircleShape))
                                PText("Tracking", Pixie.type.footnote, color = androidx.compose.ui.graphics.Color(0xFF34D399))
                            }
                            PText(s.goal.title, Pixie.type.headline, maxLines = 2)
                            if (s.goal.status.isNotBlank()) PText(s.goal.status, Pixie.type.footnote, color = c.textSecondary, maxLines = 3)
                        }
                        return@items
                    }
                    Row(
                        Modifier.fillMaxWidth().animateItem().staggerIn(l.indexOf(s), !played).pressable(pressedScale = 0.98f, onClick = { onOpen(s.goal.id) })
                            .background(c.surface1, shape).hairBorder(c.line, shape).padding(Space.lg),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        ProgressRingBig(if (s.goal.done) 1f else s.fraction, acc, 56.dp, 6.dp) {
                            if (s.goal.done) PIconView(PIcon.Check, acc.a, size = 24.dp, strokeWidth = 2.6f)
                            else PText("${(s.fraction * 100).toInt()}", Pixie.type.numberSmall, maxLines = 1)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            PText(s.goal.title, Pixie.type.headline, maxLines = 2)
                            PText(
                                if (s.goal.done) "Erreicht" else (if (s.total == 0) "Noch kein Plan" else "${s.done} von ${s.total} Schritten") + (daysLeftLabel(s.goal.targetDate)?.let { " · $it" } ?: ""),
                                Pixie.type.footnote, color = c.textSecondary, maxLines = 2,
                            )
                        }
                        PIconView(PIcon.ChevronRight, c.textTertiary, size = 18.dp)
                    }
                }
            }
        }
    }
    if (creating) GoalSheet(null, vm, onDismiss = { creating = false }) { id -> onOpen(id) }
}

@Composable
private fun GoalSheet(goal: GoalEntity?, vm: GoalsViewModel, onDismiss: () -> Unit, onCreated: (String) -> Unit = {}) {
    val c = Pixie.colors
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as PixieApp
    var title by rememberSaveable { mutableStateOf(goal?.title.orEmpty()) }
    var why by rememberSaveable { mutableStateOf(goal?.why.orEmpty()) }
    var target by remember { mutableStateOf(goal?.targetDate?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }) }
    var plan by rememberSaveable { mutableStateOf(goal == null) }
    var pick by remember { mutableStateOf(false) }
    val today = LocalDate.now(zone)
    val canPlan = app.engine.configuredProviders().isNotEmpty() || app.localModels.readyModel() != null
    PixieSheet(onDismiss) { dismiss ->
        Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PText(if (goal == null) "Neues Ziel" else "Ziel bearbeiten", Pixie.type.title2)
            PixieTextField(title, { title = it.take(120) }, placeholder = "Was willst du erreichen?")
            PixieTextField(why, { why = it.take(300) }, placeholder = "Warum ist dir das wichtig? (optional)", singleLine = false, minLines = 2, maxLines = 4)
            PText("Bis wann?", Pixie.type.subhead, color = c.textSecondary)
            ChipScroller {
                PixieChip("Offen", target == null, { target = null })
                PixieChip("In 2 Wochen", target == today.plusWeeks(2), { target = today.plusWeeks(2) })
                PixieChip("In 1 Monat", target == today.plusMonths(1), { target = today.plusMonths(1) })
                PixieChip("In 3 Monaten", target == today.plusMonths(3), { target = today.plusMonths(3) })
                val custom = target != null && target !in listOf(today.plusWeeks(2), today.plusMonths(1), today.plusMonths(3))
                PixieChip(if (custom) target!!.format(DateTimeFormatter.ofPattern("d. MMM yyyy", Locale.GERMAN)) else "Datum …", custom, { pick = true })
            }
            if (goal == null && canPlan) Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    PText("Pixie macht gleich einen Plan", Pixie.type.body)
                    PText("5 bis 8 Schritte mit Terminen und Erinnerungen.", Pixie.type.footnote, color = c.textSecondary)
                }
                PixieSwitch(plan, { plan = it })
            }
            Spacer(Modifier.height(4.dp))
            PixieButton("Sichern", {
                val ms = target?.atTime(12, 0)?.atZone(zone)?.toInstant()?.toEpochMilli()
                if (goal == null) vm.create(title, why, ms, plan && canPlan, onCreated) else vm.save(goal.copy(title = title.trim(), why = why.trim(), targetDate = ms))
                dismiss()
            }, Modifier.fillMaxWidth(), enabled = title.isNotBlank())
            Spacer(Modifier.height(4.dp))
        }
    }
    if (pick) {
        val st = rememberDatePickerState(initialSelectedDateMillis = (target ?: today.plusMonths(1)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pick = false },
            confirmButton = { PixieButton("Übernehmen", { st.selectedDateMillis?.let { target = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }; pick = false }, kind = ButtonKind.Ghost, compact = true) },
            dismissButton = { PixieButton("Abbrechen", { pick = false }, kind = ButtonKind.Ghost, compact = true) },
        ) { DatePicker(st) }
    }
}

@Composable
private fun fmtAt(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d. MMM HH:mm", java.util.Locale.GERMAN))

@Composable
private fun TrackingDetail(vm: GoalsViewModel, g: GoalEntity, onBack: () -> Unit, onDelete: () -> Unit) {
    val c = Pixie.colors
    val events by remember(g.id) { vm.events(g.id) }.collectAsState(emptyList())
    val files = remember(events) { events.flatMap { e -> e.filesJson?.let { app.pixie.data.Tracking.filesOf(it) }.orEmpty() }.distinctBy { it.substringBefore('|') } }
    var showFiles by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = 4.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "d") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PText(g.title, Pixie.type.title1)
                if (g.why.isNotBlank()) PText(g.why, Pixie.type.callout, color = c.textSecondary, maxLines = 12)
                if (g.status.isNotBlank()) PText("Stand: ${g.status}", Pixie.type.subhead)
            }
        }
        item(key = "art") {
            val shape = RoundedCornerShape(Radii.md)
            Row(Modifier.fillMaxWidth().pressable(pressedScale = 0.985f, onClick = { showFiles = !showFiles }).background(c.surface1, shape).hairBorder(c.line, shape).padding(Space.lg), verticalAlignment = Alignment.CenterVertically) {
                PText("Artefakte", Pixie.type.headline, Modifier.weight(1f))
                PText("${files.size}", Pixie.type.callout, color = c.textSecondary)
                PIconView(PIcon.ChevronRight, c.textTertiary, size = 18.dp)
            }
        }
        item(key = "files-open") {
            androidx.compose.animation.AnimatedVisibility(showFiles, enter = Pixie.motion.unfold, exit = Pixie.motion.foldUp) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { files.forEach { app.pixie.ui.components.OutputFileCard(it, Accents.all[2]) } }
            }
        }
        item(key = "act") { PText("Aktivität", Pixie.type.title2, Modifier.padding(top = 8.dp)) }
        if (events.isEmpty()) item(key = "none") { PText("Noch nichts passiert.", Pixie.type.footnote, color = c.textTertiary) }
        items(events, key = { it.id }) { e ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                PText(e.title, Pixie.type.callout)
                if (e.text.isNotBlank()) PText(e.text, Pixie.type.footnote, color = c.textSecondary, maxLines = 4)
                PText(fmtAt(e.at), Pixie.type.caption, color = c.textTertiary)
            }
        }
        item(key = "del") {
            if (!confirm) PixieButton("Nicht mehr begleiten", { confirm = true }, Modifier.fillMaxWidth().padding(top = 16.dp), kind = ButtonKind.Danger, icon = PIcon.Trash, compact = true)
            else Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixieButton("Abbrechen", { confirm = false }, Modifier.weight(1f), kind = ButtonKind.Secondary)
                PixieButton("Ja, beenden", onDelete, Modifier.weight(1f), kind = ButtonKind.Danger)
            }
        }
    }
}

@Composable
fun GoalDetailScreen(vm: GoalsViewModel, goalId: String, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val c = Pixie.colors
    val haptics = Pixie.haptics
    val goal by remember(goalId) { vm.goal(goalId) }.collectAsState(null)
    val steps by remember(goalId) { vm.steps(goalId) }.collectAsState(emptyList<TaskEntity>())
    val projects by vm.projects.collectAsState()
    val planning by vm.planning.collectAsState()
    val note by vm.note.collectAsState()
    var editing by remember { mutableStateOf(false) }
    var addStep by remember { mutableStateOf<TaskEntity?>(null) }
    var adding by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val g = goal
    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubHeader(g?.title ?: "Ziel", onBack, trailing = { PixieIconButton(PIcon.Edit, { editing = true }, "Bearbeiten") })
        if (g == null) return@Column
        if (g.tracking) { TrackingDetail(vm, g, onBack, onDelete = { vm.delete(g.id); onBack() }); return@Column }
        val acc = Accents.byId(g.accent)
        val done = steps.count { it.done }
        val fraction = if (steps.isEmpty()) 0f else done.toFloat() / steps.size
        val all = steps.isNotEmpty() && done == steps.size
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = 4.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "hero") {
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ProgressRingBig(if (g.done) 1f else fraction, acc, 140.dp, 12.dp) {
                        if (g.done) PIconView(PIcon.Check, acc.a, size = 56.dp, strokeWidth = 2.4f)
                        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(verticalAlignment = Alignment.Bottom) { AnimatedCount((fraction * 100).toInt()); PText("%", Pixie.type.headline, Modifier.padding(bottom = 4.dp), color = c.textSecondary) }
                            PText("$done von ${steps.size}", Pixie.type.numberSmall, color = c.textSecondary)
                        }
                    }
                    if (g.why.isNotBlank()) PText("„${g.why}“", Pixie.type.callout, color = c.textSecondary, maxLines = 4, align = androidx.compose.ui.text.style.TextAlign.Center)
                    daysLeftLabel(g.targetDate)?.let { PText(it, Pixie.type.subhead, color = if (it.contains("überfällig")) c.danger else acc.a) }
                }
            }
            if (all && !g.done) item(key = "finish") {
                val shape = RoundedCornerShape(Radii.lg)
                Column(Modifier.fillMaxWidth().background(acc.a.copy(alpha = 0.14f), shape).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PText("Alle Schritte geschafft!", Pixie.type.headline)
                    PText("Starke Leistung. Soll ich das Ziel als erreicht abhaken?", Pixie.type.footnote, color = c.textSecondary)
                    PixieButton("Ziel erreicht", { haptics.confirm(); vm.save(g.copy(done = true, doneAt = System.currentTimeMillis())) }, accent = acc, compact = true, icon = PIcon.Check)
                }
            }
            if (g.done) item(key = "reopen") { PixieButton("Wieder öffnen", { vm.save(g.copy(done = false, doneAt = null)) }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, compact = true) }
            item(key = "actions") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PixieButton(if (steps.isEmpty()) "Plan erstellen" else "Plan ergänzen", { vm.plan(g) }, Modifier.weight(1f), accent = acc, icon = PIcon.Sparkles, loading = planning, compact = true)
                        PixieButton("Schritt", { adding = true }, kind = ButtonKind.Secondary, icon = PIcon.Plus, compact = true)
                    }
                    PixieButton("Mit Pixie besprechen", { vm.discuss(g, steps, onOpenChat) }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = PIcon.Chat, compact = true)
                    note?.let { PText(it, Pixie.type.footnote, color = c.danger, maxLines = 4) }
                }
            }
            if (steps.isEmpty() && !planning) item(key = "nosteps") { PText("Noch keine Schritte. Lass Pixie einen Plan machen oder füge selbst welche hinzu.", Pixie.type.footnote, color = c.textTertiary, modifier = Modifier.padding(top = 8.dp)) }
            items(steps, key = { it.id }) { t ->
                SwipeRow(onDelete = { vm.deleteTask(t) }, shape = RoundedCornerShape(Radii.md), modifier = Modifier.animateItem(fadeInSpec = Pixie.motion.enter(), placementSpec = Pixie.motion.spatial(), fadeOutSpec = Pixie.motion.exit())) {
                    val shape = RoundedCornerShape(Radii.md)
                    val color by animateColorAsState(if (t.done) c.textTertiary else c.text, Pixie.motion.effects(), label = "stepColor")
                    Row(
                        Modifier.fillMaxWidth().background(c.surface1, shape).hairBorder(c.line, shape).pressable(pressedScale = 0.985f, onClick = { addStep = t }).padding(start = 4.dp, end = Space.lg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PixieCheck(t.done, { if (t.done) vm.reopen(t) else vm.complete(t) }, acc)
                        Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            androidx.compose.material3.Text(t.title, color = color, style = Pixie.type.body.copy(textDecoration = if (t.done) androidx.compose.ui.text.style.TextDecoration.LineThrough else null), maxLines = 2)
                            dueLabel(t)?.let { PText(it, Pixie.type.footnote, color = c.textSecondary, maxLines = 1) }
                        }
                    }
                }
            }
            item(key = "delete") {
                if (!confirmDelete) PixieButton("Ziel löschen", { confirmDelete = true }, Modifier.fillMaxWidth().padding(top = 16.dp), kind = ButtonKind.Danger, icon = PIcon.Trash, compact = true)
                else Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PText("Die Schritte bleiben als normale Aufgaben erhalten.", Pixie.type.footnote, color = c.textSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PixieButton("Behalten", { confirmDelete = false }, Modifier.weight(1f), kind = ButtonKind.Secondary)
                        PixieButton("Ja, löschen", { vm.delete(g.id); onBack() }, Modifier.weight(1f), kind = ButtonKind.Danger)
                    }
                }
            }
        }
        if (editing) GoalSheet(g, vm, onDismiss = { editing = false })
        if (adding || addStep != null) {
            TaskEditorSheet(
                task = addStep, projects = projects, goalId = goalId,
                onDismiss = { adding = false; addStep = null },
                onSave = { vm.saveTask(it) }, onDelete = { vm.deleteTask(it) }, newId = vm::newId,
            )
        }
    }
}
