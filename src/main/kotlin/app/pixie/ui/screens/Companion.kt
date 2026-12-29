package app.pixie.ui.screens

import android.app.Application
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.data.Defaults
import app.pixie.voice.VoiceInput
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PIconView
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieAvatar
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieChip
import app.pixie.ui.components.PixieIconButton
import app.pixie.ui.components.PixieSheet
import app.pixie.ui.components.pressable
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Space
import app.pixie.voice.Speaker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

enum class CompanionState { Idle, Listening, Thinking, Speaking }

/** Pixie als Gesprächspartner: zuhören, nachdenken, antworten und vorlesen, als Schleife. Der Verlauf läuft im Hauptchat mit. */
class CompanionViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    val voice = VoiceInput(app)

    private val _state = MutableStateFlow(CompanionState.Idle)
    val state: StateFlow<CompanionState> = _state
    private val _transcript = MutableStateFlow("")
    val transcript: StateFlow<String> = _transcript
    private val _answer = MutableStateFlow("")
    val answer: StateFlow<String> = _answer
    private val _handsFree = MutableStateFlow(false)
    val handsFree: StateFlow<Boolean> = _handsFree
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    private var sawSpeaking = false

    init {
        viewModelScope.launch { voice.writing.collect { if (it && _state.value == CompanionState.Listening) _state.value = CompanionState.Thinking } }
        viewModelScope.launch {
            pixie.speaker.speaking.collect { id ->
                if (_state.value == CompanionState.Speaking) {
                    if (id != null) sawSpeaking = true
                    else if (sawSpeaking) { _state.value = CompanionState.Idle; if (_handsFree.value) { kotlinx.coroutines.delay(500); startListening() } }
                }
            }
        }
    }

    fun setHandsFree(v: Boolean) { _handsFree.value = v }
    fun canListen() = voice.isAvailable()

    fun startListening() {
        if (_state.value == CompanionState.Thinking) return
        pixie.speaker.stop()
        _error.value = null; _transcript.value = ""; _state.value = CompanionState.Listening
        voice.start(
            onText = { t, _ -> _transcript.value = t },
            onEnd = { err ->
                val t = _transcript.value.trim()
                if (err == null && t.isNotEmpty()) send(t)
                else { _state.value = CompanionState.Idle; if (err != null) _error.value = app.pixie.voice.VoiceInput.message(err) }
            },
        )
    }

    fun stopListening() { voice.stop(); if (_state.value == CompanionState.Listening) _state.value = CompanionState.Thinking }

    fun stopAll() { voice.cancel(); pixie.speaker.stop(); _handsFree.value = false; _state.value = CompanionState.Idle }

    private fun send(text: String) {
        _state.value = CompanionState.Thinking
        pixie.appScope.launch {
            val a = pixie.headless.reply(Defaults.MAIN_ID, text, spoken = true)
            if (a == null) { _error.value = "Gerade geht das nicht. Sind wir online und ist ein Schlüssel oder das lokale Modell bereit?"; _state.value = CompanionState.Idle; return@launch }
            _answer.value = Speaker.plain(a)
            sawSpeaking = false
            _state.value = CompanionState.Speaking
            pixie.speaker.speak("companion-${System.nanoTime()}", a)
        }
    }

    override fun onCleared() { voice.cancel(); pixie.speaker.stop() }
}

@Composable
fun CompanionScreen(vm: CompanionViewModel, onBack: () -> Unit) {
    val c = Pixie.colors
    val ctx = LocalContext.current
    val state by vm.state.collectAsState()
    val transcript by vm.transcript.collectAsState()
    val answer by vm.answer.collectAsState()
    val hands by vm.handsFree.collectAsState()
    val error by vm.error.collectAsState()
    val level by vm.voice.level.collectAsState()
    val app = ctx.applicationContext as PixieApp
    val persona by remember { app.repo.personas.observeAll() }.collectAsState(emptyList())
    val defaultId by app.prefs.defaultPersona.collectAsState()
    val acc = Accents.byId(persona.firstOrNull { it.id == defaultId }?.accent ?: 0)
    val name by app.prefs.agentName.collectAsState()
    var explain by remember { mutableStateOf(false) }

    val t = rememberInfiniteTransition(label = "speak")
    val rhythm by t.animateFloat(0.15f, 0.9f, infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "rhythm")
    val energy = when (state) { CompanionState.Listening -> level; CompanionState.Speaking -> rhythm; else -> 0f }
    DisposableEffect(Unit) { onDispose { vm.stopAll() } }

    fun tapMic() {
        when {
            state == CompanionState.Listening -> vm.stopListening()
            state == CompanionState.Speaking -> vm.stopAll()
            vm.voice.problem() != null -> android.widget.Toast.makeText(ctx, app.pixie.voice.VoiceInput.message(vm.voice.problem()!!), android.widget.Toast.LENGTH_LONG).show()
            app.prefs.autopilotState("mic_ok").isEmpty() -> explain = true
            else -> vm.startListening()
        }
    }

    Box(Modifier.fillMaxSize().background(c.bg).drawBehind { drawRect(Brush.verticalGradient(listOf(acc.a.copy(alpha = if (c.isDark) 0.10f else 0.14f), Color.Transparent), endY = size.height * 0.6f)) }) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                PixieIconButton(PIcon.ChevronLeft, onBack, "Zurück")
                PText(name, Pixie.type.headline, Modifier.weight(1f))
                PixieChip("Freisprech", hands, { vm.setHandsFree(!hands) }, acc, icon = PIcon.Speaker)
                androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
            }
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Space.screen), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                PixieAvatar(220.dp, accent = acc, thinking = state == CompanionState.Thinking, energy = energy)
                androidx.compose.foundation.layout.Spacer(Modifier.size(24.dp))
                AnimatedContent(state, transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) }, label = "companionState") { s ->
                    PText(
                        when (s) { CompanionState.Idle -> "Tipp aufs Mikrofon und sprich mit mir."; CompanionState.Listening -> "Ich höre zu …"; CompanionState.Thinking -> "Ich denke nach …"; CompanionState.Speaking -> "Ich antworte …" },
                        Pixie.type.title2, color = c.textSecondary, align = TextAlign.Center,
                    )
                }
                androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (transcript.isNotBlank() && state != CompanionState.Idle) PText("„$transcript“", Pixie.type.callout, color = c.textTertiary, align = TextAlign.Center, maxLines = 4)
                    if (answer.isNotBlank() && (state == CompanionState.Speaking || state == CompanionState.Idle)) PText(answer, Pixie.type.body, align = TextAlign.Center, maxLines = 12, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    error?.let { PText(it, Pixie.type.footnote, color = c.danger, align = TextAlign.Center, maxLines = 3) }
                }
            }
            Box(Modifier.fillMaxWidth().padding(bottom = 28.dp), contentAlignment = Alignment.Center) {
                val pulse = 1f + 0.18f * energy
                Box(
                    Modifier.size(84.dp).graphicsLayer { scaleX = pulse; scaleY = pulse }.pressable(pressedScale = 0.92f, haptic = true, onClick = ::tapMic)
                        .background(if (state == CompanionState.Idle) acc.brush else Brush.linearGradient(listOf(acc.b, acc.a)), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    PIconView(if (state == CompanionState.Listening || state == CompanionState.Speaking) PIcon.Stop else PIcon.Mic, Color(0xFF0A0A10), size = 34.dp, strokeWidth = 2.2f)
                }
            }
        }
    }

    if (explain) {
        PixieSheet(onDismiss = { explain = false }) { dismiss ->
            Column(Modifier.padding(horizontal = Space.screen), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PText("Darf ich zuhören?", Pixie.type.title2)
                PText("Das Mikrofon ist nur an, solange du sprichst. Zum Aufschreiben geht die Aufnahme an deinen KI-Anbieter (Groq oder Gemini). Pixie selbst speichert sie nicht.", Pixie.type.callout, color = c.textSecondary, maxLines = 5)
                PixieButton("Verstanden, zuhören", { dismiss(); app.prefs.setAutopilotState("mic_ok", "1"); vm.startListening() }, Modifier.fillMaxWidth(), icon = PIcon.Mic, accent = acc)
            }
        }
    }
}
