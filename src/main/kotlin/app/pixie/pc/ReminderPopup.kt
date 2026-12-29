package app.pixie.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import app.pixie.PixieApp
import app.pixie.notify.Notifier
import app.pixie.notify.Reminders
import app.pixie.ui.components.ButtonKind
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PText
import app.pixie.ui.components.PixieAvatar
import app.pixie.ui.components.PixieButton
import app.pixie.ui.components.PixieIconButton
import app.pixie.ui.components.hairBorder
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.PixieTheme
import kotlinx.coroutines.launch

/** Erinnerungen als kleine Fenster unten rechts, mit Knöpfen. Sie bleiben stehen, bis die Person reagiert, und nehmen ihr nicht die Tastatur weg. */
@Composable
fun ReminderPopups(app: PixieApp, onOpen: () -> Unit) {
    val list by Notifier.reminders.collectAsState()
    val theme by app.prefs.themeMode.collectAsState()
    val scope = rememberCoroutineScope()
    list.takeLast(4).asReversed().forEachIndexed { i, t ->
        key(t.id) {
            val free = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            val w = 380; val h = 168
            val at = WindowPosition((free.x + free.width - w - 16).dp, (free.y + free.height - (h + 12) * (i + 1)).dp)
            val state = rememberWindowState(size = DpSize(w.dp, h.dp), position = at)
            LaunchedEffect(at) { state.position = at }
            Window(onCloseRequest = { Notifier.dismiss(t.id) }, state = state, title = "Erinnerung", undecorated = true, transparent = true, resizable = false, alwaysOnTop = true, focusable = false) {
                CompositionLocalProvider(LocalContext provides app) {
                    PixieTheme(theme) {
                        val c = Pixie.colors; val shape = RoundedCornerShape(18.dp)
                        Column(Modifier.fillMaxSize().background(c.surface2, shape).hairBorder(c.lineStrong, shape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                PixieAvatar(34.dp, accent = Accents.all[0], glow = false)
                                Column(Modifier.weight(1f)) {
                                    PText("Erinnerung", Pixie.type.caption, color = c.textSecondary)
                                    PText(t.title, Pixie.type.headline, maxLines = 2)
                                }
                                PixieIconButton(PIcon.Close, { Notifier.dismiss(t.id) }, "Schließen", size = 32.dp, iconSize = 16.dp, tint = Color(0xFF8A8A92))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                fun act(a: String) { Notifier.dismiss(t.id); app.appScope.launch { Reminders.handle(app, a, t.id) } }
                                PixieButton("Erledigt", { act(Reminders.DONE) }, compact = true, icon = PIcon.Check)
                                PixieButton("In 15 Min.", { act(Reminders.SNOOZE) }, kind = ButtonKind.Secondary, compact = true)
                                PixieButton("Öffnen", { Notifier.dismiss(t.id); app.openRequest.value = "tasks"; scope.launch { onOpen() } }, kind = ButtonKind.Ghost, compact = true)
                            }
                        }
                    }
                }
            }
        }
    }
}
