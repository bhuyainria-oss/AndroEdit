package com.androedit.ui

import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.androedit.model.Template
import com.androedit.model.Transition

/** The template's cuts, drawn to scale: the rhythm is what tells one template from another. */
@Composable
private fun Rhythm(t: Template, height: Dp) {
    Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        t.project.clips.forEach { c ->
            Box(Modifier.weight(c.durationMs.toFloat()).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(if (c.transition == Transition.NONE) Tone.film else Tone.pencil))
        }
    }
}

private fun facts(t: Template) = listOf(if (t.slots == 1) "1 clip" else "${t.slots} clips", clock(t.project.durationMs), t.project.ratio.label).joinToString(", ")

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TemplateCard(t: Template, onOpen: () -> Unit, onHold: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(Tone.bench).combinedClickable(onClick = onOpen, onLongClick = onHold).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Rhythm(t, 34.dp)
        Text(t.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(t.about, style = MaterialTheme.typography.labelMedium, color = Tone.muted, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(facts(t), style = MaterialTheme.typography.labelSmall.tabular, color = Tone.muted, maxLines = 1)
    }
}

@Composable
fun TemplateScreen(app: AppModel, t: Template) {
    // Fewer clips are fine: they are used again at different moments.
    val pick = rememberPicker(maxOf(2, t.slots), PickVisualMedia.ImageAndVideo) { app.fillTemplate(t, it) }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopBar(t.name, { app.back() })
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Rhythm(t, 72.dp)
            Text(t.about, style = MaterialTheme.typography.headlineSmall)
            Text(facts(t), style = MaterialTheme.typography.bodyLarge.tabular, color = Tone.muted)
            Text("Pick up to ${maxOf(2, t.slots)} videos or photos, in the order you want them. You can change everything afterwards.", style = MaterialTheme.typography.bodyMedium, color = Tone.muted)
        }
        Spacer(Modifier.weight(1f))
        Button(pick, Modifier.fillMaxWidth().padding(20.dp).height(52.dp)) { Text("Choose clips") }
    }
}
