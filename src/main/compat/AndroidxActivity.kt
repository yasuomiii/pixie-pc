@file:Suppress("PackageDirectoryMismatch")

package androidx.activity.compose

import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import app.pixie.pc.BackStack

class Launcher<I>(private val run: (I) -> Unit) { fun launch(input: I) = run(input) }

@Composable
fun <I, O> rememberLauncherForActivityResult(contract: ActivityResultContract<I, O>, onResult: (O) -> Unit): Launcher<I> {
    val cb by rememberUpdatedState(onResult)
    val c by rememberUpdatedState(contract)
    return remember { Launcher { input -> java.awt.EventQueue.invokeLater { cb(c.run(input)) } } }
}

/** Zurück mit der Esc-Taste. Der zuletzt angemeldete Bereich kommt zuerst dran. */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val cb by rememberUpdatedState(onBack)
    DisposableEffect(enabled) {
        val entry: () -> Unit = { cb() }
        if (enabled) BackStack.push(entry)
        onDispose { BackStack.remove(entry) }
    }
}
