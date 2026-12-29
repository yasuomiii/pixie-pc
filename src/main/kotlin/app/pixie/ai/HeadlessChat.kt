package app.pixie.ai

import app.pixie.PixieApp
import app.pixie.agent.RunJournal
import app.pixie.data.Defaults
import app.pixie.data.MessageEntity
import app.pixie.data.ProviderIds
import app.pixie.notify.Notifier

/** Lässt Pixie ohne geöffnete Oberfläche antworten, zum Beispiel bei einer Antwort auf eine Benachrichtigung. */
class HeadlessChat(private val app: PixieApp) {
    fun mainId() = Defaults.MAIN_ID

    suspend fun reply(convId: String, userText: String, spoken: Boolean = false): String? {
        val repo = app.repo
        app.tasks.claim(convId)
        try {
            repo.addMessage(MessageEntity(repo.newId(), convId, "user", userText, createdAt = System.currentTimeMillis()))
            return answer(convId, spoken, null)
        } finally { app.tasks.unclaim(convId) }
    }

    /** Macht einen unterbrochenen Auftrag im Hintergrund fertig. False, wenn gerade ein anderer Lauf in dem Gespräch arbeitet. */
    suspend fun resume(convId: String): Boolean {
        if (!app.tasks.tryClaim(convId)) return false
        try {
            val last = app.repo.messages.getForConversation(convId).lastOrNull() ?: return true
            if (last.role != "user" || last.text.startsWith("⏰") || app.repo.conversations.get(convId)?.isPrivate == true) return true
            if (System.currentTimeMillis() - last.createdAt > 12 * 3_600_000L) return true
            val journal = RunJournal.of(app.filesDir, convId, last.id)
            if (journal.load().starts >= RunJournal.MAX_STARTS) {
                app.repo.addMessage(MessageEntity(app.repo.newId(), convId, "assistant", "Dieser Auftrag wurde mehrmals unterbrochen, deshalb habe ich aufgehört. Schreib mir, wenn ich es noch einmal versuchen soll.", isError = true, createdAt = System.currentTimeMillis()))
                journal.clear()
                return true
            }
            val text = answer(convId, false, journal)
            if (text != null) journal.clear()
            if (!app.inForeground) Notifier.showDone(app, app.prefs.agentName.value, text?.lineSequence()?.firstOrNull { it.isNotBlank() }?.replace("*", "")?.trim() ?: "Der unterbrochene Auftrag hat nicht geklappt.")
            return true
        } finally { app.tasks.unclaim(convId) }
    }

    private suspend fun answer(convId: String, spoken: Boolean, journal: RunJournal?): String? {
        val repo = app.repo
        return try {
            val p = ChatPipeline.prepare(app, repo, app.prefs, app.engine, convId, app.actions, app.calendar, spoken)
            val r = AgentRunner(app.engine).run(p.system, p.msgs, p.thinking, Tools.forContext(p.ctx), p.ctx, journal = journal)
            app.browser.idle(convId)
            repo.addMessage(
                MessageEntity(
                    repo.newId(), convId, "assistant", r.text, provider = ProviderIds.label(r.provider),
                    attachmentsJson = if (r.files.isEmpty()) null else AppJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), r.files),
                    activityJson = if (r.activity.isEmpty()) null else AppJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), r.activity),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            r.text
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Throwable) {
            val ai = when (e) {
                is AiExceptionWithProvider -> e.error
                is AiException -> e
                else -> AiException(ErrorKind.Other, e.message.orEmpty().take(100))
            }
            val text = ai.friendly((e as? AiExceptionWithProvider)?.provider?.let { ProviderIds.label(it) })
            repo.addMessage(MessageEntity(repo.newId(), convId, "assistant", text, isError = true, createdAt = System.currentTimeMillis()))
            null
        }
    }
}
