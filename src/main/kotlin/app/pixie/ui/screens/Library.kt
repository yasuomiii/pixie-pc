package app.pixie.ui.screens

import app.pixie.util.runCatchingC

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pixie.PixieApp
import app.pixie.ai.Attachments
import app.pixie.ai.ChatPipeline
import app.pixie.ui.components.OutputFileCard
import app.pixie.ui.components.PText
import app.pixie.ui.components.SubHeader
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Space
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Alle Dateien aus den Gesprächen (von dir geschickt oder von Pixie erstellt), neueste zuerst. Nur zum Ansehen, Öffnen und Teilen. */
class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val pixie = app as PixieApp
    private val _files = MutableStateFlow<List<String>?>(null)
    val files: StateFlow<List<String>?> = _files
    private val _media = MutableStateFlow<List<String>>(emptyList())
    val media: StateFlow<List<String>> = _media

    init {
        viewModelScope.launch {
            val seen = LinkedHashMap<String, String>()
            pixie.repo.messages.getAll().sortedByDescending { it.createdAt }.forEach { m ->
                ChatPipeline.attachmentsOf(m).filter { !Attachments.isImage(it) && Attachments.file(pixie, it).exists() }.forEach { e ->
                    val id = e.substringBefore('|')
                    if (id !in seen) seen[id] = "$id|" + Attachments.attachmentLabel(pixie, id)
                }
            }
            _files.value = seen.values.toList()
            _media.value = pixie.repo.messages.getAll().sortedByDescending { it.createdAt }.flatMap { m -> ChatPipeline.attachmentsOf(m).filter { Attachments.isImage(it) } }.distinct().filter { Attachments.file(pixie, it).exists() }
        }
    }
}

@Composable
fun LibraryScreen(vm: LibraryViewModel, onBack: (() -> Unit)?, bottomPad: androidx.compose.ui.unit.Dp = 40.dp) {
    val c = Pixie.colors
    val files by vm.files.collectAsState()
    val media by vm.media.collectAsState()
    var seg by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(0) }
    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubHeader("Bibliothek", onBack)
        androidx.compose.foundation.layout.Row(Modifier.padding(horizontal = Space.screen, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            app.pixie.ui.components.PixieChip("Dateien", seg == 0, { seg = 0 })
            app.pixie.ui.components.PixieChip("Medien", seg == 1, { seg = 1 })
        }
        if (seg == 0) {
            val list = files
            when {
                list == null -> {}
                list.isEmpty() -> PText("Noch keine Dateien. Bitte Pixie im Chat zum Beispiel um eine PDF, Word- oder Excel-Datei.", Pixie.type.callout, Modifier.padding(Space.screen), color = c.textSecondary)
                else -> LazyColumn(contentPadding = PaddingValues(start = Space.screen, end = Space.screen, bottom = bottomPad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(list, key = { it }) { OutputFileCard(it, Accents.all[2]) }
                }
            }
        } else {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            if (media.isEmpty()) PText("Noch keine Fotos. Fotos, die du im Chat schickst, erscheinen hier.", Pixie.type.callout, Modifier.padding(Space.screen), color = c.textSecondary)
            else androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Fixed(3), contentPadding = PaddingValues(start = Space.screen, end = Space.screen, bottom = bottomPad), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                gridItems(media, key = { it }) { id ->
                    val bmp = androidx.compose.runtime.remember(id) { runCatchingC { app.pixie.pc.Images.thumb(Attachments.file(ctx, id).absolutePath, 360) }.getOrNull() }
                    androidx.compose.foundation.layout.Box(Modifier.aspectRatio(1f).background(c.surface1, androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))) {
                        bmp?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
                    }
                }
            }
        }
    }
}
