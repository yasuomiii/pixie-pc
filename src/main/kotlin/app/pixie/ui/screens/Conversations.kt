package app.pixie.ui.screens

import android.app.Application
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.data.ConversationEntity
import app.pixie.data.Defaults
import app.pixie.data.MessageEntity
import app.pixie.data.PersonaEntity
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.EmptyState
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieAvatar
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieIconButton
import app.pixie.ui.components.hairBorder
import app.pixie.ui.components.pressable
import app.pixie.ui.components.shimmer
import app.pixie.ui.components.SwipeRow
import app.pixie.ui.components.UndoBar
import app.pixie.ui.components.sharedBounds
import app.pixie.ui.components.sharedElement
import app.pixie.ui.components.staggerIn
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class ConversationsViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    private val repo = pixie.repo

    val personas: StateFlow<List<PersonaEntity>> = repo.personas.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** null = lädt noch. */
    val items: StateFlow<List<Pair<ConversationEntity, MessageEntity?>>?> =
        combine(repo.conversations.observeSide(), repo.messages.observeLast()) { convs, lasts ->
            val byConv = lasts.associateBy { it.conversationId }
            convs.map { it to byConv[it.id] }
        }.map<List<Pair<ConversationEntity, MessageEntity?>>, List<Pair<ConversationEntity, MessageEntity?>>?> { it }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val mainPreview: StateFlow<MessageEntity?> = repo.messages.observeLast()
        .map { list -> list.firstOrNull { it.conversationId == Defaults.MAIN_ID } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val mainConversation: StateFlow<ConversationEntity?> = repo.conversations.observeMain()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _undo = MutableStateFlow<Pair<ConversationEntity, List<MessageEntity>>?>(null)
    val undo: StateFlow<Pair<ConversationEntity, List<MessageEntity>>?> = _undo

    fun create(onCreated: (String) -> Unit) = viewModelScope.launch {
        val persona = pixie.prefs.defaultPersona.value
        val c = repo.createConversation(persona, pixie.prefs.defaultThinking.value)
        onCreated(c.id)
    }

    fun delete(c: ConversationEntity) = viewModelScope.launch {
        val msgs = repo.messages.getForConversation(c.id)
        repo.deleteConversation(c.id)
        _undo.value = c to msgs
        delay(5000)
        if (_undo.value?.first?.id == c.id) _undo.value = null
    }

    fun undoDelete() = viewModelScope.launch {
        val u = _undo.value ?: return@launch
        _undo.value = null
        repo.conversations.upsert(u.first)
        repo.messages.upsertAll(u.second)
    }
}

@Composable
fun ConversationsScreen(
    vm: ConversationsViewModel,
    bottomPad: Dp,
    onOpenMain: () -> Unit,
    onOpen: (String) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val c = Pixie.colors
    val rows by vm.items.collectAsState()
    val personas by vm.personas.collectAsState()
    val mainPreview by vm.mainPreview.collectAsState()
    val main by vm.mainConversation.collectAsState()
    val undo by vm.undo.collectAsState()
    var played by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(rows != null) { if (rows != null) { delay(700); played = true } }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = Space.screen, end = Space.screen, bottom = bottomPad),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                Column(Modifier.statusBarsPadding()) {
                if (onBack != null) PixieIconButton(PIcon.ChevronLeft, onBack, "Zurück", Modifier.padding(top = 4.dp).offset(x = (-12).dp))
                Row(Modifier.fillMaxWidth().padding(top = if (onBack != null) 0.dp else 18.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        PText("Gespräche", Pixie.type.largeTitle)
                    }
                    PixieIconButton(PIcon.Plus, { vm.create(onOpen) }, "Neues Gespräch", filled = true)
                }
                }
            }
            item(key = "main") {
                ConversationCard(
                    title = "Hauptchat", preview = mainPreview?.text ?: "Hier geht es immer weiter.",
                    meta = mainPreview?.let { formatTime(it.createdAt) }.orEmpty(),
                    conversationId = null, pinned = true,
                    modifier = Modifier.staggerIn(0, !played),
                    onClick = onOpenMain,
                )
            }
            when {
                rows == null -> items(3, key = { "sk$it" }) {
                    Box(Modifier.fillMaxWidth().height(76.dp).shimmer(RoundedCornerShape(Radii.lg)))
                }
                rows!!.isEmpty() -> item(key = "empty") {
                    Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                        EmptyState(
                            title = "Noch keine Seitenchats",
                            text = "Für alles, was nicht in den Hauptchat gehört: ein Plan, eine Idee, ein Streit mit dir selbst.",
                            action = { PixieButton("Neues Gespräch", { vm.create(onOpen) }, icon = PIcon.Plus) },
                        )
                    }
                }
                else -> items(rows!!, key = { it.first.id }) { (conv, last) ->
                    val idx = rows!!.indexOfFirst { it.first.id == conv.id } + 1
                    SwipeRow(
                        onDelete = { vm.delete(conv) },
                        modifier = Modifier.animateItem(
                            fadeInSpec = Pixie.motion.enter(), placementSpec = Pixie.motion.spatial(), fadeOutSpec = Pixie.motion.exit(),
                        ).staggerIn(idx, !played),
                    ) {
                        ConversationCard(
                            title = conv.title,
                            preview = last?.text?.replace('\n', ' ') ?: "Noch leer",
                            meta = formatTime(conv.updatedAt),
                            conversationId = conv.id,
                            pinned = false,
                            onClick = { onOpen(conv.id) },
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            undo != null,
            Modifier.align(Alignment.BottomCenter).padding(bottom = bottomPad + 8.dp, start = Space.screen, end = Space.screen),
            enter = fadeIn(Pixie.motion.fade()) + slideInVertically(Pixie.motion.spatial()) { it / 2 },
            exit = fadeOut(Pixie.motion.fade()) + slideOutVertically(Pixie.motion.fade()) { it / 2 },
        ) {
            val shape = RoundedCornerShape(Radii.lg)
            Row(
                Modifier.fillMaxWidth().background(c.surface3, shape).hairBorder(c.lineStrong, shape).padding(start = 18.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PText("Gespräch gelöscht", Pixie.type.callout, Modifier.weight(1f))
                PixieButton("Rückgängig", { vm.undoDelete() }, kind = ButtonKind.Ghost, compact = true)
            }
        }
    }
}

@Composable
private fun ConversationCard(
    title: String,
    preview: String,
    meta: String,
    conversationId: String?,
    pinned: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Pixie.colors
    val shape = RoundedCornerShape(Radii.lg)
    Row(
        modifier.fillMaxWidth()
            .then(if (conversationId != null) Modifier.sharedBounds("conv-$conversationId") else Modifier)
            .pressable(pressedScale = 0.98f, onClick = onClick)
            .background(c.surface1, shape).hairBorder(c.line, shape).padding(Space.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(if (conversationId != null) Modifier.sharedElement("avatar-$conversationId") else Modifier) {
            app.pixie.ui.components.CharacterAvatar(conversationId ?: Defaults.MAIN_ID, 44.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PText(title, Pixie.type.headline, Modifier.weight(1f).padding(end = 10.dp), maxLines = 1)
                if (meta.isNotEmpty()) PText(meta, Pixie.type.numberSmall, color = c.textTertiary, maxLines = 1)
            }
            PText(previewText(preview), Pixie.type.callout, color = c.textSecondary, maxLines = 2)
        }
    }
}

/** Vorschau ohne Formatierungszeichen: In der Liste sollen keine Sternchen stehen. */
internal fun previewText(md: String): String = md
    .replace(Regex("\\*\\*|__|`+"), "")
    .replace(Regex("(?m)^\\s*(#{1,6}|[-*>])\\s+"), "")
    .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
    .replace(Regex("\\s+"), " ").trim()

private fun formatTime(ts: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = ts }
    val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    return if (sameDay) SimpleDateFormat("HH:mm", Locale.GERMAN).format(Date(ts))
    else SimpleDateFormat("d. MMM", Locale.GERMAN).format(Date(ts))
}

