package app.pixie.memory

import app.pixie.PixieApp
import app.pixie.data.PixieRepository
import app.pixie.local.LocalCatalog
import java.io.File

/** Durchsucht Gedächtnis, Notizen und Gespräche gemeinsam: immer nach Wörtern, mit geladenem Zusatzmodell auch nach Bedeutung. */
class Recall(private val app: PixieApp) {
    val index = SemanticIndex(File(app.filesDir, "semantic.bin"), app.appScope) {
        LocalCatalog.meaning.takeIf { app.localModels.isReady(it) }?.let { LlamaEmbedder(app.localModels.file(it).absolutePath) }
    }

    /** Nach einem Gespräch im Hintergrund: ein paar Sekunden fehlende Texte übersetzen. */
    suspend fun catchUp(budgetMs: Long = 6000): Int? = if (app.localModels.isReady(LocalCatalog.meaning)) index.refresh(docs(app.repo, null), budgetMs) else null

    companion object {
        const val MEMORY = "Gedächtnis"; const val NOTE = "Notiz"; const val CHAT = "Gespräch"

        /** Private Gespräche und die gerade gestellte Frage bleiben draußen. */
        suspend fun docs(repo: PixieRepository, currentConversation: String?): List<Doc> {
            val open = repo.conversations.getAll().filter { !it.isPrivate }.map { it.id }.toSet()
            val msgs = repo.messages.getAll().filter { it.conversationId in open && !it.isError && it.text.length >= 3 }
            val asking = msgs.lastOrNull { it.conversationId == currentConversation && it.role == "user" }?.id
            return repo.memories.getAll().map { Doc(it.id, MEMORY, it.text, it.updatedAt) } +
                repo.notes.getAll().map { Doc(it.id, NOTE, "${it.title}\n${it.body}", it.updatedAt) } +
                msgs.filter { it.id != asking }.takeLast(4000).map { Doc(it.id, if (it.role == "user") "$CHAT, Person" else "$CHAT, Pixie", it.text, it.createdAt) }
        }

        suspend fun search(repo: PixieRepository, index: SemanticIndex?, query: String, conversation: String?, limit: Int = 8, only: String? = null): List<Hit> {
            val d = docs(repo, conversation).filter { only == null || it.source == only }
            return TextSearch.search(query, d, limit, index?.match(query, d).orEmpty())
        }
    }
}
