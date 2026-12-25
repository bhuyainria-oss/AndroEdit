package com.androedit.ui

import androidx.compose.foundation.layout.size
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.androedit.media.Gallery
import com.androedit.media.MediaProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.Bitmap

@Composable
fun AndroEditApp(app: AppModel) = AndroEditTheme {
    Surface(Modifier.fillMaxSize(), color = Tone.ink, contentColor = Tone.paper) {
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(app.message) { app.message?.let { snackbar.showSnackbar(it); app.message = null } }
        BackHandler(app.stack.size > 1) { app.back() }
        Box(Modifier.fillMaxSize()) {
            // The editor stays alive underneath a clean-up started from it, so nothing is lost.
            val top = app.stack.last()
            val editor = app.stack.lastOrNull { it is Screen.Editor } as Screen.Editor?
            if (editor != null) EditorScreen(app, editor)
            if (top !is Screen.Editor) Surface(Modifier.fillMaxSize(), color = Tone.ink, contentColor = Tone.paper) {
                when (top) {
                    is Screen.Home -> HomeScreen(app)
                    is Screen.Clean -> CleanScreen(app, top)
                    is Screen.Convert -> ConvertScreen(app, top)
                    is Screen.Collage -> CollageScreen(app, top)
                    is Screen.Photo -> PhotoScreen(app, top)
                    is Screen.UseTemplate -> TemplateScreen(app, top.template)
                    is Screen.Editor -> Unit
                }
            }
            app.render?.let { RenderOverlay(app, it) }
            if (app.opening) Box(Modifier.fillMaxSize().background(Tone.ink.copy(alpha = 0.8f)).block(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
}

/** Stops touches from reaching the screen below. */
private fun Modifier.block() = this.clickable(MutableInteractionSource(), null) {}

fun share(context: Context, uri: Uri, mime: String) {
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun KeepScreenOn() {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}

@Composable
private fun RenderOverlay(app: AppModel, state: RenderState) {
    val context = LocalContext.current
    BackHandler { if (state.finished != null || state.error != null) app.dismissRender() }
    Surface(Modifier.fillMaxSize().block(), color = Tone.ink, contentColor = Tone.paper) {
        val done = state.finished
        when {
            state.error != null -> Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Text("That didn't work", style = MaterialTheme.typography.headlineSmall)
                Text(state.error, Modifier.padding(vertical = 12.dp), color = Tone.muted, textAlign = TextAlign.Center)
                BigButton(app::dismissRender) { Text("Go back") }
            }
            done == null -> {
                KeepScreenOn()
                Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator({ state.progress }, Modifier.size(190.dp), strokeWidth = 10.dp, trackColor = Tone.raised)
                        Text("${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.headlineLarge.tabular)
                    }
                    Text(state.title, Modifier.padding(top = 26.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    val spent = System.currentTimeMillis() - state.startedAt
                    val left = if (state.progress > 0.04f && spent > 3000) (spent / state.progress * (1 - state.progress)).toLong() else null
                    Text(
                        if (left == null) "Working out how long this will take" else "About ${clock(left + 1000)} left",
                        Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium.tabular, color = Tone.muted,
                    )
                    QuietButton(app::cancelRender, Modifier.padding(top = 28.dp)) { Text("Cancel", Modifier.padding(horizontal = 16.dp)) }
                }
            }
            else -> Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                TopBar(if (done.kind == Gallery.Kind.AUDIO) "Saved to Music/AndroEdit" else if (done.kind == Gallery.Kind.VIDEO) "Saved to Movies/AndroEdit" else "Saved to Pictures/AndroEdit", app::dismissRender)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (done.kind == Gallery.Kind.VIDEO || done.kind == Gallery.Kind.AUDIO) VideoBox(done.uri, Modifier.fillMaxSize()) else StillView(done.uri)
                }
                done.note?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Tone.muted) }
                Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuietButton(app::dismissRender, Modifier.weight(1f).height(50.dp)) { Text("Done") }
                    BigButton({ share(context, done.uri, done.kind.mime) }, Modifier.weight(1f).height(50.dp)) { Text("Share") }
                }
            }
        }
    }
}

@Composable
fun StillView(uri: Uri, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val picture by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { MediaProbe.loadBitmap(context, uri, 1600) }.getOrNull() }
    }
    picture?.let { Image(it.asImageBitmap(), "Saved picture", modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
}
