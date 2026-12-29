package app.pixie

import android.content.Context
import app.pixie.pc.PcPaths
import app.pixie.util.runCatchingC
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Schreibt bei einem Absturz einen kurzen Bericht in eine Datei. Beim nächsten Start zeigt Pixie ihn an,
 * damit er kopiert und weitergegeben werden kann. Es wird nichts automatisch gesendet.
 */
object CrashReporter {
    private fun file(ctx: Context) = File(ctx.filesDir, "last_crash.txt")

    fun install(app: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            write(app, thread.name, error)
            previous?.uncaughtException(thread, error)
        }
    }

    fun write(ctx: Context, threadName: String, error: Throwable) { runCatchingC { file(ctx).writeText(report(ctx, threadName, error)) } }

    fun report(@Suppress("UNUSED_PARAMETER") ctx: Context, threadName: String, error: Throwable): String {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        return "Pixie PC ${PcPaths.version} · ${System.getProperty("os.name")} ${System.getProperty("os.version")}\n" +
            "Thread: $threadName\n\n" + sw.toString().take(6000)
    }

    fun pending(ctx: Context): String? = runCatchingC { file(ctx).takeIf { it.exists() }?.readText() }.getOrNull()

    fun clear(ctx: Context) { runCatchingC { file(ctx).delete() } }
}
