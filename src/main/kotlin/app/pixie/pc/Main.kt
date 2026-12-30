package app.pixie.pc

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import app.pixie.CrashReporter
import app.pixie.PixieApp
import app.pixie.notify.Notifier
import app.pixie.ui.PixieRoot
import app.pixie.ui.components.PText
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.PixieTheme
import app.pixie.ui.theme.ThemeMode
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.Image
import java.awt.Dimension
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock

/** Pixie läuft nur einmal. Ein zweiter Start holt das vorhandene Fenster nach vorn, statt eine zweite Datenbank-Verbindung zu öffnen. */
private object SingleInstance {
    private val show = File(PcPaths.cache, "zeigen")
    private var lock: FileLock? = null
    fun acquire(): Boolean {
        lock = try { RandomAccessFile(File(PcPaths.cache, "pixie.lock"), "rw").channel.tryLock() } catch (_: Exception) { null }
        if (lock == null) show.writeText("1") else show.delete()
        return lock != null
    }
    fun wantsShow(): Boolean = show.exists() && show.delete()
}

fun main(args: Array<String>) {
    val selfTest = args.firstOrNull { it.startsWith("--selbsttest=") }?.substringAfter('=')?.let(::File)
    if (!SingleInstance.acquire()) return
    val pixie = PixieApp()
    try { pixie.onCreate() } catch (e: Throwable) {
        CrashReporter.write(pixie, "Start", e)
        selfTest?.let { File(it, "fehler.txt").writeText(e.stackTraceToString()) }
        javax.swing.JOptionPane.showMessageDialog(null, "Pixie konnte nicht starten:\n${e.message}\n\nDer Bericht liegt in:\n${File(pixie.filesDir, "last_crash.txt")}", "Pixie", javax.swing.JOptionPane.ERROR_MESSAGE)
        return
    }
    selfTest?.let { SelfTest.start(pixie, it) }
    runApp(pixie, hidden = Autostart.FLAG in args)
}

/** Zählt hoch, wenn das Fenster nach vorn kommen soll. */
private val showRequests = MutableStateFlow(0)

private fun runApp(pixie: PixieApp, hidden: Boolean) = application {
    val icon = remember { BitmapPainter(Image.makeFromEncoded(PcPaths::class.java.getResourceAsStream("/icon.png")!!.readBytes()).toComposeImageBitmap()) }
    // Beim Start mit Windows bleibt das Fenster zu, bis jemand das Symbol anklickt.
    var visible by remember { mutableStateOf(!hidden || !isTraySupported) }
    val shows by showRequests.collectAsState()
    val name by pixie.prefs.agentName.collectAsState()
    val theme by pixie.prefs.themeMode.collectAsState()
    val quit: () -> Unit = { pixie.speaker.stop(); pixie.browser.quit(); exitApplication() }

    LaunchedEffect(Unit) { while (true) { if (SingleInstance.wantsShow()) showRequests.value++; delay(700) } }

    ReminderPopups(pixie, onOpen = { showRequests.value++ })

    if (isTraySupported) {
        val tray = rememberTrayState()
        var target by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(tray) {
            Notifier.sink = { n -> java.awt.EventQueue.invokeLater { target = n.target; tray.sendNotification(Notification(n.title, n.text)) } }
        }
        Tray(
            icon = icon, state = tray, tooltip = name,
            // Doppelklick auf das Symbol oder Klick auf eine Meldung
            onAction = {
                val t = target; target = null
                if (t == "mail") { Notifier.pendingMail?.let { m -> Notifier.pendingMail = null; runCatching { PcActions.launch(m) } } }
                else { if (t != null) pixie.openRequest.value = t; showRequests.value++ }
            },
        ) {
            Item("Pixie öffnen", onClick = { showRequests.value++ })
            Item("Beenden", onClick = quit)
        }
    }

    // Nie größer als der Platz über der Taskleiste, sonst verschwindet das Eingabefeld dahinter.
    val free = remember { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
    val w = minOf(1180, free.width - 24); val h = minOf(800, free.height - 24)
    val state = rememberWindowState(
        size = DpSize(w.dp, h.dp),
        position = WindowPosition((free.x + (free.width - w) / 2).dp, (free.y + (free.height - h) / 2).dp),
    )
    // Beides steht bewusst außerhalb des Fensters: Solange es zu ist, läuft darin nichts.
    var frame by remember { mutableStateOf<java.awt.Window?>(null) }
    LaunchedEffect(visible) { pixie.windowOpen.value = visible }
    LaunchedEffect(shows) { if (shows == 0) return@LaunchedEffect; visible = true; state.isMinimized = false; delay(80); frame?.toFront(); frame?.requestFocus() }
    Window(
        onCloseRequest = {
            if (!isTraySupported) quit()
            else {
                visible = false
                if (!pixie.prefs.notifAsked) {
                    pixie.prefs.setNotifAsked()
                    Notifier.showSimple(pixie, "Pixie läuft weiter", "So kommen Erinnerungen pünktlich. Ganz beenden: Rechtsklick auf das Pixie-Symbol unten rechts, dann „Beenden“.")
                }
            }
        },
        visible = visible, state = state, title = name, icon = icon,
        onPreviewKeyEvent = { e -> e.key == Key.Escape && e.type == KeyEventType.KeyDown && BackStack.back() },
    ) {
        LaunchedEffect(Unit) { window.minimumSize = Dimension(420, 560) }
        LaunchedEffect(Unit) { frame = window }
        val dark = when (theme) { ThemeMode.Dark -> true; ThemeMode.Light -> false; else -> androidx.compose.foundation.isSystemInDarkTheme() }
        LaunchedEffect(dark, visible) { TitleBar.dark(window, dark) }

        CompositionLocalProvider(LocalContext provides pixie, LocalWindowPointer provides (if (PcPaths.isWindows) Native.getWindowPointer(window) else null)) {
            PixieTheme(theme) {
                val ready by produceState(false) { pixie.ready.await(); value = true }
                Box(Modifier.fillMaxSize().background(Pixie.colors.bg)) {
                    if (ready) PixieRoot(pixie)
                    ToastHost(Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
}

@Composable
private fun ToastHost(modifier: Modifier) {
    val now by Toast.current.collectAsState()
    var text by remember { mutableStateOf("") }
    LaunchedEffect(now) { now?.let { text = it.text; delay(2800); Toast.current.value = null } }
    AnimatedVisibility(now != null, modifier.padding(bottom = 96.dp), enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.background(Pixie.colors.surface3, RoundedCornerShape(14.dp)).padding(horizontal = 18.dp, vertical = 11.dp)) { PText(text, Pixie.type.callout) }
    }
}

/** Dunkle Titelleiste passend zu Pixie. Ältere Windows-Versionen kennen das nicht, dann bleibt sie hell. */
private object TitleBar {
    fun dark(window: java.awt.Window, on: Boolean) {
        if (!PcPaths.isWindows) return
        try {
            val f = NativeLibrary.getInstance("dwmapi").getFunction("DwmSetWindowAttribute")
            f.invokeInt(arrayOf<Any>(Native.getWindowPointer(window) as Pointer, 20, IntByReference(if (on) 1 else 0), 4))
        } catch (_: Throwable) {}
    }
}
