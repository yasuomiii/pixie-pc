package app.pixie.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.pixie.PixieApp
import app.pixie.notify.Notifier

/** Zählt hoch, sobald das Fenster wieder nach vorn kommt. */
@Composable
fun rememberResumeTick(): Int {
    val owner = LocalLifecycleOwner.current
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return tick
}

class PermStatus(val notifications: Boolean, val exactAlarms: Boolean, val calendar: Boolean)

/** Am PC braucht Pixie keine einzelnen Freigaben wie auf dem Handy. */
@Composable
fun rememberPermStatus(): PermStatus {
    val app = LocalContext.current.applicationContext as PixieApp
    val tick = rememberResumeTick()
    return remember(tick) { PermStatus(Notifier.canNotify(app), true, app.calendar.canRead() && app.calendar.canWrite()) }
}

@Composable
fun rememberCalendarRequest(onResult: () -> Unit = {}): () -> Unit = onResult
