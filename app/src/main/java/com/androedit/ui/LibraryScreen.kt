package com.androedit.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.androedit.media.Gallery
import com.androedit.media.MediaVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.Switch

@Composable
fun LibraryScreen(app: AppModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<Gallery.Item>?>(null) }
    var version by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<Gallery.Item?>(null) }
    var renaming by remember { mutableStateOf<Gallery.Item?>(null) }
    var deleting by remember { mutableStateOf<Gallery.Item?>(null) }
    LaunchedEffect(version) { files = Gallery.list(context) }

    val shown = open
    if (shown != null) {
        BackHandler { open = null }
        Column(modifier.fillMaxSize()) {
            TopBar(shown.name, { open = null }) { TextButton({ share(context, shown.uri, shown.kind.mime) }) { Text("Share") } }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (shown.kind == Gallery.Kind.VIDEO || shown.kind == Gallery.Kind.AUDIO) VideoBox(shown.uri, Modifier.fillMaxSize()) else StillView(shown.uri)
            }
        }
        return
    }

    Column(modifier.fillMaxSize()) {
        Text("Saved files", Modifier.statusBarsPadding().padding(start = 20.dp, top = 14.dp, bottom = 6.dp), style = MaterialTheme.typography.headlineSmall)
        val list = files
        if (list != null && list.isEmpty()) Column(Modifier.fillMaxWidth().padding(40.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Nothing saved yet", style = MaterialTheme.typography.titleMedium)
            Text("Videos, photos and sounds you export appear here.", Modifier.padding(top = 6.dp), color = Tone.muted)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                var on by remember { mutableStateOf(MediaVault.enabled(context)) }
                var bytes by remember { mutableStateOf(0L) }
                LaunchedEffect(on) { bytes = withContext(Dispatchers.IO) { MediaVault.bytes(context) } }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Protect drafts", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (on) "Copies of your clips are kept for drafts, so you can delete the originals. " + (if (bytes > 0) "Using ${fileSize(bytes)}." else "") else "Drafts will break if you delete or move the originals.",
                            style = MaterialTheme.typography.bodyMedium, color = Tone.muted,
                        )
                    }
                    Switch(on, { v -> on = v; MediaVault.setEnabled(context, v); if (!v) scope.launch { withContext(Dispatchers.IO) { MediaVault.clear(context) }; bytes = 0 } })
                }
            }
            items(list.orEmpty(), key = { it.uri.toString() }) { f ->
                Row(Modifier.fillMaxWidth().clickable { open = f }.padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (f.kind == Gallery.Kind.AUDIO) Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.MusicNote, null, tint = Tone.sound) }
                    else Thumb(f.uri.toString(), 0, Modifier.size(60.dp).clip(MaterialTheme.shapes.small), f.kind != Gallery.Kind.VIDEO)
                    Column(Modifier.weight(1f)) {
                        Text(f.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(if (f.durationMs > 0) clock(f.durationMs) else null, fileSize(f.bytes)).joinToString(", "), style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted)
                    }
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Options for ${f.name}") }
                        DropdownMenu(menu, { menu = false }) {
                            if (f.kind == Gallery.Kind.VIDEO) DropdownMenuItem({ Text("Edit again") }, { menu = false; app.newProject(listOf(f.uri)) })
                            if (f.kind == Gallery.Kind.IMAGE && !f.name.endsWith(".gif", true)) DropdownMenuItem({ Text("Edit") }, { menu = false; app.open(Screen.Photo(f.uri)) })
                            DropdownMenuItem({ Text("Share") }, { menu = false; share(context, f.uri, f.kind.mime) })
                            DropdownMenuItem({ Text("Rename") }, { menu = false; renaming = f })
                            DropdownMenuItem({ Text("Delete", color = Tone.alert) }, { menu = false; deleting = f })
                        }
                    }
                }
            }
        }
    }

    renaming?.let { f ->
        var name by remember(f) { mutableStateOf(f.name.substringBeforeLast('.')) }
        AlertDialog(
            { renaming = null },
            { TextButton({ renaming = null; scope.launch { runCatching { Gallery.rename(context, f, name) }.onFailure { app.message = "Android wouldn't rename that file." }; version++ } }, enabled = name.isNotBlank()) { Text("Rename") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } },
            title = { Text("Rename") }, text = { OutlinedTextField(name, { name = it }, singleLine = true) }, containerColor = Tone.bench,
        )
    }
    deleting?.let { f ->
        ConfirmDialog("Delete ${f.name}?", "The file is removed from your phone and can't be restored from here.", "Delete file", { deleting = null }) {
            scope.launch { runCatching { Gallery.delete(context, f) }.onFailure { app.message = "Android wouldn't delete that file." }; version++ }
        }
    }
}
