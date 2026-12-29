package app.pixie.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "personas")
data class PersonaEntity(
    @PrimaryKey val id: String,
    val name: String,
    val tagline: String,
    val prompt: String,
    val accent: Int,
    val builtIn: Boolean,
    val sortOrder: Int,
)

@Serializable
@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val personaId: String,
    val isMain: Boolean,
    val isPrivate: Boolean,
    val thinking: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val projectId: String? = null,
)

@Serializable
@Entity(
    tableName = "messages",
    indices = [Index("conversationId")],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    /** "user" oder "assistant" */
    val role: String,
    val text: String,
    /** Wer geantwortet hat, zum Beispiel "Gemini" oder "Groq". */
    val provider: String? = null,
    /** Quellen als JSON-Liste, leer wenn keine. */
    val sourcesJson: String? = null,
    val isError: Boolean = false,
    val createdAt: Long,
    /** Was Pixie unterwegs getan hat (Suche, Merken, ...), als JSON-Liste von Texten. */
    val activityJson: String? = null,
    /** Angehängte Bilder (Dateinamen im App-Ordner), als JSON-Liste. */
    val attachmentsJson: String? = null,
)

@Serializable
data class Source(val title: String, val url: String)

@Serializable
@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** Eigener Kontext, den Pixie in diesem Projekt immer kennt. */
    val context: String,
    val accent: Int,
    val createdAt: Long,
)

object MemoryKind {
    const val FACT = "fact"
    const val PREFERENCE = "preference"
    const val PROJECT = "project"
    val all = listOf(FACT, PREFERENCE, PROJECT)
    fun label(k: String) = when (k) { FACT -> "Fakten"; PREFERENCE -> "Vorlieben"; else -> "Projekte & Pläne" }
}

@Serializable
@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey val id: String,
    val text: String,
    val kind: String,
    val projectId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val body: String,
    val projectId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

object Repeat {
    const val NONE = "none"
    const val DAILY = "daily"
    const val WEEKLY = "weekly"
    const val MONTHLY = "monthly"
    const val WEEKDAYS = "weekdays"
    val all = listOf(NONE, DAILY, WEEKDAYS, WEEKLY, MONTHLY)
    fun label(r: String) = when (r) { DAILY -> "Täglich"; WEEKDAYS -> "Werktags"; WEEKLY -> "Wöchentlich"; MONTHLY -> "Monatlich"; else -> "Einmalig" }
}

@Serializable
@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey val id: String,
    val title: String,
    val notes: String = "",
    /** Fälligkeit in Millisekunden, null = ohne Datum. */
    val dueAt: Long? = null,
    /** Hat die Fälligkeit eine Uhrzeit oder nur einen Tag? */
    val hasTime: Boolean = false,
    val repeat: String = Repeat.NONE,
    val done: Boolean = false,
    val doneAt: Long? = null,
    val projectId: String? = null,
    val createdAt: Long,
    /** Soll zur Fälligkeit eine Benachrichtigung kommen? */
    @ColumnInfo(defaultValue = "1") val remind: Boolean = true,
    /** Gehört der Schritt zu einem Ziel? */
    val goalId: String? = null,
    /** Automatische Aufgabe: Pixie führt den Text in "notes" zur Fälligkeit selbst aus (im Hintergrund). */
    @ColumnInfo(defaultValue = "0") val job: Boolean = false,
)

object ActionType {
    const val CALENDAR_EVENT = "calendar_event"
    const val EMAIL_DRAFT = "email_draft"
    const val NOTION_PAGE = "notion_page"
    const val SLACK_MESSAGE = "slack_message"
    const val CALENDAR_UPDATE = "calendar_update"
    const val CALENDAR_DELETE = "calendar_delete"
    const val BROWSER_SUBMIT = "browser_submit"
    const val FOLDER_CHANGE = "folder_change"
    val all = listOf(CALENDAR_EVENT, EMAIL_DRAFT, NOTION_PAGE, SLACK_MESSAGE, CALENDAR_UPDATE, CALENDAR_DELETE, BROWSER_SUBMIT, FOLDER_CHANGE)
    /** Nur was am PC schon geht, bekommt einen Schalter. */
    val onPc = all.filter { (app.pixie.pc.PcFeatures.CALENDAR || !needsCalendar(it)) && (app.pixie.pc.PcFeatures.BROWSER || it != BROWSER_SUBMIT) && (app.pixie.pc.PcFeatures.FOLDER || it != FOLDER_CHANGE) }
    /** Diese Typen lassen sich nie dauerhaft erlauben: Jedes Mal fragt Pixie neu. */
    val neverAlways = setOf(CALENDAR_DELETE, BROWSER_SUBMIT, FOLDER_CHANGE)
    fun needsCalendar(t: String) = t == CALENDAR_EVENT || t == CALENDAR_UPDATE || t == CALENDAR_DELETE
    fun label(t: String) = when (t) { FOLDER_CHANGE -> "Dateien im Ordner ändern"; BROWSER_SUBMIT -> "Im Browser absenden, kaufen oder buchen"; CALENDAR_UPDATE -> "Kalendertermin ändern"; CALENDAR_DELETE -> "Kalendertermin löschen"; CALENDAR_EVENT -> "Kalendertermin eintragen"; EMAIL_DRAFT -> "E-Mail-Entwurf übergeben"; NOTION_PAGE -> "Notion-Seite anlegen"; SLACK_MESSAGE -> "Slack-Nachricht senden"; else -> t }
}

object ActionStatus {
    const val PENDING = "pending"
    const val DONE = "done"
    const val REJECTED = "rejected"
    const val FAILED = "failed"
}

/** Eine Aktion mit Wirkung nach außen. Sie wartet hier, bis die Person sie freigibt. */
@Serializable
@Entity(tableName = "actions")
data class ActionEntity(
    @PrimaryKey val id: String,
    val type: String,
    val title: String,
    /** Lesbare Vorschau, mehrere Zeilen. */
    val preview: String,
    /** Rohdaten zum Ausführen als JSON. */
    val paramsJson: String,
    val status: String,
    val conversationId: String? = null,
    val createdAt: Long,
    val decidedAt: Long? = null,
    val result: String? = null,
)

object LogKind {
    const val TOOL = "tool"
    const val ACTION = "action"
    const val REMINDER = "reminder"
    const val SHARE = "share"
    const val SYSTEM = "system"
}

/** Aktivitätsprotokoll: alles, was Pixie getan hat oder tun wollte. */
@Serializable
@Entity(tableName = "activity_log")
data class LogEntity(
    @PrimaryKey val id: String,
    val ts: Long,
    val kind: String,
    val text: String,
    /** ok, wartet, abgelehnt, fehler */
    val status: String = "ok",
)

object WatchKind {
    const val PRICE = "price"
    const val PAGE = "page"
}

/** Eine beobachtete Seite oder ein beobachteter Preis. */
@Serializable
@Entity(tableName = "watches")
data class WatchEntity(
    @PrimaryKey val id: String,
    val title: String,
    val url: String,
    val kind: String,
    /** Stichwort, auf das geachtet werden soll (zum Beispiel "Preis" oder "verfügbar"). */
    val hint: String = "",
    val targetPrice: Double? = null,
    val intervalMinutes: Int = 360,
    val enabled: Boolean = true,
    val lastCheckedAt: Long? = null,
    /** Aktueller Wert, für Preise zum Beispiel "199,90 €". */
    val lastValue: String? = null,
    val prevValue: String? = null,
    val lastChangedAt: Long? = null,
    val lastError: String? = null,
    val fingerprint: String? = null,
    val snapshot: String? = null,
    val createdAt: Long,
)

/** Ein großes Ziel. Die Schritte sind normale Aufgaben mit [TaskEntity.goalId]. */
@Serializable
@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey val id: String,
    val title: String,
    /** Warum das Ziel wichtig ist, in eigenen Worten. */
    val why: String = "",
    val targetDate: Long? = null,
    val done: Boolean = false,
    val doneAt: Long? = null,
    val accent: Int = 0,
    val projectId: String? = null,
    val createdAt: Long,
    /** Laufende Daueraufgabe, die Pixie selbst erkannt hat und begleitet (zum Beispiel der Stundenzettel). */
    @ColumnInfo(defaultValue = "0") val tracking: Boolean = false,
    /** Kurzer Stand in einem Satz, den Pixie aktuell hält. */
    @ColumnInfo(defaultValue = "") val status: String = "",
)

/** Ein Eintrag im Verlauf eines Ziels: was Pixie getan hat, optional mit Dateien. */
/** Status eines Agenten-Laufs. */
object RunStatus {
    const val RUNNING = "running"
    const val PAUSED = "paused"
    const val DONE = "done"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"
    const val INTERRUPTED = "interrupted"
}

/** Ein Agenten-Lauf (eine Antwort mit allen Schritten oder eine automatische Aufgabe), für Status, Verlauf und Wiederaufnahme. */
@Entity(tableName = "agent_runs")
data class AgentRunEntity(
    @PrimaryKey val id: String,
    val conversationId: String?,
    val title: String,
    val status: String,
    val provider: String?,
    val startedAt: Long,
    val endedAt: Long?,
    val steps: Int,
    val lastStep: String,
    val error: String?,
)

@Serializable
@Entity(tableName = "goal_events")
data class GoalEventEntity(
    @PrimaryKey val id: String,
    val goalId: String,
    val title: String,
    val text: String = "",
    val filesJson: String? = null,
    val at: Long,
)

/** Eine Besonderheit an einem Tag des Stundenzettels (Ausnahme, Urlaub, abwesend oder bewusst offen). */
@Serializable
@Entity(tableName = "ts_overrides")
data class TsOverrideEntity(
    @PrimaryKey val date: String,
    val kind: String,
    val start: String? = null,
    val pauseFrom: String? = null,
    val pauseTo: String? = null,
    val end: String? = null,
    val note: String = "",
)
