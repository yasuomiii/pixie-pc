package app.pixie.notify

import android.content.Context
import app.pixie.data.TaskEntity
import app.pixie.util.runCatchingC
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Benachrichtigungen über den Infobereich von Windows (unten rechts). Ein Klick öffnet Pixie im passenden Bereich. */
@Suppress("UNUSED_PARAMETER")
object Notifier {
    class Note(val title: String, val text: String, val target: String)

    /** Wird vom Hauptfenster gesetzt, sobald das Symbol im Infobereich da ist. */
    @Volatile var sink: ((Note) -> Unit)? = null

    fun canNotify(@Suppress("UNUSED_PARAMETER") ctx: Context): Boolean = sink != null

    private fun post(title: String, text: String, target: String) { runCatchingC { sink?.invoke(Note(title.take(60), text.take(240), target)) } }

    /** Offene Erinnerungen, die als kleine Fenster unten rechts stehen. */
    val reminders = MutableStateFlow<List<TaskEntity>>(emptyList())
    fun showReminder(ctx: Context, t: TaskEntity) { reminders.update { l -> l.filter { it.id != t.id } + t }; runCatchingC { java.awt.Toolkit.getDefaultToolkit().beep() } }
    fun dismiss(id: String) = reminders.update { l -> l.filter { it.id != id } }
    fun showApprovalWaiting(ctx: Context, title: String) = post("Pixie wartet auf dich", title, "approvals")
    fun showDigest(ctx: Context, text: String) = post("Dein Tag mit Pixie", text, "tasks")
    fun showWatch(ctx: Context, id: String, title: String, text: String) = post(title, text, "watch")
    fun showSimple(ctx: Context, title: String, text: String, target: String = "chat") = post(title, text, target)
    /** Der freigegebene E-Mail-Entwurf, der sich beim Klick auf die Meldung öffnet. */
    @Volatile var pendingMail: android.content.Intent? = null
    fun showMailReady(ctx: Context, mail: android.content.Intent, title: String) { pendingMail = mail; post("E-Mail-Entwurf ist bereit", title, "mail") }
    /** Pixie ist mit einer Antwort oder Aufgabe fertig, während das Fenster zu war. */
    fun showDone(ctx: Context, title: String, text: String) = post(title, text, "chat")
    fun showTimesheet(ctx: Context, title: String, text: String, entry: String) = post(title, text, "timesheet")
    fun showReply(ctx: Context, taskId: String, title: String, text: String) = post(title, text, "chat")
}
