package app.pixie.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.SheetShape
import kotlinx.coroutines.launch

/**
 * Bottom Sheet mit Ziehgriff, Gummiband-Gefühl und Geschwindigkeits-Abschluss
 * (kommt vom Material-Sheet, hier komplett im Pixie-Look gestaltet).
 * Der Inhalt bekommt eine Funktion, mit der das Sheet animiert geschlossen wird.
 */
@Composable
fun PixieSheet(onDismiss: () -> Unit, content: @Composable (dismiss: () -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val c = Pixie.colors
    val dismiss: () -> Unit = { scope.launch { state.hide() }.invokeOnCompletion { onDismiss() } }
    androidx.activity.compose.BackHandler { dismiss() }
    androidx.compose.runtime.DisposableEffect(Unit) { app.pixie.pc.Covers.count++; onDispose { app.pixie.pc.Covers.count-- } }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = SheetShape,
        containerColor = c.surface1,
        contentColor = c.text,
        scrimColor = c.scrim,
        tonalElevation = 0.dp,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).width(38.dp).height(5.dp).background(c.lineStrong, RoundedCornerShape(3.dp)))
        },
    ) {
        Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 12.dp)) { content(dismiss) }
    }
}
