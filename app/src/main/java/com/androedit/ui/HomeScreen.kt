package com.androedit.ui

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MergeType
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Filter
import androidx.compose.material.icons.rounded.Gif
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Portrait
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.androedit.media.CollageLayouts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.androedit.media.MediaProbe
import com.androedit.model.Project
import com.androedit.model.Template
import androidx.compose.ui.platform.LocalContext

/** Three places: start or continue an edit, choose a template, or look at finished files. */
@Composable
fun HomeScreen(app: AppModel) {
    BackHandler(app.homeTab != HomeTab.EDIT) { app.homeTab = HomeTab.EDIT }
    Column(Modifier.fillMaxSize()) {
        when (app.homeTab) {
            HomeTab.EDIT -> EditTab(app, Modifier.weight(1f))
            HomeTab.TEMPLATES -> TemplatesTab(app, Modifier.weight(1f))
            HomeTab.FILES -> LibraryScreen(app, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().background(Tone.bench).navigationBarsPadding().height(60.dp)) {
            HomeTab.entries.forEach { t ->
                val on = app.homeTab == t
                Column(
                    Modifier.weight(1f).fillMaxHeight().clickable(MutableInteractionSource(), null) { app.homeTab = t }.semantics { selected = on },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    val c = if (on) Tone.pencil else Tone.muted
                    Icon(when (t) { HomeTab.EDIT -> Icons.Rounded.ContentCut; HomeTab.TEMPLATES -> Icons.Rounded.DashboardCustomize; HomeTab.FILES -> Icons.Rounded.VideoLibrary }, null, Modifier.size(24.dp), tint = c)
                    Text(t.label, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.labelSmall, color = c)
                }
            }
        }
    }
}

@Composable
private fun EditTab(app: AppModel, modifier: Modifier) {
    val context = LocalContext.current
    var panel by remember { mutableStateOf<Panel?>(null) }
    var task by remember { mutableStateOf(Task.TRIM) }
    var deleting by remember { mutableStateOf<Project?>(null) }
    var naming by remember { mutableStateOf<Project?>(null) }
    var saving by remember { mutableStateOf<Project?>(null) }
    var all by rememberSaveable { mutableStateOf(false) }

    val pickMany = rememberPicker(50, PickVisualMedia.ImageAndVideo) { app.newProject(it) }
    val pickPhotos = rememberPicker(50, PickVisualMedia.ImageOnly) { app.newProject(it) }
    val pickForPanel = rememberPicker(1, PickVisualMedia.VideoOnly) { app.newProject(it, panel) }
    val pickForTask = rememberPicker(1, PickVisualMedia.VideoOnly) { app.open(Screen.Convert(it[0], task)) }
    val pickForClean = rememberPicker(1, PickVisualMedia.ImageAndVideo) { u ->
        if (MediaProbe.isImage(context, u[0])) app.open(Screen.Photo(u[0])) else app.open(Screen.Clean(u[0]))
    }
    val pickForCollage = rememberPicker(CollageLayouts.MOST, PickVisualMedia.ImageOnly) { app.open(Screen.Collage(it)) }
    val pickPhoto = rememberPicker(1, PickVisualMedia.ImageOnly) { app.open(Screen.Photo(it[0])) }
    val backUp = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u -> saving?.let { if (u != null) app.backUp(it, u) }; saving = null }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) app.openBackup(u) }

    fun edit(p: Panel) { panel = p; pickForPanel() }
    fun convert(t: Task) { task = t; pickForTask() }

    LazyColumn(modifier.fillMaxWidth().statusBarsPadding(), contentPadding = PaddingValues(bottom = 20.dp)) {
        item("tools") { Column(Modifier.fillMaxWidth()) {
        Text("AndroEdit", Modifier.padding(start = 20.dp, top = 12.dp), style = MaterialTheme.typography.headlineLarge)

        // Two clips and the cut between them: start an edit, or clean one up.
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp).height(132.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Hero(Icons.Rounded.Add, "New project", "Videos and photos", Tone.pencil, Tone.onPencil, RoundedCornerShape(16.dp, 4.dp, 4.dp, 16.dp), Modifier.weight(1.45f), pickMany)
            Hero(Icons.Rounded.CleaningServices, "Clean up", "Remove a logo or object", Tone.paper, Tone.ink, RoundedCornerShape(4.dp, 16.dp, 16.dp, 4.dp), Modifier.weight(1f), pickForClean)
        }

        val tools = GridScope().apply {
            tool(Icons.Rounded.PhotoCamera, "Edit photo", pickPhoto)
            tool(Icons.Rounded.GridView, "Collage", pickForCollage)
            tool(Icons.Rounded.Slideshow, "Slideshow", pickPhotos)
            tool(Icons.Rounded.Vibration, "Steady") { edit(Panel.STEADY) }
            tool(Icons.Rounded.ContentCut, "Trim") { convert(Task.TRIM) }
            tool(Icons.Rounded.Compress, "Compress") { convert(Task.COMPRESS) }
            tool(Icons.Rounded.Crop, "Crop") { edit(Panel.CROP) }
            tool(Icons.Rounded.ClosedCaption, "Captions") { edit(Panel.CAPTIONS) }
            tool(Icons.Rounded.Speed, "Speed") { edit(Panel.SPEED) }
            tool(Icons.Rounded.FastRewind, "Reverse") { convert(Task.REVERSE) }
            tool(Icons.Rounded.Palette, "Filters") { edit(Panel.LOOKS) }
            tool(Icons.Rounded.Portrait, "Cut out") { edit(Panel.CUTOUT) }
            tool(Icons.Rounded.AudioFile, "Save sound") { convert(Task.SOUND) }
            tool(Icons.Rounded.Gif, "Make GIF") { convert(Task.GIF) }
            tool(Icons.Rounded.Filter, "Grab frame") { convert(Task.FRAMES) }
            tool(Icons.AutoMirrored.Rounded.MergeType, "Join clips", pickMany)
        }.tools
        Grid(if (all) tools else tools.take(4))
        Row(Modifier.align(Alignment.CenterHorizontally).clip(MaterialTheme.shapes.small).clickable { all = !all }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (all) "Fewer tools" else "All tools", style = MaterialTheme.typography.labelMedium, color = Tone.muted)
            Icon(if (all) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, Modifier.size(20.dp), tint = Tone.muted)
        }

        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Projects", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton({ openBackup.launch(arrayOf("*/*")) }) { Text("Open a backup") }
        }
        if (app.drafts.isEmpty()) Text("Your projects will appear here, saved as you work.", Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
        } }
        items(app.drafts, key = { it.id }) { p ->
            Draft(p, { app.open(Screen.Editor(p)) }, { naming = p }, { app.duplicateDraft(p) }, { saving = p; backUp.launch("${p.name}.androedit.zip") }) { deleting = p }
        }
    }

    deleting?.let { p ->
        ConfirmDialog("Delete ${p.name}?", "This removes the project. Your original files and exported videos stay where they are.", "Delete project", { deleting = null }) { app.deleteDraft(p) }
    }
    naming?.let { p -> NameDialog("Rename project", p.name, { naming = null }) { app.renameDraft(p, it) } }
}

private class Shelf(val title: String, val about: String, val list: List<Template>)

@Composable
private fun TemplatesTab(app: AppModel, modifier: Modifier) {
    var dropping by remember { mutableStateOf<Template?>(null) }
    val all = app.templates.toList()
    val shelves = remember(all) {
        val named = all.filter { !it.mine }.associateBy { it.id }
        (listOf(Shelf("Your templates", "Hold one to delete it", all.filter { it.mine })) +
            Template.shelves.map { (title, ids) -> ids.mapNotNull { named[it] }.let { Shelf(title, "${it.size}", it) } }).filter { it.list.isNotEmpty() }
    }
    val scroll = rememberLazyListState()
    Column(modifier.fillMaxWidth()) {
        Text("Templates", Modifier.statusBarsPadding().padding(start = 20.dp, top = 14.dp, bottom = 4.dp), style = MaterialTheme.typography.headlineSmall)
        LazyColumn(Modifier.fillMaxSize(), scroll, contentPadding = PaddingValues(bottom = 20.dp)) {
            items(shelves, key = { it.title }) { shelf ->
                val row = rememberLazyListState()
                Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(shelf.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text(shelf.about, style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted)
                }
                LazyRow(state = row, contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // One height for a shelf, whatever the shapes on it.
                    items(shelf.list, key = { it.id }) { t ->
                        TemplateCard(t, 214.dp, { scroll.isScrollInProgress || row.isScrollInProgress }, { app.open(Screen.UseTemplate(t)) }) { if (t.mine) dropping = t }
                    }
                }
            }
        }
    }
    dropping?.let { t ->
        ConfirmDialog("Delete ${t.name}?", "Videos you already made with this template stay as they are.", "Delete template", { dropping = null }) { app.deleteTemplate(t) }
    }
}

@Composable
private fun Hero(icon: ImageVector, title: String, line: String, back: Color, front: Color, shape: RoundedCornerShape, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.fillMaxSize().clip(shape).background(back).clickable(onClick = onClick).padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
        Icon(icon, null, Modifier.size(30.dp), tint = front)
        Column {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = front)
            Text(line, style = MaterialTheme.typography.labelMedium, color = front)
        }
    }
}

private class GridScope { val tools = mutableListOf<Triple<ImageVector, String, () -> Unit>>(); fun tool(i: ImageVector, l: String, go: () -> Unit) { tools += Triple(i, l, go) } }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Grid(tools: List<Triple<ImageVector, String, () -> Unit>>) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), maxItemsInEachRow = 4) {
        tools.forEach { (i, l, go) -> ToolButton(i, l, Modifier.weight(1f).padding(vertical = 2.dp), onClick = go) }
        // Empty cells keep the last row aligned with the others.
        repeat((4 - tools.size % 4) % 4) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun Draft(p: Project, onOpen: () -> Unit, onRename: () -> Unit, onCopy: () -> Unit, onBackUp: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 20.dp, end = 8.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        val c = p.clips.first()
        Thumb(c.uri, if (c.isImage) 0 else c.startMs, Modifier.size(68.dp).clip(MaterialTheme.shapes.medium), c.isImage)
        Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(p.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(clock(p.durationMs), if (p.clips.size == 1) "1 clip" else "${p.clips.size} clips", DateUtils.getRelativeTimeSpanString(p.updatedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)).joinToString(", "),
                style = MaterialTheme.typography.labelMedium.tabular, color = Tone.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Options for ${p.name}") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Rename") }, { menu = false; onRename() })
                DropdownMenuItem({ Text("Duplicate") }, { menu = false; onCopy() })
                DropdownMenuItem({ Text("Back up to a file") }, { menu = false; onBackUp() })
                DropdownMenuItem({ Text("Delete", color = Tone.alert) }, { menu = false; onDelete() })
            }
        }
    }
}
