package app.pixie.ui.screens

import android.app.Application
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.data.Defaults
import app.pixie.data.PersonaEntity
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieAvatar
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieIconButton
import app.pixie.ui.components.PixieTextField
import app.pixie.ui.components.SectionLabel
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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PersonasViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    private val repo = pixie.repo

    val personas: StateFlow<List<PersonaEntity>?> = repo.personas.observeAll()
        .map<List<PersonaEntity>, List<PersonaEntity>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val defaultId = pixie.prefs.defaultPersona

    fun makeDefault(id: String) {
        pixie.prefs.setDefaultPersona(id)
        // Der Hauptchat übernimmt die Persönlichkeit mit.
        viewModelScope.launch { repo.conversations.getMain()?.let { repo.updateConversation(it.copy(personaId = id)) } }
    }

    suspend fun get(id: String): PersonaEntity? = repo.personas.get(id)

    fun save(p: PersonaEntity) = pixie.appScope.launch { repo.savePersona(p) }

    fun delete(id: String) = pixie.appScope.launch {
        repo.deletePersona(id)
        if (pixie.prefs.defaultPersona.value == id) pixie.prefs.setDefaultPersona("frech")
    }

    fun newId(): String = repo.newId()
    fun nextSort(): Int = (personas.value?.maxOfOrNull { it.sortOrder } ?: 0) + 1
}

@Composable
fun PersonasScreen(vm: PersonasViewModel, bottomPad: Dp, onOpen: (String) -> Unit, onBack: (() -> Unit)? = null) {
    val c = Pixie.colors
    val list by vm.personas.collectAsState()
    val defaultId by vm.defaultId.collectAsState()
    var played by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(list != null) { if (list != null) { delay(700); played = true } }

    LazyVerticalGrid(
        GridCells.Fixed(2),
        Modifier.fillMaxSize().background(c.bg),
        contentPadding = PaddingValues(start = Space.screen, end = Space.screen, bottom = bottomPad),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(2) }, key = "header") {
            Column(Modifier.statusBarsPadding().padding(top = if (onBack != null) 0.dp else 18.dp, bottom = 8.dp)) {
                if (onBack != null) androidx.compose.foundation.layout.Row(Modifier.padding(top = 4.dp).offset(x = (-12).dp)) { PixieIconButton(PIcon.ChevronLeft, onBack, "Zurück") }
                PText("Personas", Pixie.type.largeTitle)
                PText("Wer soll heute mit dir sprechen?", Pixie.type.callout, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp))
            }
        }
        val l = list
        if (l == null) {
            items(4, key = { "sk$it" }) { Box(Modifier.fillMaxWidth().height(190.dp).shimmer(RoundedCornerShape(Radii.lg))) }
        } else {
            items(l, key = { it.id }) { p ->
                val idx = l.indexOf(p)
                PersonaCard(
                    p, active = p.id == defaultId,
                    onOpen = { onOpen(p.id) }, onUse = { vm.makeDefault(p.id) },
                    modifier = Modifier.animateItem(fadeInSpec = Pixie.motion.enter(), placementSpec = Pixie.motion.spatial()).staggerIn(idx, !played),
                )
            }
            item(key = "new") {
                val shape = RoundedCornerShape(Radii.lg)
                Column(
                    Modifier.fillMaxWidth().height(190.dp).pressable(pressedScale = 0.97f, onClick = { onOpen("new") })
                        .background(c.surface1.copy(alpha = 0.5f), shape).hairBorder(c.lineStrong, shape),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Box(Modifier.size(48.dp).background(c.surface2, CircleShape), contentAlignment = Alignment.Center) {
                        PIconView(PIcon.Plus, c.text, size = 24.dp)
                    }
                    PText("Eigene Persona", Pixie.type.subhead, Modifier.padding(top = 12.dp), color = c.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun PersonaCard(p: PersonaEntity, active: Boolean, onOpen: () -> Unit, onUse: () -> Unit, modifier: Modifier = Modifier) {
    val c = Pixie.colors
    val acc = Accents.byId(p.accent)
    val shape = RoundedCornerShape(Radii.lg)
    val border by animateColorAsState(if (active) acc.a.copy(alpha = 0.8f) else c.line, Pixie.motion.effects(), label = "cardBorder")
    val glow by animateFloatAsState(if (active) 1f else 0f, Pixie.motion.effects(), label = "cardGlow")
    Column(
        modifier.fillMaxWidth().height(190.dp)
            .sharedBounds("persona-${p.id}")
            .pressable(pressedScale = 0.97f, onClick = onOpen)
            .clip(shape)
            .background(c.surface1, shape)
            .drawBehind { drawRect(acc.vertical(), alpha = 0.10f * glow) }
            .hairBorder(border, shape, if (active) 1.dp else 0.5.dp)
            .padding(Space.lg),
    ) {
        app.pixie.ui.components.CharacterAvatar(app.pixie.ui.components.FigurePool.PERSONA + p.id, 48.dp)
        Spacer(Modifier.weight(1f))
        PText(p.name, Pixie.type.headline, maxLines = 1)
        PText(p.tagline, Pixie.type.footnote, color = c.textSecondary, maxLines = 2, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
        Box(
            Modifier.pressable(haptic = true, onClick = onUse)
                .background(if (active) acc.a.copy(alpha = 0.2f) else c.surface3, CircleShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            AnimatedContent(active, transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) }, label = "useLabel") { on ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (on) PIconView(PIcon.Check, c.text, size = 14.dp, strokeWidth = 2.2f)
                    PText(if (on) "Aktiv" else "Nutzen", Pixie.type.caption, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun PersonaEditorScreen(vm: PersonasViewModel, personaId: String, onClose: () -> Unit) {
    val c = Pixie.colors
    val isNew = personaId == "new"
    var loaded by remember { mutableStateOf(isNew) }
    var original by remember { mutableStateOf<PersonaEntity?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var tagline by rememberSaveable { mutableStateOf("") }
    var prompt by rememberSaveable { mutableStateOf("") }
    var accentId by rememberSaveable { mutableIntStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }
    val haptics = Pixie.haptics

    LaunchedEffect(personaId) {
        if (!isNew) {
            vm.get(personaId)?.let { p ->
                original = p
                name = p.name; tagline = p.tagline; prompt = p.prompt; accentId = p.accent
            }
            loaded = true
        }
    }
    val acc = Accents.byId(accentId)
    val canSave = name.isNotBlank() && prompt.isNotBlank()
    val builtIn = original?.builtIn == true
    val factory = remember(original) { Defaults.personas.firstOrNull { it.id == original?.id } }

    Column(
        Modifier.fillMaxSize().sharedBounds("persona-$personaId").background(c.bg).statusBarsPadding(),
    ) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            PixieIconButton(PIcon.ChevronLeft, onClose, "Zurück")
            PText(if (isNew) "Neue Persona" else "Persona bearbeiten", Pixie.type.headline, Modifier.weight(1f), maxLines = 1)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Space.screen),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                PixieAvatar(96.dp, accent = acc)
            }
            SectionLabel("Name", Modifier.padding(start = 4.dp, top = 8.dp))
            PixieTextField(name, { name = it.take(24) }, placeholder = "Zum Beispiel „Professorin“", accent = acc)
            SectionLabel("Kurzbeschreibung", Modifier.padding(start = 4.dp, top = 14.dp))
            PixieTextField(tagline, { tagline = it.take(60) }, placeholder = "In einem Satz: wie ist sie?", accent = acc)
            SectionLabel("Charakter", Modifier.padding(start = 4.dp, top = 14.dp))
            PixieTextField(
                prompt, { prompt = it.take(1500) }, placeholder = "Wie soll sie reden, was mag sie, was nie?",
                singleLine = false, minLines = 5, maxLines = 12, accent = acc,
            )
            SectionLabel("Farbe", Modifier.padding(start = 4.dp, top = 14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(start = 4.dp, top = 4.dp)) {
                Accents.all.forEach { a ->
                    val sel = a.id == accentId
                    val ring by animateFloatAsState(if (sel) 1f else 0f, Pixie.motion.bouncy(), label = "ring")
                    Box(
                        Modifier.size(40.dp).pressable(onClick = { haptics.snap(); accentId = a.id }, pressedScale = 0.9f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(40.dp).drawBehind {
                                drawCircle(androidx.compose.ui.graphics.Color.White.copy(alpha = 0f))
                                drawCircle(c.text.copy(alpha = ring), radius = size.minDimension / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                            },
                        )
                        Box(Modifier.size(30.dp).background(a.brush, CircleShape))
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            PixieButton(
                "Speichern", {
                    val id = original?.id ?: vm.newId()
                    vm.save(
                        PersonaEntity(
                            id = id, name = name.trim(), tagline = tagline.trim().ifEmpty { "Meine eigene Persona" },
                            prompt = prompt.trim(), accent = accentId, builtIn = original?.builtIn == true,
                            sortOrder = original?.sortOrder ?: vm.nextSort(),
                        ),
                    )
                    haptics.confirm()
                    onClose()
                },
                Modifier.fillMaxWidth(), accent = acc, enabled = canSave && loaded,
            )
            if (builtIn && factory != null) {
                PixieButton(
                    "Original wiederherstellen",
                    { name = factory.name; tagline = factory.tagline; prompt = factory.prompt; accentId = factory.accent; haptics.snap() },
                    Modifier.fillMaxWidth(), kind = ButtonKind.Secondary,
                )
            }
            if (!isNew && !builtIn && original != null) {
                AnimatedContent(confirmDelete, transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) }, label = "delPersona") { sure ->
                    if (!sure) {
                        PixieButton("Persona löschen", { confirmDelete = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Danger, icon = PIcon.Trash)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PixieButton("Behalten", { confirmDelete = false }, Modifier.weight(1f), kind = ButtonKind.Secondary)
                            PixieButton("Ja, löschen", { vm.delete(personaId); haptics.reject(); onClose() }, Modifier.weight(1f), kind = ButtonKind.Danger)
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp).navigationBarsPadding())
        }
    }
}
