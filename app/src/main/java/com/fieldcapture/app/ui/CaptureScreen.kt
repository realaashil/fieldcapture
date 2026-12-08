package com.fieldcapture.app.ui

import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.fieldcapture.app.capture.CaptureCardUi
import com.fieldcapture.app.capture.CaptureUiState
import com.fieldcapture.app.capture.CapturedObjectUi
import com.fieldcapture.app.capture.LineItemUi
import com.fieldcapture.app.capture.SessionPhase

/** Action callbacks the screen fires; MainActivity wires these to the ViewModel. */
data class CaptureActions(
    val onRunDemo: () -> Unit = {},
    val onPickVideo: () -> Unit = {},
    val onUseCamera: () -> Unit = {},
    val onEndSession: () -> Unit = {},
    val onSimulateDisconnect: () -> Unit = {},
    val onCapture: (String) -> Unit = {},
    val onSetSurface: (Surface?) -> Unit = {},
    val onClearError: () -> Unit = {},
    val onSetOnline: (Boolean) -> Unit = {},
    val onStartVoice: () -> Unit = {},
    val onStopVoice: () -> Unit = {},
    val onCaptureFromAudio: () -> Unit = {},
)

private val Ink = Color(0xFF14181F)
private val Muted = Color(0xFF6B7280)
private val Line = Color(0xFFE7E9EE)
private val Accent = Color(0xFF3B5BFE)
private val Canvas = Color(0xFFF6F7F9)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureScreen(state: CaptureUiState, actions: CaptureActions) {
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.error) {
        state.error?.let {
            snackbarHostState.showSnackbar(it)
            actions.onClearError()
        }
    }

    val working = state.preparingVideo || state.busy || state.transcribing || state.audioReplaying ||
        state.session == SessionPhase.STARTING || state.session == SessionPhase.STARTED

    Scaffold(
        containerColor = Canvas,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("FieldCapture", fontWeight = FontWeight.Bold, color = Ink)
                        Text(
                            "Hands-free walk-through → structured findings",
                            fontSize = 12.sp,
                            color = Muted,
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { StartPanel(state, actions, working) }

            if (state.captures.isNotEmpty()) {
                item { FindingsHeader(state.captures.size) }
                items(state.captures.asReversed()) { card -> FindingCard(card) }
            } else if (!working) {
                item { EmptyState() }
            }

            item { Box(Modifier.height(8.dp)) }
        }
    }
}

/* ---------------- Start / progress panel ---------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartPanel(state: CaptureUiState, actions: CaptureActions, working: Boolean) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(0.dp),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (working) {
                WorkingRow(progressMessage(state))
                if (state.preparingVideo) {
                    Text(
                        "Converting to the glasses camera format. On the emulator (no hardware encoder) a first clip can take ~30s; real devices are near-instant.",
                        fontSize = 12.sp,
                        color = Muted,
                    )
                } else {
                    CompactPreview(actions)
                }
            } else {
                Text(
                    "New walk-through",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = Ink,
                )
                Text(
                    "Pick a recorded walk-through, or try the bundled sample. FieldCapture streams it through the glasses, hears what matters, and turns it into findings with photos.",
                    fontSize = 13.sp,
                    color = Muted,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = actions.onPickVideo,
                        colors = ButtonDefaults.buttonColors(containerColor = Accent),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Filled.VideoLibrary, null, modifier = Modifier.size(18.dp))
                        Text("  Pick a video", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(onClick = actions.onUseCamera, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                        Text("  Try sample")
                    }
                }
            }
        }
    }
}

private fun progressMessage(state: CaptureUiState): String = when {
    state.preparingVideo -> "Preparing your video…"
    state.transcribing -> "Listening to the walk-through…"
    state.audioReplaying -> "Finding things worth capturing…"
    state.busy -> "Analyzing what the camera saw…"
    state.session == SessionPhase.STARTING -> "Starting the camera…"
    else -> "Streaming the walk-through…"
}

@Composable
private fun WorkingRow(message: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp), color = Accent)
        Text("   $message", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Ink)
    }
}

/** Small live preview, kept only while a walk-through is running — reassurance, not the product. */
@Composable
private fun CompactPreview(actions: CaptureActions) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .background(Color(0xFF0E1216), RoundedCornerShape(12.dp)),
    ) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) =
                            actions.onSetSurface(Surface(st))

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            actions.onSetSurface(null)
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/* ---------------- Findings ---------------- */

@Composable
private fun FindingsHeader(count: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        Text("Findings", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink)
        Text("   $count", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Muted)
    }
}

@Composable
private fun EmptyState() {
    Column(
        Modifier.fillMaxWidth().padding(top = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.VideoLibrary, null, tint = Line, modifier = Modifier.size(48.dp))
        Text("No findings yet", fontWeight = FontWeight.SemiBold, color = Ink)
        Text("Pick a walk-through to get started.", fontSize = 13.sp, color = Muted)
    }
}

@Composable
private fun FindingCard(card: CaptureCardUi) {
    val bitmap = remember(card.image) {
        card.image?.let { bytes -> runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull() }
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(0.dp),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column {
            // Photo hero
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .background(Color(0xFF0E1216)),
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = card.intent,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.PhotoCamera, null, tint = Color.White.copy(alpha = 0.3f), modifier = Modifier.size(36.dp))
                    }
                }
                if (card.belowQualityBar) {
                    QualityChip(
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(10.dp),
                    )
                }
            }

            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(spokenLine(card.intent), fontSize = 13.sp, color = Muted, fontWeight = FontWeight.Medium)

                if (card.objects.isEmpty()) {
                    Text("No object identified in this frame.", fontSize = 13.sp, color = Muted)
                } else {
                    card.objects.forEach { ObjectBlock(it) }
                }

                if (card.lineItems.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Recommended work", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Ink)
                        card.lineItems.forEach { LineItemRow(it) }
                    }
                }
            }
        }
    }
}

/** Turn the raw intent/transcript into a readable caption line. */
private fun spokenLine(intent: String): String {
    val t = intent.trim()
    return when {
        t.startsWith("note:", ignoreCase = true) -> "🗒  " + t.removePrefix("note:").removePrefix("NOTE:").trim()
        else -> "🎙  \"" + t.replaceFirstChar { it.uppercase() } + "\""
    }
}

@Composable
private fun ObjectBlock(obj: CapturedObjectUi) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                obj.name.replaceFirstChar { it.uppercase() },
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = Ink,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text("  ", fontSize = 12.sp)
            ConfidencePill(obj.confidence)
        }
        obj.category?.let { CategoryChip(it) }
        obj.fields.forEach { field ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${field.key}: ", fontSize = 13.sp, color = Muted)
                Text(field.value, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ink, modifier = Modifier.weight(1f, fill = false))
                Text("  ", fontSize = 12.sp)
                ConfidencePill(field.confidence, small = true)
            }
        }
    }
}

@Composable
private fun CategoryChip(category: String) {
    M3Surface(color = Accent.copy(alpha = 0.10f), shape = RoundedCornerShape(50)) {
        Text(
            category,
            color = Accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun QualityChip(modifier: Modifier = Modifier) {
    M3Surface(color = Color(0xFF1F2937).copy(alpha = 0.82f), shape = RoundedCornerShape(50), modifier = modifier) {
        Text(
            "⚠ best available — low quality frame",
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun ConfidencePill(confidence: Double, small: Boolean = false) {
    val pct = (confidence * 100).toInt()
    val color = when {
        confidence >= 0.85 -> Color(0xFF177245)
        confidence >= 0.60 -> Color(0xFFB7791F)
        else -> Color(0xFFB4232C)
    }
    M3Surface(color = color.copy(alpha = 0.12f), shape = RoundedCornerShape(50)) {
        Text(
            "$pct%",
            color = color,
            fontSize = if (small) 11.sp else 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun LineItemRow(item: LineItemUi) {
    val qty = if (item.quantity % 1.0 == 0.0) item.quantity.toInt().toString() else item.quantity.toString()
    Row(
        Modifier
            .fillMaxWidth()
            .background(Canvas, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.description, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(item.code, fontSize = 11.sp, color = Muted)
        }
        Text("$qty ${item.unit}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ink)
    }
}
