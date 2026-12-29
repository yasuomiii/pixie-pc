package app.pixie.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.pixie.PixieApp
import app.pixie.calendar.CalEvent
import app.pixie.calendar.CalendarRepo
import app.pixie.data.LogKind
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.ChipScroller
import app.pixie.ui.components.EmptyState
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieChip
import app.pixie.ui.components.PixieIconButton
import app.pixie.ui.components.PixieSheet
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.components.SubHeader
import app.pixie.ui.components.hairBorder
import app.pixie.ui.components.rememberCalendarRequest
import app.pixie.ui.components.rememberResumeTick
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val zone get() = ZoneId.systemDefault()

@Composable
fun CalendarScreen(onBack: () -> Unit) {
    val c = Pixie.colors
    val app = LocalContext.current.applicationContext as PixieApp
    val tick = rememberResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    var granted by remember { mutableStateOf(app.calendar.canRead() && app.calendar.canWrite()) }
    var adding by remember { mutableStateOf(false) }
    val ask = rememberCalendarRequest { granted = app.calendar.canRead() && app.calendar.canWrite(); refresh++ }
    val events by produceState<List<CalEvent>?>(null, granted, refresh, tick) {
        value = if (!app.calendar.canRead()) emptyList() else withContext(Dispatchers.IO) {
            val start = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
            app.calendar.events(start, start + 14 * 86_400_000L)
        }
    }
    val conflictIds = remember(events) {
        val l = events.orEmpty().filter { !it.allDay }
        l.filter { a -> l.any { b -> b !== a && CalendarRepo.overlaps(a.start, a.end, b.start, b.end) } }.map { it.id to it.start }.toSet()
    }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubHeader("Kalender", onBack, trailing = { if (granted) PixieIconButton(PIcon.Plus, { adding = true }, "Termin eintragen", filled = true, modifier = Modifier.padding(end = 12.dp)) })
        if (!granted) {
            Column(Modifier.padding(horizontal = Space.screen).padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                EmptyState(
                    "Darf ich in deinen Kalender schauen?", 
                    "Damit erkenne ich Konflikte und kann Termine vorschlagen. Eintragen tue ich nur mit deiner Freigabe. Gelesen wird nur auf dem PC, nichts wird hochgeladen, außer was du mir im Chat zeigst.",
                    action = { PixieButton("Kalender erlauben", { ask() }, icon = PIcon.Clock) },
                )
            }
            return@Column
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = 4.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val list = events
            if (list != null && list.isEmpty()) item(key = "empty") {
                Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                    EmptyState("Zwei freie Wochen.", "In den nächsten 14 Tagen steht nichts im Kalender. Sag mir im Chat, was du planst, und ich mache einen Vorschlag.", action = { PixieButton("Termin eintragen", { adding = true }, icon = PIcon.Plus) })
                }
            }
            val zoneNow = zone
            list.orEmpty().groupBy { Instant.ofEpochMilli(if (it.allDay) it.start + 12 * 3_600_000L else it.start).atZone(if (it.allDay) ZoneOffset.UTC else zoneNow).toLocalDate() }.forEach { (day, evs) ->
                item(key = "day-$day") {
                    val today = LocalDate.now(zone)
                    val label = when (day) { today -> "Heute"; today.plusDays(1) -> "Morgen"; else -> day.format(DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN)) }
                    PText(label.uppercase(), Pixie.type.caption2, Modifier.padding(start = 4.dp, top = 12.dp), color = c.textTertiary)
                }
                items(evs, key = { "e${it.id}-${it.start}" }) { e ->
                    val conflict = (e.id to e.start) in conflictIds
                    val shape = RoundedCornerShape(Radii.md)
                    Row(
                        Modifier.fillMaxWidth().animateItem().background(c.surface1, shape).hairBorder(if (conflict) androidx.compose.ui.graphics.Color(0xFFFFB454) else c.line, shape).padding(Space.md),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.padding(start = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (e.allDay) PText("ganztägig", Pixie.type.caption2, color = c.textSecondary, maxLines = 1)
                            else {
                                PText(Instant.ofEpochMilli(e.start).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm")), Pixie.type.numberSmall, maxLines = 1)
                                PText(Instant.ofEpochMilli(e.end).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm")), Pixie.type.numberSmall, color = c.textTertiary, maxLines = 1)
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            PText(e.title, Pixie.type.body, maxLines = 2)
                            if (e.location.isNotBlank()) PText(e.location, Pixie.type.footnote, color = c.textSecondary, maxLines = 1)
                            if (conflict) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                PIconView(PIcon.Info, androidx.compose.ui.graphics.Color(0xFFFFB454), size = 14.dp)
                                PText("Überschneidet sich", Pixie.type.footnote, color = androidx.compose.ui.graphics.Color(0xFFFFB454))
                            }
                        }
                    }
                }
            }
        }
    }
    if (adding) EventSheet(app, onDismiss = { adding = false }, onSaved = { refresh++ })
}

@Composable
private fun EventSheet(app: PixieApp, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val c = Pixie.colors
    val scope = rememberCoroutineScope()
    var title by rememberSaveable { mutableStateOf("") }
    var place by rememberSaveable { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now(zone)) }
    var time by remember { mutableStateOf(LocalTime.of(LocalTime.now().hour + 1, 0).takeIf { LocalTime.now().hour < 22 } ?: LocalTime.of(9, 0)) }
    var minutes by rememberSaveable { mutableIntStateOf(60) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val today = LocalDate.now(zone)
    val start = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
    val end = start + minutes * 60_000L
    val conflicts = remember(start, end) { app.calendar.conflicts(start, end) }

    PixieSheet(onDismiss) { dismiss ->
        Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PText("Termin eintragen", Pixie.type.title2)
            PixieTextField(title, { title = it.take(120) }, placeholder = "Titel")
            PixieTextField(place, { place = it.take(120) }, placeholder = "Ort (optional)")
            ChipScroller {
                PixieChip("Heute", date == today, { date = today })
                PixieChip("Morgen", date == today.plusDays(1), { date = today.plusDays(1) })
                PixieChip(if (date != today && date != today.plusDays(1)) date.format(DateTimeFormatter.ofPattern("d. MMM yyyy", Locale.GERMAN)) else "Datum …", date != today && date != today.plusDays(1), { pickDate = true })
            }
            ChipScroller {
                PixieChip(time.format(DateTimeFormatter.ofPattern("HH:mm")) + " Uhr", true, { pickTime = true }, icon = PIcon.Clock)
                listOf(30, 60, 90, 120).forEach { m -> PixieChip(if (m < 60) "$m Min" else "${m / 60} Std" + if (m % 60 != 0) " 30" else "", minutes == m, { minutes = m }) }
            }
            if (conflicts.isNotEmpty()) PText("⚠ Überschneidet sich mit: " + conflicts.joinToString { it.title }, Pixie.type.footnote, color = androidx.compose.ui.graphics.Color(0xFFFFB454), maxLines = 3)
            note?.let { PText(it, Pixie.type.footnote, color = c.danger) }
            Spacer(Modifier.height(4.dp))
            PixieButton("Eintragen", {
                scope.launch {
                    val id = withContext(Dispatchers.IO) { app.calendar.insert(title.trim(), start, end, place.trim().ifBlank { null }, null) }
                    if (id != null) { app.repo.addLog(LogKind.ACTION, "Termin eingetragen (von dir): ${title.trim()}"); onSaved(); dismiss() }
                    else note = "Das hat nicht geklappt. Gibt es einen beschreibbaren Kalender auf dem PC?"
                }
            }, Modifier.fillMaxWidth(), enabled = title.isNotBlank())
            Spacer(Modifier.height(4.dp))
        }
    }
    if (pickDate) {
        val st = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = { PixieButton("Übernehmen", { st.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }; pickDate = false }, kind = ButtonKind.Ghost, compact = true) },
            dismissButton = { PixieButton("Abbrechen", { pickDate = false }, kind = ButtonKind.Ghost, compact = true) },
        ) { DatePicker(st) }
    }
    if (pickTime) {
        val st = rememberTimePickerState(time.hour, time.minute, true)
        Dialog(onDismissRequest = { pickTime = false }) {
            Column(Modifier.background(c.surface1, RoundedCornerShape(Radii.xl)).hairBorder(c.line, RoundedCornerShape(Radii.xl)).padding(Space.xl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TimePicker(st)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PixieButton("Abbrechen", { pickTime = false }, kind = ButtonKind.Secondary, compact = true)
                    PixieButton("Übernehmen", { time = LocalTime.of(st.hour, st.minute); pickTime = false }, compact = true)
                }
            }
        }
    }
}
