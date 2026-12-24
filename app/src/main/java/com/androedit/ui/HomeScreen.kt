package com.androedit.ui

import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(app: AppModel) {
    val context = LocalContext.current
    var panel by remember { mutableStateOf<Panel?>(null) }
    var task by remember { mutableStateOf(Task.TRIM) }
    var deleting by remember { mutableStateOf<Project?>(null) }
    var dropping by remember { mutableStateOf<Template?>(null) }

    val pickMany = rememberPicker(30, PickVisualMedia.ImageAndVideo) { app.newProject(it) }
    val pickPhotos = rememberPicker(30, PickVisualMedia.ImageOnly) { app.newProject(it) }
    val pickForPanel = rememberPicker(1, PickVisualMedia.VideoOnly) { app.newProject(it, panel) }
    val pickForTask = rememberPicker(1, PickVisualMedia.VideoOnly) { app.open(Screen.Convert(it[0], task)) }
    val pickForClean = rememberPicker(1, PickVisualMedia.ImageAndVideo) { u ->
        if (MediaProbe.isImage(context, u[0])) app.open(Screen.Photo(u[0])) else app.open(Screen.Clean(u[0]))
    }
    val pickForCollage = rememberPicker(9, PickVisualMedia.ImageOnly) { app.open(Screen.Collage(it)) }
    val pickPhoto = rememberPicker(1, PickVisualMedia.ImageOnly) { app.open(Screen.Photo(it[0])) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("AndroEdit", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
            IconButton({ app.open(Screen.Library) }) { Icon(Icons.Rounded.VideoLibrary, "Saved files") }
        }

        // Two clips and the cut between them: start an edit, or clean one up.
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp).height(148.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Hero(Icons.Rounded.Add, "New edit", "Videos and photos", Tone.pencil, Tone.onPencil, RoundedCornerShape(16.dp, 4.dp, 4.dp, 16.dp), Modifier.weight(1.45f), pickMany)
            Hero(Icons.Rounded.CleaningServices, "Clean up", "Remove a logo or object", Tone.paper, Tone.ink, RoundedCornerShape(4.dp, 16.dp, 16.dp, 4.dp), Modifier.weight(1f), pickForClean)
        }

        if (app.drafts.isNotEmpty()) {
            Heading("Keep editing")
            LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(app.drafts, key = { it.id }) { p -> Draft(p, { app.open(Screen.Editor(p)) }) { deleting = p } }
            }
            Spacer(Modifier.height(18.dp))
        }

        Heading("Templates")
        LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(app.templates, key = { it.id }) { t -> TemplateCard(t, { app.open(Screen.UseTemplate(t)) }) { if (t.mine) dropping = t } }
        }
        Spacer(Modifier.height(18.dp))

        fun edit(p: Panel) { panel = p; pickForPanel() }
        fun convert(t: Task) { task = t; pickForTask() }

        Heading("One quick job")
        Grid {
            tool(Icons.Rounded.ContentCut, "Trim") { convert(Task.TRIM) }
            tool(Icons.AutoMirrored.Rounded.MergeType, "Join clips", pickMany)
            tool(Icons.Rounded.Compress, "Compress") { convert(Task.COMPRESS) }
            tool(Icons.Rounded.Crop, "Crop") { edit(Panel.CROP) }
            tool(Icons.Rounded.Speed, "Speed") { edit(Panel.SPEED) }
            tool(Icons.Rounded.FastRewind, "Reverse") { convert(Task.REVERSE) }
            tool(Icons.Rounded.Palette, "Looks") { edit(Panel.LOOKS) }
            tool(Icons.Rounded.AudioFile, "Save sound") { convert(Task.SOUND) }
            tool(Icons.Rounded.Gif, "Make GIF") { convert(Task.GIF) }
            tool(Icons.Rounded.Filter, "Grab frame") { convert(Task.FRAMES) }
        }
        Spacer(Modifier.height(14.dp))
        Heading("Photos")
        Grid {
            tool(Icons.Rounded.GridView, "Collage", pickForCollage)
            tool(Icons.Rounded.Slideshow, "Slideshow", pickPhotos)
            tool(Icons.Rounded.PhotoCamera, "Edit photo", pickPhoto)
        }
    }

    deleting?.let { p ->
        ConfirmDialog("Delete ${p.name}?", "This removes the draft. Your original files and exported videos stay where they are.", "Delete draft", { deleting = null }) { app.deleteDraft(p) }
    }
    dropping?.let { t ->
        ConfirmDialog("Delete ${t.name}?", "Videos you already made with this template stay as they are.", "Delete template", { dropping = null }) { app.deleteTemplate(t) }
    }
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(start = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium)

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
private fun Grid(fill: GridScope.() -> Unit) {
    val tools = GridScope().apply(fill).tools
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), maxItemsInEachRow = 4) {
        tools.forEach { (i, l, go) -> ToolButton(i, l, Modifier.weight(1f).padding(vertical = 4.dp), onClick = go) }
        // Empty cells keep the last row aligned with the others.
        repeat((4 - tools.size % 4) % 4) { Spacer(Modifier.weight(1f)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Draft(p: Project, onOpen: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.width(132.dp).clip(MaterialTheme.shapes.medium).combinedClickable(onClick = onOpen, onLongClick = onDelete, onLongClickLabel = "Delete draft")) {
        Box {
            val c = p.clips.first()
            Thumb(c.uri, if (c.isImage) 0 else c.startMs, Modifier.fillMaxWidth().height(84.dp).clip(MaterialTheme.shapes.medium), c.isImage)
            Text(
                clock(p.durationMs), Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0xB3000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                style = MaterialTheme.typography.labelSmall.tabular,
            )
        }
        Text(p.name, Modifier.padding(vertical = 6.dp, horizontal = 2.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
