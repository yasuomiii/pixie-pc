package app.pixie.ui.screens

import app.pixie.agent.RunControl
import app.pixie.data.RunStatus
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.ai.AgentRunner
import app.pixie.ai.MemoryAutopilot
import app.pixie.util.logged
import app.pixie.util.runCatchingC
import app.pixie.ai.ChatPipeline
import app.pixie.ai.AiException
import app.pixie.ai.Msg
import app.pixie.ai.ToolContext
import app.pixie.ai.Tools
import app.pixie.ai.AiExceptionWithProvider
import app.pixie.ai.PartialReplyException
import app.pixie.ai.Prompt
import app.pixie.ai.Turn
import app.pixie.data.ConversationEntity
import app.pixie.data.MessageEntity
import app.pixie.data.PersonaEntity
import app.pixie.data.ProviderIds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update

/** Zustand der Antwort, die gerade ankommt. */
data class StreamState(
    val messageId: String,
    val text: String = "",
    val provider: String? = null,
    /** Wurde im Verlauf auf einen anderen Anbieter gewechselt, steht hier der Hinweis. */
    val switchedFrom: String? = null,
    val done: Boolean = false,
    /** Was Pixie gerade tut: Suche, Rechnen, Merken ... */
    val activity: List<String> = emptyList(),
    /** Name des Werkzeugs, das gerade läuft. */
    val tool: String? = null,
    /** Aktueller Schritt des Plans, zum Beispiel "Schritt 2 von 4: Preise vergleichen". */
    val plan: String? = null,
)

class ChatViewModel(app: Application, val conversationId: String) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    private val repo = pixie.repo
    private val prefs = pixie.prefs
    private val engine = pixie.engine
    private val runner = AgentRunner(engine)

    val conversation: StateFlow<ConversationEntity?> = repo.conversations.observe(conversationId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** null heißt: lädt noch (dann zeigt die Oberfläche Platzhalter). */
    val messages: StateFlow<List<MessageEntity>?> = repo.messages.observe(conversationId)
        .map<List<MessageEntity>, List<MessageEntity>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val persona: StateFlow<PersonaEntity?> = conversation
        .map { it?.personaId }
        .flatMapLatest { id -> if (id == null) flowOf(null) else repo.personas.observe(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val personas: StateFlow<List<PersonaEntity>> = repo.personas.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _stream = MutableStateFlow<StreamState?>(null)
    val stream: StateFlow<StreamState?> = _stream.asStateFlow()

    val hasKey: StateFlow<Boolean> = kotlinx.coroutines.flow.combine(pixie.secure.present, prefs.mode) { keys, mode ->
        mode == "local" || keys.any { it in ProviderIds.order } || pixie.localModels.readyModel() != null
    }.stateIn(viewModelScope, SharingStarted.Eagerly, pixie.secure.present.value.any { it in ProviderIds.order } || prefs.mode.value == "local")

    val agentName = prefs.agentName

    private var job: Job? = null
    /** Pause und Fortsetzen für den laufenden Lauf. */
    val control = RunControl()
    val paused: StateFlow<Boolean> = control.paused
    @Volatile private var currentRun: String? = null
    @Volatile private var outcome: String = RunStatus.DONE

    fun togglePause() {
        control.toggle()
        currentRun?.let { id -> pixie.appScope.launch { pixie.tasks.setPaused(id, control.paused.value) } }
    }

    val isBusy: Boolean get() = _stream.value != null

    fun send(raw: String, attachments: List<String> = emptyList()) {
        if (isBusy) return
        val text = raw.trim().ifEmpty {
            when {
                attachments.isEmpty() -> return
                attachments.any { !app.pixie.ai.Attachments.isImage(it) } -> "Fasse das bitte zusammen."
                else -> "Beschreibe das bitte."
            }
        }
        app.pixie.autopilot.Patterns.onUserMessage(pixie, text)
        // Sofort sperren, damit kein zweites Senden dazwischenfunkt.
        _stream.value = StreamState(messageId = repo.newId())
        pixie.appScope.launch {
            repo.addMessage(
                MessageEntity(
                    id = repo.newId(), conversationId = conversationId, role = "user",
                    text = text, createdAt = System.currentTimeMillis(),
                    attachmentsJson = if (attachments.isEmpty()) null else app.pixie.ai.AppJson.encodeToString(
                        kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), attachments,
                    ),
                ),
            )
        }.invokeOnCompletion { generate() }
    }

    /**
     * Wurde der Prozess mitten in einer Antwort beendet (zum Beispiel von Android im Hintergrund), liegt die letzte Nachricht der Person
     * unbeantwortet da. Dann macht Pixie von selbst weiter, statt dass die Person nachfragen muss.
     */
    fun resumeIfInterrupted() {
        if (isBusy) return
        pixie.appScope.launch {
            val last = repo.messages.getForConversation(conversationId).lastOrNull() ?: return@launch
            val conv = repo.conversations.get(conversationId)
            // Automatische Aufgaben nimmt Android selbst wieder auf.
            if (last.role != "user" || conv?.isPrivate == true || last.text.startsWith("⏰")) return@launch
            if (isBusy) return@launch
            if (System.currentTimeMillis() - last.createdAt > 30 * 60_000L || app.pixie.agent.RunJournal.of(pixie.filesDir, conversationId, last.id).load().starts >= app.pixie.agent.RunJournal.MAX_STARTS) { _unanswered.value = true; return@launch }
            if (!pixie.tasks.tryClaim(conversationId)) return@launch
            _stream.value = StreamState(messageId = repo.newId())
            generate(claimed = true)
        }
    }

    private val _unanswered = MutableStateFlow(false)
    /** Die letzte Nachricht blieb liegen (Unterbrechung vor längerer Zeit). Dann bietet der Chat "Weitermachen" an. */
    val unanswered: StateFlow<Boolean> = _unanswered.asStateFlow()

    fun continueUnanswered() {
        if (isBusy) return
        _stream.value = StreamState(messageId = repo.newId())
        generate()
    }

    /** Für Gespräche, die von außen angelegt wurden (Teilen-Menü): beantwortet die letzte Nachricht, falls offen. */
    fun startIfPending() {
        if (isBusy) return
        _stream.value = StreamState(messageId = repo.newId())
        pixie.appScope.launch {
            val last = repo.messages.getForConversation(conversationId).lastOrNull()
            if (last == null || last.role != "user") { _stream.value = null; return@launch }
            generate()
        }
    }

    fun retry(errorMessageId: String) {
        if (isBusy) return
        _stream.value = StreamState(messageId = repo.newId())
        pixie.appScope.launch { repo.messages.delete(errorMessageId) }.invokeOnCompletion { generate() }
    }

    fun stop() {
        job?.cancel()
    }

    /** Wird von der Oberfläche gerufen, wenn der letzte Buchstabe eingeblendet wurde. */
    fun finishReveal() {
        _stream.value?.let { if (it.done) _stream.value = null }
    }

    private fun generate(claimed: Boolean = false) {
        _unanswered.value = false
        val streamId = _stream.value?.messageId ?: repo.newId().also { _stream.value = StreamState(it) }
        job = pixie.appScope.launch {
            if (!claimed) try { pixie.tasks.claim(conversationId) } catch (e: CancellationException) { _stream.value = null; throw e }
            try { answer(streamId) } finally { pixie.tasks.unclaim(conversationId) }
        }
    }

    private suspend fun answer(streamId: String) {
        run {
            control.resume()
            outcome = RunStatus.DONE
            val title = repo.messages.getForConversation(conversationId).lastOrNull { it.role == "user" }?.text.orEmpty().lineSequence().firstOrNull().orEmpty()
            val runId = pixie.tasks.start(conversationId, title.ifBlank { "Antwort" })
            currentRun = runId
            val conv = repo.conversations.get(conversationId)
            val asked = repo.messages.getForConversation(conversationId).lastOrNull { it.role == "user" }
            val journal = if (conv?.isPrivate == true || asked == null) null else app.pixie.agent.RunJournal.of(pixie.filesDir, conversationId, asked.id)
            if (journal != null) app.pixie.ai.ResumeRuns.arm(pixie, conversationId)
            try { runGeneration(streamId, runId, journal) } finally {
                // Nach einem Ausfall der KI bleibt das Protokoll liegen: "Nochmal" macht dann an der Stelle weiter.
                if (outcome != RunStatus.FAILED) journal?.clear()
                app.pixie.ai.ResumeRuns.disarm(pixie, conversationId)
                pixie.browser.idle(conversationId)
                withContext(NonCancellable) { pixie.tasks.finish(runId, outcome) }
                currentRun = null
            }
        }
    }

    private suspend fun runGeneration(streamId: String, runId: String, journal: app.pixie.agent.RunJournal?) {
        run {
            val prep = ChatPipeline.prepare(pixie, repo, prefs, engine, conversationId, pixie.actions, pixie.calendar)
            val system = prep.system
            val msgs = prep.msgs
            val thinking = prep.thinking
            val ctx = prep.ctx
            val buf = StringBuilder()
            val activity = ArrayList<String>()
            var firstProvider: String? = null
            try {
                val result = runner.run(
                    system = system, history = msgs, thinking = thinking, tools = Tools.forContext(ctx), ctx = ctx, control = control, recorder = pixie.tasks.recorder(runId), journal = journal,
                    onPlan = { p -> _stream.update { s -> s?.copy(plan = p) } },
                    onProvider = { pid ->
                        val label = ProviderIds.label(pid)
                        if (firstProvider == null) firstProvider = label
                        pixie.tasks.setProvider(runId, label)
                        _stream.update { s -> s?.copy(provider = label, switchedFrom = if (firstProvider != label) firstProvider else null) }
                    },
                    onDelta = { d ->
                        buf.append(d)
                        val t = buf.toString()
                        _stream.update { s -> s?.copy(text = t) }
                    },
                    onTool = { name -> _stream.update { s -> s?.copy(tool = name) } },
                    onActivity = { a ->
                        activity += a
                        val copy = activity.toList()
                        _stream.update { s -> s?.copy(activity = copy) }
                    },
                )
                val finalText = result.text.ifBlank { buf.toString().trim() }
                repo.addMessage(
                    MessageEntity(
                        id = streamId, conversationId = conversationId, role = "assistant", text = finalText,
                        provider = ProviderIds.label(result.provider),
                        sourcesJson = if (result.sources.isEmpty()) null else app.pixie.ai.AppJson.encodeToString(
                            kotlinx.serialization.builtins.ListSerializer(app.pixie.data.Source.serializer()), result.sources,
                        ),
                        attachmentsJson = if (result.files.isEmpty()) null else app.pixie.ai.AppJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), result.files),
                        activityJson = if (result.activity.isEmpty()) null else app.pixie.ai.AppJson.encodeToString(
                            kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), result.activity,
                        ),
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                _stream.update { s -> s?.copy(text = finalText, done = true) }
                // Während die App nicht sichtbar ist, meldet sich Pixie, wenn es fertig ist.
                if (!pixie.inForeground) {
                    val line = finalText.lineSequence().firstOrNull { it.isNotBlank() }?.replace("*", "")?.trim().orEmpty()
                    app.pixie.notify.Notifier.showDone(pixie, agentName.value, if (result.files.isNotEmpty()) (line.ifBlank { "Fertig" } + " (Datei angehängt)") else line.ifBlank { "Fertig." })
                }
                if (prefs.autoSpeak.value && finalText.isNotBlank()) pixie.speaker.speak(streamId, finalText)
                // Gedächtnis pflegt sich von selbst, im Hintergrund, ohne die Antwort aufzuhalten.
                pixie.appScope.launch {
                    val userText = repo.messages.getForConversation(conversationId).lastOrNull { it.role == "user" }?.text.orEmpty()
                    val learned = MemoryAutopilot.learn(pixie, conversationId, userText, finalText, alreadyRemembered = result.activity.any { it.startsWith("Gemerkt") || it.startsWith("Vergessen") })
                    runCatchingC { pixie.recall.catchUp() }.logged("Bedeutungssuche")
                    runCatchingC { app.pixie.autopilot.Patterns.maybeSuggest(pixie, conversationId, userText) }.logged("Muster erkennen")
                    if (learned.isNotEmpty()) repo.messages.getForConversation(conversationId).firstOrNull { it.id == streamId }?.let { m ->
                        val old = m.activityJson?.let { runCatchingC { app.pixie.ai.AppJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), it) }.getOrNull() }.orEmpty()
                        repo.messages.upsert(m.copy(activityJson = app.pixie.ai.AppJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), old + learned)))
                    }
                }
            } catch (e: CancellationException) {
                outcome = RunStatus.CANCELLED
                val partial = buf.toString().trim()
                withContext(NonCancellable) {
                    if (partial.isNotEmpty()) {
                        repo.addMessage(
                            MessageEntity(
                                id = streamId, conversationId = conversationId, role = "assistant", text = partial,
                                provider = firstProvider, createdAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                    _stream.value = null
                }
            } catch (e: PartialReplyException) {
                outcome = RunStatus.FAILED
                repo.addMessage(
                    MessageEntity(
                        id = streamId, conversationId = conversationId, role = "assistant",
                        text = e.partial.trim() + "\n\n*…die Verbindung ist mittendrin abgebrochen.*",
                        provider = ProviderIds.label(e.provider), createdAt = System.currentTimeMillis(),
                    ),
                )
                _stream.value = null
            } catch (e: Throwable) {
                outcome = RunStatus.FAILED
                val ai = when (e) {
                    is AiExceptionWithProvider -> e.error
                    is AiException -> e
                    else -> AiException(app.pixie.ai.ErrorKind.Other, e.message.orEmpty().take(120))
                }
                val who = (e as? AiExceptionWithProvider)?.provider?.let { ProviderIds.label(it) }
                repo.addMessage(
                    MessageEntity(
                        id = streamId, conversationId = conversationId, role = "assistant",
                        text = ai.friendly(who), provider = who, isError = true,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                _stream.value = null
                if (!pixie.inForeground) app.pixie.notify.Notifier.showDone(pixie, agentName.value, "Das hat nicht geklappt: " + ai.friendly(who).take(110))
            }
        }
    }

    fun setThinking(on: Boolean) = viewModelScope.launch {
        conversation.value?.let { repo.updateConversation(it.copy(thinking = on)) }
    }

    fun setPrivate(on: Boolean) = viewModelScope.launch {
        conversation.value?.let { repo.updateConversation(it.copy(isPrivate = on)) }
    }

    val projects: StateFlow<List<app.pixie.data.ProjectEntity>> = repo.projects.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setProject(id: String?) = viewModelScope.launch {
        conversation.value?.let { repo.updateConversation(it.copy(projectId = id)) }
    }

    fun setPersona(id: String) = viewModelScope.launch {
        conversation.value?.let { repo.updateConversation(it.copy(personaId = id)) }
    }

    fun clear() = pixie.appScope.launch { repo.clearConversation(conversationId) }

    class Factory(private val app: Application, private val id: String) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: kotlin.reflect.KClass<T>, extras: androidx.lifecycle.viewmodel.CreationExtras): T = ChatViewModel(app, id) as T
    }
}

