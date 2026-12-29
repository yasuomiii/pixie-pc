package app.pixie.ui.screens

import app.pixie.util.runCatchingC

import android.content.ClipData
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import app.pixie.data.ConversationEntity
import app.pixie.data.Defaults
import app.pixie.data.MessageEntity
import app.pixie.data.PersonaEntity
import app.pixie.data.Source
import app.pixie.ui.components.ChatFigure
import app.pixie.ui.components.FigureHome
import app.pixie.ui.components.FigureTraveller
import app.pixie.ui.components.LaptopShift
import app.pixie.ui.components.rememberChatFigure
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.EmptyState
import app.pixie.ui.components.GroupCard
import app.pixie.ui.components.Hairline
import app.pixie.ui.components.MarkdownBlocks
import app.pixie.ui.components.MarkdownText
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieAvatar
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieIconButton
import app.pixie.ui.components.PixieSheet
import app.pixie.ui.components.PixieSwitch
import app.pixie.ui.components.SettingRow
import app.pixie.ui.components.SourceChips
import app.pixie.ui.components.PixieChip
import app.pixie.ui.components.ChipScroller
import app.pixie.ui.components.hairBorder
import app.pixie.ui.components.pressable
import app.pixie.ui.components.shimmer
import app.pixie.ui.components.sharedBounds
import app.pixie.ui.components.sharedElement
import app.pixie.ui.components.staggerIn
import app.pixie.ui.theme.AccentPalette
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private val Ink = Color(0xFF0A0A10)

@Composable
fun ChatScreen(
    vm: ChatViewModel,
    isMain: Boolean,
    bottomReserved: Dp,
    onBack: (() -> Unit)?,
    onOpenSettings: () -> Unit,
    autoStart: Boolean = false,
    onOpenApprovals: () -> Unit = {},
    onMenu: (() -> Unit)? = null,
) {
    val c = Pixie.colors
    androidx.compose.runtime.LaunchedEffect(autoStart) { if (autoStart) vm.startIfPending() }
    androidx.compose.runtime.LaunchedEffect(Unit) { if (isMain) { kotlinx.coroutines.delay(1200); vm.resumeIfInterrupted() } }
    val conversation by vm.conversation.collectAsState()
    val messages by vm.messages.collectAsState()
    val persona by vm.persona.collectAsState()
    val personas by vm.personas.collectAsState()
    val stream by vm.stream.collectAsState()
    val hasKey by vm.hasKey.collectAsState()
    val projects by vm.projects.collectAsState()
    val agentName by vm.agentName.collectAsState()
    val accent = Accents.byId(persona?.accent ?: 0)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    val pixieApp = context.applicationContext as app.pixie.PixieApp
    val modeNow by pixieApp.prefs.mode.collectAsState()
    val pendingApprovals by remember { pixieApp.repo.actions.observePendingCount() }.collectAsState(0)
    val pending = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    var showAttach by remember { mutableStateOf(false) }
    var ingesting by remember { mutableStateOf(false) }
    var attachNote by remember { mutableStateOf<String?>(null) }
    val voice = remember { app.pixie.voice.VoiceInput(context) }
    val listening by voice.listening.collectAsState()
    val level by voice.level.collectAsState()
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { voice.cancel() } }

    fun ingest(uris: List<android.net.Uri>) {
        scope.launch {
            ingesting = true
            var any = false
            uris.forEach { u ->
                val r = app.pixie.ai.Attachments.ingest(context, u)
                if (r.isEmpty()) attachNote = "Dieses Dateiformat kann ich nicht lesen. Ich verstehe Bilder, PDFs und Textdateien." else { pending.addAll(r); any = true }
            }
            if (any) attachNote = null
            ingesting = false
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickImages()) { uris -> if (uris.isNotEmpty()) ingest(uris.take(6)) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) ingest(uris.take(6)) }
    var showMicExplain by remember { mutableStateOf(false) }
    val writing by voice.writing.collectAsState()
    fun beginVoice() {
        val base = input.trim()
        voice.start(onText = { t, _ -> input = (base + " " + t).trim() }, onEnd = { err -> if (err != null) Toast.makeText(context, app.pixie.voice.VoiceInput.message(err), Toast.LENGTH_LONG).show() })
    }
    fun onMicTap() {
        val p = voice.problem()
        when {
            listening -> voice.stop()
            writing -> {}
            p != null -> Toast.makeText(context, app.pixie.voice.VoiceInput.message(p), Toast.LENGTH_LONG).show()
            pixieApp.prefs.autopilotState("mic_ok").isEmpty() -> showMicExplain = true
            else -> beginVoice()
        }
    }

    // Beim Senden oder wenn eine Antwort beginnt, ruhig nach unten rutschen.
    val newestId = messages?.lastOrNull()?.id
    val newestIsUser = messages?.lastOrNull()?.role == "user"
    LaunchedEffect(newestId, stream?.messageId) {
        if (newestIsUser || stream != null) listState.animateScrollToItem(0)
    }

    val browserOwner by pixieApp.browser.owner.collectAsState()
    val browserWorking by pixieApp.browser.working.collectAsState()
    val browserControl by pixieApp.browser.control.collectAsState()
    val ownsBrowser = browserOwner == vm.conversationId
    // Sobald die Antwort fertig ist, geht die Figur schon nach oben, auch wenn der Text noch einblendet.
    val working = stream != null && stream?.done != true
    val figure = rememberChatFigure(vm.conversationId, working, stream?.tool, ownsBrowser && browserWorking, ownsBrowser && browserControl)

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            ChatHeader(
                title = if (isMain) agentName else (conversation?.title ?: ""),
                persona = persona,
                thinkingMode = conversation?.thinking == true,
                isPrivate = conversation?.isPrivate == true,
                localMode = modeNow == "local",
                accent = accent,
                conversationId = vm.conversationId,
                provider = stream?.provider,
                switchedFrom = stream?.switchedFrom,
                onBack = onBack,
                onMenu = onMenu,
                onMore = { showOptions = true },
                isMain = isMain,
                figure = figure,
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val list = messages
                when {
                    list == null -> LoadingMessages()
                    list.isEmpty() && stream == null -> ChatEmpty(
                        agentName = agentName, accent = accent, hasKey = hasKey,
                        onOpenSettings = onOpenSettings,
                        onPick = { vm.send(it) },
                    )
                    else -> MessageList(
                        list = list, stream = stream, accent = accent, hasKey = hasKey, listState = listState,
                        onRetry = vm::retry, onFinished = vm::finishReveal, onOpenSettings = onOpenSettings,
                    )
                }
                val showDown by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 300 } }
                androidx.compose.animation.AnimatedVisibility(
                    showDown,
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
                    enter = fadeIn(Pixie.motion.fade()) + scaleIn(Pixie.motion.bouncy(), initialScale = 0.7f),
                    exit = fadeOut(Pixie.motion.fade()) + scaleOut(Pixie.motion.fade(), targetScale = 0.7f),
                ) {
                    Box(
                        Modifier.size(40.dp).pressable(haptic = true, onClick = { scope.launch { listState.animateScrollToItem(0) } })
                            .background(c.surface2, CircleShape).hairBorder(c.lineStrong, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { PIconView(PIcon.ArrowDown, c.text, size = 20.dp) }
                }
            }
            if (ownsBrowser) BrowserCard(pixieApp)
            val unanswered by vm.unanswered.collectAsState()
            if (unanswered && !working) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PText("Hier wurde ich unterbrochen.", Pixie.type.callout, Modifier.weight(1f), color = c.textSecondary)
                PixieButton("Weitermachen", vm::continueUnanswered, compact = true, accent = accent)
            }
            if (working) {
                val paused by vm.paused.collectAsState()
                WorkRow(figure, stream, paused, ownsBrowser && browserWorking, onPause = { vm.togglePause() })
            }
            val imeVisible = false
            val extra by animateDpAsState(if (imeVisible) 0.dp else bottomReserved, Pixie.motion.spatial(), label = "composerInset")
            Composer(
                input = input,
                onInput = { input = it },
                busy = stream != null,
                accent = accent,
                placeholder = "Schreib mir was …",
                onSend = { val t = input; val a = pending.toList(); input = ""; pending.clear(); vm.send(t, a) },
                onStop = vm::stop,
                onMic = ::onMicTap,
                onPlus = { showAttach = true },
                attachments = pending,
                onRemoveAttachment = { pending.remove(it) },
                busyIngest = ingesting || writing,
                note = attachNote,
                listening = listening,
                level = level,
                pendingApprovals = pendingApprovals,
                onOpenApprovals = onOpenApprovals,
                modifier = Modifier.imePadding().padding(bottom = extra.coerceAtLeast(0.dp)),
            )
        }
        FigureTraveller(figure, Modifier.fillMaxSize())
    }

    ApprovalPopup(pixieApp, vm.conversationId)

    if (showAttach) {
        PixieSheet(onDismiss = { showAttach = false }) { dismiss ->
            Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PText("Anhängen", Pixie.type.title2)
                PText("Bilder und PDF-Seiten (bis zu 10) schaue ich mir an, Word, Excel, PowerPoint und Textdateien lese ich. Was du anhängst, geht nur an deinen KI-Anbieter.", Pixie.type.footnote, color = Pixie.colors.textSecondary, maxLines = 4)
                PixieButton("Bilder auswählen", { dismiss(); gallery.launch(Unit) }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = PIcon.Image)
                PixieButton("Datei (PDF, Word, Excel, Text …)", { dismiss(); filePicker.launch(app.pixie.ai.Attachments.pickable) }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = PIcon.File)
                PixieButton("Optionen des Gesprächs", { dismiss(); showOptions = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost, icon = PIcon.Sliders)
                Spacer(Modifier.height(4.dp))
            }
        }
    }
    if (showMicExplain) {
        PixieSheet(onDismiss = { showMicExplain = false }) { dismiss ->
            Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PText("Darf ich zuhören?", Pixie.type.title2)
                PText("Das Mikrofon ist nur an, solange du sprichst. Nach einer kurzen Pause höre ich auf. Zum Aufschreiben geht die Aufnahme an deinen KI-Anbieter (Groq oder Gemini). Pixie selbst speichert sie nicht.", Pixie.type.callout, color = Pixie.colors.textSecondary, maxLines = 6)
                PixieButton("Verstanden, zuhören", { dismiss(); pixieApp.prefs.setAutopilotState("mic_ok", "1"); beginVoice() }, Modifier.fillMaxWidth(), icon = PIcon.Mic, accent = accent)
                Spacer(Modifier.height(4.dp))
            }
        }
    }
    if (showOptions) {
        OptionsSheet(
            conversation = conversation,
            personas = personas,
            onDismiss = { showOptions = false },
            onThinking = vm::setThinking,
            onPrivate = vm::setPrivate,
            onPersona = vm::setPersona,
            onClear = vm::clear,
            projects = projects,
            onProject = vm::setProject,
        )
    }
}

@Composable
private fun ChatHeader(
    title: String,
    persona: PersonaEntity?,
    thinkingMode: Boolean,
    isPrivate: Boolean,
    localMode: Boolean,
    accent: AccentPalette,
    conversationId: String,
    provider: String?,
    switchedFrom: String?,
    onBack: (() -> Unit)?,
    onMenu: (() -> Unit)? = null,
    onMore: () -> Unit,
    isMain: Boolean,
    figure: ChatFigure,
) {
    val c = Pixie.colors
    Box(Modifier.fillMaxWidth().statusBarsPadding().height(60.dp), contentAlignment = Alignment.Center) {
    if (isMain) FigureHome(figure, Modifier.sharedElement("avatar-$conversationId"))
    Row(
        Modifier.fillMaxSize().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) PixieIconButton(PIcon.ChevronLeft, onBack, "Zurück") else if (onMenu != null) PixieIconButton(PIcon.List, onMenu, "Menü") else Spacer(Modifier.size(12.dp))
        if (!isMain) FigureHome(figure, Modifier.sharedElement("avatar-$conversationId"))
        // Im Hauptchat bleibt die Mitte für die Figur frei.
        Column((if (isMain) Modifier.widthIn(max = 124.dp) else Modifier.weight(1f)).padding(horizontal = 12.dp)) {
            PText(title, Pixie.type.headline, maxLines = 1)
            val sub = buildString {
                append(persona?.name ?: "")
                if (thinkingMode) append(" · Denkmodus")
                if (isPrivate) append(" · Privat")
                if (localMode) append(" · Lokal")
            }
            PText(sub, Pixie.type.caption, color = c.textSecondary, maxLines = 1)
        }
        if (isMain) Spacer(Modifier.weight(1f))
        AnimatedVisibility(
            provider != null,
            enter = fadeIn(Pixie.motion.fade()) + scaleIn(Pixie.motion.bouncy(), initialScale = 0.8f),
            exit = fadeOut(Pixie.motion.fade()),
        ) {
            AnimatedContent(
                provider.orEmpty() to switchedFrom,
                transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) },
                label = "providerChip",
            ) { (p, from) ->
                Row(
                    Modifier.background(c.surface2, CircleShape).hairBorder(c.line, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val t = rememberInfiniteTransition(label = "dot")
                    val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "dotA")
                    Box(Modifier.size(6.dp).graphicsLayer { alpha = a }.background(accent.a, CircleShape))
                    PText(if (from != null) "$from → $p" else p, Pixie.type.caption2, color = c.textSecondary, maxLines = 1)
                }
            }
        }
        PixieIconButton(PIcon.More, onMore, "Optionen")
    }
    }
}

@Composable
private fun LoadingMessages() {
    Column(Modifier.fillMaxSize().padding(Space.screen), verticalArrangement = Arrangement.Bottom) {
        Box(Modifier.align(Alignment.End).fillMaxWidth(0.5f).height(44.dp).shimmer(RoundedCornerShape(Radii.bubble)))
        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth(0.9f).height(16.dp).shimmer())
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(0.7f).height(16.dp).shimmer())
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(0.4f).height(16.dp).shimmer())
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun ChatEmpty(
    agentName: String, accent: AccentPalette, hasKey: Boolean, onOpenSettings: () -> Unit, onPick: (String) -> Unit,
) {
    val greeting = remember(agentName) { Defaults.greetings(agentName).random() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        EmptyState(
            title = greeting,
            text = if (hasKey) "Frag mich irgendwas. Oder such dir unten einen Startschuss aus." else "Damit ich antworten kann, brauche ich noch einen kostenlosen Schlüssel von Google.",
            accent = accent,
            action = {
                if (!hasKey) {
                    PixieButton("Schlüssel eintragen", onOpenSettings, accent = accent, icon = PIcon.Lock)
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Erzähl mir einen guten Witz", "Erkläre mir etwas Neues in drei Sätzen", "Hilf mir, meinen Tag zu planen").forEach { s ->
                            PixieButton(s, { onPick(s) }, kind = ButtonKind.Secondary, compact = true)
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun MessageList(
    list: List<MessageEntity>,
    stream: StreamState?,
    accent: AccentPalette,
    hasKey: Boolean,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onRetry: (String) -> Unit,
    onFinished: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val streamId = stream?.messageId
    val shown = remember(list, streamId) { list.filter { it.id != streamId }.asReversed() }
    val now = remember { System.currentTimeMillis() }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        reverseLayout = true,
        contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (stream != null && !(stream.text.isEmpty() && stream.done)) {
            item(key = "stream") { StreamingMessage(stream, accent, onFinished) }
        }
        items(shown, key = { it.id }) { m ->
            when {
                m.role == "user" -> UserBubble(m, fresh = m.createdAt >= now - 1500)
                m.isError -> ErrorCard(m, hasKey, accent, onRetry = { onRetry(m.id) }, onOpenSettings = onOpenSettings)
                else -> AssistantMessage(m, accent)
            }
        }
    }
}

@Composable
private fun UserBubble(m: MessageEntity, fresh: Boolean) {
    val c = Pixie.colors
    Row(Modifier.fillMaxWidth().staggerIn(0, fresh), horizontalArrangement = Arrangement.End) {
        val shape = RoundedCornerShape(topStart = Radii.bubble, topEnd = Radii.bubble, bottomStart = Radii.bubble, bottomEnd = 6.dp)
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val entries = remember(m.attachmentsJson) { app.pixie.ai.ChatPipeline.attachmentsOf(m) }
        val imgs = remember(entries) { entries.filter { app.pixie.ai.Attachments.isImage(it) }.map { app.pixie.ai.Attachments.file(ctx, it).absolutePath } }
        val docs = remember(entries) { entries.filter { !app.pixie.ai.Attachments.isImage(it) } }
        Column(Modifier.widthIn(max = 560.dp).background(c.userBubble, shape).hairBorder(c.line, shape).padding(horizontal = 16.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            docs.forEach { app.pixie.ui.components.AttachmentChip(it) }
            if (imgs.isNotEmpty()) {
                app.pixie.ui.components.ThumbRow(imgs.take(3), 100.dp)
                if (imgs.size > 3) PText("+ ${imgs.size - 3} weitere Seiten/Bilder", Pixie.type.caption, color = c.textSecondary)
            }
            PText(m.text, Pixie.type.body)
        }
    }
}

@Composable
private fun AssistantMessage(m: MessageEntity, accent: AccentPalette) {
    val c = Pixie.colors
    val clipboard = LocalClipboard.current
    val haptics = Pixie.haptics
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }
    val sources = remember(m.sourcesJson) {
        m.sourcesJson?.let { runCatchingC { app.pixie.ai.AppJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Source.serializer()), it) }.getOrNull() }.orEmpty()
    }
    val activity = remember(m.activityJson) {
        m.activityJson?.let { runCatchingC { app.pixie.ai.AppJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), it) }.getOrNull() }.orEmpty()
    }
    Column(Modifier.fillMaxWidth()) {
        if (activity.isNotEmpty()) { ActivityLine(activity); Spacer(Modifier.height(8.dp)) }
        MarkdownText(m.text, accent)
        val outs = remember(m.attachmentsJson) { app.pixie.ai.ChatPipeline.attachmentsOf(m).filter { app.pixie.ai.Attachments.isOut(it) } }
        outs.forEach { e -> Spacer(Modifier.height(10.dp)); app.pixie.ui.components.OutputFileCard(e, accent) }
        if (sources.isNotEmpty()) { Spacer(Modifier.height(10.dp)); SourceChips(sources, accent) }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (m.provider != null) PText("via ${m.provider}", Pixie.type.caption2, color = c.textTertiary, maxLines = 1)
            val speaker = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.pixie.PixieApp).speaker
            val speakingId by speaker.speaking.collectAsState()
            if (app.pixie.pc.PcFeatures.VOICE) Box(Modifier.padding(start = 4.dp).size(36.dp).pressable(onClick = { speaker.toggle(m.id, m.text) }), contentAlignment = Alignment.Center) {
                PIconView(PIcon.Speaker, if (speakingId == m.id) accent.a else c.textTertiary, size = 17.dp)
            }
            Box(
                Modifier.size(36.dp).pressable(onClick = {
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Pixie", m.text))) }
                    haptics.confirm(); copied = true
                }),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(copied, transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) }, label = "copyMsg") { done ->
                    PIconView(if (done) PIcon.Check else PIcon.Copy, if (done) c.success else c.textTertiary, size = 17.dp)
                }
            }
        }
    }
}

/** Kleine Spur dessen, was Pixie unterwegs getan hat. */
@Composable
internal fun ActivityLine(items: List<String>) {
    val c = Pixie.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.take(6).forEach { a ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PIconView(PIcon.Sparkles, c.textTertiary, size = 12.dp, strokeWidth = 2f)
                PText(a, Pixie.type.caption, color = c.textTertiary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ErrorCard(m: MessageEntity, hasKey: Boolean, accent: AccentPalette, onRetry: () -> Unit, onOpenSettings: () -> Unit) {
    val c = Pixie.colors
    val shape = RoundedCornerShape(Radii.lg)
    Column(
        Modifier.fillMaxWidth().background(c.danger.copy(alpha = 0.08f), shape).hairBorder(c.danger.copy(alpha = 0.35f), shape).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PIconView(PIcon.Info, c.danger, size = 20.dp)
            PText(m.text, Pixie.type.callout, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PixieButton("Nochmal", onRetry, kind = ButtonKind.Secondary, icon = PIcon.Refresh, compact = true)
            if (!hasKey || m.text.contains("Schlüssel")) PixieButton("Einstellungen", onOpenSettings, kind = ButtonKind.Ghost, accent = accent, compact = true)
        }
    }
}

/**
 * Die ankommende Antwort. Ein eigener Takt blendet den Text gleichmäßig ein,
 * egal wie unregelmäßig die Daten vom Anbieter kommen. Die letzten Zeichen schimmern weich herein.
 */
@Composable
private fun StreamingMessage(state: StreamState, accent: AccentPalette, onFinished: () -> Unit) {
    val target by rememberUpdatedState(state.text)
    val done by rememberUpdatedState(state.done)
    val finished by rememberUpdatedState(onFinished)
    var shown by remember(state.messageId) { mutableIntStateOf(0) }
    val reduce = Pixie.motion.reduce

    LaunchedEffect(state.messageId) {
        while (true) {
            androidx.compose.runtime.withFrameNanos { }
            val len = target.length
            if (shown < len) {
                val backlog = len - shown
                var next = if (reduce) len else min(len, shown + max(1, ceil(backlog / 20.0).toInt()))
                if (next in 1 until len && Character.isHighSurrogate(target[next - 1])) next++
                shown = next
            } else if (done) {
                finished()
                break
            } else {
                // Nichts Neues: schlafen, bis Text kommt, statt in jedem Bild nachzusehen.
                androidx.compose.runtime.snapshotFlow { target.length > shown || done }.first { it }
            }
        }
    }

    val visible = remember(shown, state.text) { target.take(shown) }
    val blocks = remember(visible) { app.pixie.ui.components.Markdown.parse(visible) }
    Column(Modifier.fillMaxWidth()) {
        if (state.activity.isNotEmpty()) { ActivityLine(state.activity); Spacer(Modifier.height(8.dp)) }
        // Was Pixie gerade macht, steht unten in der Arbeitszeile bei der Figur.
        if (visible.isNotEmpty()) MarkdownBlocks(blocks, accent, tailFade = if (reduce) 0 else 14)
    }
}

/** Die eine Zeile über dem Eingabefeld, solange Pixie arbeitet: links der Platz für die Figur (und den Laptop), daneben was sie tut. */
@Composable
private fun WorkRow(figure: ChatFigure, stream: StreamState?, paused: Boolean, browsing: Boolean, onPause: () -> Unit) {
    val c = Pixie.colors
    val label = when {
        paused -> "Pausiert nach dem aktuellen Schritt"
        stream?.switchedFrom != null && stream.text.isEmpty() -> "Limit erreicht, ich frage ${stream.provider ?: "jemand anderen"} …"
        stream?.plan != null && stream.text.isEmpty() -> stream.plan
        browsing -> "Pixie ist im Browser …"
        app.pixie.ui.components.Mascot.isInternetTool(stream?.tool) -> "Pixie sucht …"
        !stream?.text.isNullOrEmpty() -> "Pixie schreibt …"
        !stream?.activity.isNullOrEmpty() -> "Pixie arbeitet …"
        else -> "Pixie denkt nach …"
    }
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(40.dp).onGloballyPositioned { figure.work = it.boundsInRoot().center })
        // Der Text rückt zur Seite, wenn der Laptop dazukommt.
        PText(label, Pixie.type.callout, Modifier.weight(1f).graphicsLayer { translationX = figure.move * LaptopShift.toPx() * 1.75f }.padding(start = 10.dp, end = 42.dp), color = c.textSecondary, maxLines = 1)
        PixieButton(if (paused) "Weiter" else "Pause", onPause, kind = ButtonKind.Secondary, compact = true)
    }
}

@Composable
private fun Composer(
    input: String,
    onInput: (String) -> Unit,
    busy: Boolean,
    accent: AccentPalette,
    placeholder: String,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onMic: () -> Unit,
    onPlus: () -> Unit,
    attachments: List<String>,
    onRemoveAttachment: (String) -> Unit,
    busyIngest: Boolean,
    note: String?,
    listening: Boolean,
    level: Float,
    pendingApprovals: Int,
    onOpenApprovals: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Pixie.colors
    val haptics = Pixie.haptics
    val mode = when { busy -> 2; input.isNotBlank() || attachments.isNotEmpty() -> 1; listening -> 3; else -> 0 }
    val fill by animateFloatAsState(if (mode == 0) 0f else 1f, Pixie.motion.effects(), label = "sendFill")
    val pulse by animateFloatAsState(if (mode == 3) 1f + level * 0.35f else 1f, Pixie.motion.bouncy(), label = "micPulse")
    val shape = RoundedCornerShape(26.dp)
    Column(modifier.fillMaxWidth()) {
    if (pendingApprovals > 0) {
        Row(
            Modifier.padding(horizontal = 12.dp).fillMaxWidth().pressable(pressedScale = 0.98f, onClick = onOpenApprovals)
                .background(accent.a.copy(alpha = 0.14f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PIconView(PIcon.Shield, accent.a, size = 18.dp)
            PText(if (pendingApprovals == 1) "Ein Vorschlag wartet auf deine Freigabe" else "$pendingApprovals Vorschläge warten auf deine Freigabe", Pixie.type.footnote, Modifier.weight(1f), maxLines = 2)
            PIconView(PIcon.ChevronRight, c.textTertiary, size = 16.dp)
        }
    }
    if (attachments.isNotEmpty() || busyIngest || note != null) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                attachments.filter { app.pixie.ai.Attachments.isImage(it) }.let { imgs ->
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    imgs.forEach { e ->
                        Box {
                            app.pixie.ui.components.Thumbnail(app.pixie.ai.Attachments.file(ctx, e).absolutePath, 64.dp)
                            Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(22.dp).background(Color(0xAA000000), CircleShape).pressable(onClick = { onRemoveAttachment(e) }), contentAlignment = Alignment.Center) {
                                PIconView(PIcon.Close, Color.White, size = 12.dp, strokeWidth = 2.4f)
                            }
                        }
                    }
                }
                attachments.filter { !app.pixie.ai.Attachments.isImage(it) }.forEach { e -> app.pixie.ui.components.AttachmentChip(e, onRemove = { onRemoveAttachment(e) }) }
                if (busyIngest) app.pixie.ui.components.PixieProgressRing(null, 24.dp, 2.dp, accent.a)
            }
            if (note != null) PText(note, Pixie.type.footnote, color = c.danger, maxLines = 3)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.size(44.dp).pressable(haptic = true, onClick = onPlus).background(c.surface2, CircleShape).hairBorder(c.line, CircleShape),
            contentAlignment = Alignment.Center,
        ) { PIconView(PIcon.Plus, c.text, size = 22.dp) }
        Row(
            Modifier.weight(1f).heightIn(min = 44.dp).background(c.surface2, shape).hairBorder(c.line, shape).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 11.dp)) {
                if (input.isEmpty()) PText(placeholder, Pixie.type.body, color = c.textTertiary, maxLines = 1)
                BasicTextField(
                    input, onInput,
                    textStyle = Pixie.type.body.copy(color = c.text),
                    cursorBrush = SolidColor(accent.a),
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                        // Enter sendet, Umschalt und Enter macht eine neue Zeile.
                        if ((e.key != Key.Enter && e.key != Key.NumPadEnter) || e.isShiftPressed) return@onPreviewKeyEvent false
                        if (e.type == KeyEventType.KeyDown && mode == 1) onSend()
                        true
                    },
                )
            }
            Box(
                Modifier.padding(bottom = 4.dp).size(36.dp).graphicsLayer { scaleX = pulse; scaleY = pulse }
                    .pressable(pressedScale = 0.9f, onClick = {
                        when (mode) {
                            0, 3 -> { haptics.light(); onMic() }
                            1 -> { haptics.confirm(); onSend() }
                            else -> { haptics.reject(); onStop() }
                        }
                    })
                    .clip(CircleShape)
                    .drawBehind {
                        drawRect(c.surface3)
                        drawRect(accent.brush, alpha = fill)
                    }
                    .semantics { contentDescription = when (mode) { 1 -> "Senden"; 2 -> "Stopp"; else -> "Mikrofon" } },
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    mode,
                    transitionSpec = {
                        (fadeIn(Pixie.motion.fade(180)) + scaleIn(Pixie.motion.bouncy(), initialScale = 0.5f)) togetherWith
                            (fadeOut(Pixie.motion.fade(120)) + scaleOut(Pixie.motion.fade(120), targetScale = 0.5f))
                    },
                    label = "sendMorph",
                ) { m ->
                    when (m) {
                        0 -> PIconView(PIcon.Mic, c.text, size = 20.dp)
                        3 -> PIconView(PIcon.Mic, Ink, size = 20.dp, strokeWidth = 2.2f)
                        1 -> PIconView(PIcon.ArrowUp, Ink, size = 20.dp, strokeWidth = 2.2f)
                        else -> PIconView(PIcon.Stop, Ink, size = 20.dp, strokeWidth = 2.4f)
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun OptionsSheet(
    conversation: ConversationEntity?,
    personas: List<PersonaEntity>,
    onDismiss: () -> Unit,
    onThinking: (Boolean) -> Unit,
    onPrivate: (Boolean) -> Unit,
    onPersona: (String) -> Unit,
    onClear: () -> Unit,
    projects: List<app.pixie.data.ProjectEntity>,
    onProject: (String?) -> Unit,
) {
    val c = Pixie.colors
    val haptics = Pixie.haptics
    var confirmClear by remember { mutableStateOf(false) }
    PixieSheet(onDismiss) { dismiss ->
        Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PText("Optionen", Pixie.type.title2)
            GroupCard {
                SettingRow(
                    "Denkmodus", subtitle = "Gründlicher nachdenken bei schweren Fragen. Dauert etwas länger.",
                    icon = PIcon.Bulb,
                    trailing = { PixieSwitch(conversation?.thinking == true, onThinking) },
                )
                Hairline(Modifier.padding(start = 54.dp))
                SettingRow(
                    "Privatmodus", subtitle = "Dieses Gespräch wird nicht im Gedächtnis gespeichert.",
                    icon = PIcon.Lock,
                    trailing = { PixieSwitch(conversation?.isPrivate == true, onPrivate) },
                )
            }
            PText("Persönlichkeit", Pixie.type.subhead, color = c.textSecondary)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                personas.forEach { p ->
                    val on = p.id == conversation?.personaId
                    val acc = Accents.byId(p.accent)
                    val bg by animateFloatAsState(if (on) 1f else 0f, Pixie.motion.effects(), label = "personaChip")
                    Row(
                        Modifier.pressable(onClick = { if (!on) { haptics.snap(); onPersona(p.id) } })
                            .clip(CircleShape)
                            .drawBehind { drawRect(c.surface2); drawRect(acc.brush, alpha = bg * 0.9f) }
                            .hairBorder(c.line, CircleShape)
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PixieAvatar(20.dp, accent = acc, glow = false)
                        PText(p.name, Pixie.type.subhead, color = if (on) Ink else c.text, maxLines = 1)
                    }
                }
            }
            if (projects.isNotEmpty()) {
                PText("Projekt", Pixie.type.subhead, color = c.textSecondary)
                ChipScroller {
                    PixieChip("Keins", conversation?.projectId == null, { onProject(null) })
                    projects.forEach { p -> PixieChip(p.name, conversation?.projectId == p.id, { onProject(p.id) }, Accents.byId(p.accent)) }
                }
            }
            Spacer(Modifier.height(2.dp))
            AnimatedContent(confirmClear, transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) }, label = "clear") { sure ->
                if (!sure) {
                    PixieButton("Gespräch leeren", { confirmClear = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Danger, icon = PIcon.Trash)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PixieButton("Abbrechen", { confirmClear = false }, Modifier.weight(1f), kind = ButtonKind.Secondary)
                        PixieButton("Ja, leeren", { onClear(); dismiss() }, Modifier.weight(1f), kind = ButtonKind.Danger)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

