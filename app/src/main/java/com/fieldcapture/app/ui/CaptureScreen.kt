package com.fieldcapture.app.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    val onPauseSession: () -> Unit = {},
    val onResumeSession: () -> Unit = {},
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

private val Ink = Color(0xFF111827)
private val Muted = Color(0xFF6B7280)
private val Line = Color(0xFFE5E7EB)
private val Accent = Color(0xFF2F54EB)
private val Canvas = Color(0xFFF5F6FA)
private val Amber = Color(0xFFB45309)
private val AmberBg = Color(0xFFFEF3C7)
private val Red = Color(0xFFB91C1C)
private val Green = Color(0xFF15803D)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureScreen(state: CaptureUiState, actions: CaptureActions) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showJsonDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbarHostState.showSnackbar(it)
            actions.onClearError()
        }
    }

    val streamOpen = state.session == SessionPhase.STARTING ||
        state.session == SessionPhase.STARTED ||
        state.session == SessionPhase.STREAMING ||
        state.session == SessionPhase.PAUSED ||
        state.session == SessionPhase.DISCONNECTED
    val active = state.preparingVideo || state.busy || state.transcribing || state.audioReplaying || streamOpen

    Scaffold(
        containerColor = Canvas,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Canvas),
                title = {
                    Column {
                        Text("FieldCapture", fontWeight = FontWeight.Bold, fontSize = 19.sp, color = Ink)
                        Text("Hands-free glasses inspection", fontSize = 12.sp, color = Muted)
                    }
                },
                actions = {
                    if (!state.online || state.queuedCount > 0) {
                        val label = when {
                            !state.online && state.queuedCount > 0 -> "Offline · ${state.queuedCount}"
                            !state.online -> "Offline"
                            else -> "${state.queuedCount} queued"
                        }
                        M3Surface(
                            onClick = { actions.onSetOnline(!state.online) },
                            color = AmberBg,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.padding(end = 6.dp),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.WifiOff, null, tint = Amber, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(label, color = Amber, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    if (state.jobJson.isNotBlank()) {
                        FilledTonalButton(
                            onClick = { showJsonDialog = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.padding(end = 10.dp),
                        ) {
                            Icon(Icons.Filled.Code, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Job JSON", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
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
            item(key = "panel") { WalkthroughPanel(state, actions, active, streamOpen) }

            state.retakeHint?.let { hint ->
                item(key = "retake") { RetakeBanner(hint) }
            }

            if (state.captures.isNotEmpty()) {
                val totalItems = state.captures.sumOf { it.lineItems.size }
                item(key = "findings-header") { FindingsHeader(state.captures.size, totalItems) }
                items(
                    items = state.captures.asReversed(),
                    key = { card -> "${card.intent}-${card.hashCode()}" },
                ) { card -> FindingCard(card) }
            } else if (!active) {
                item(key = "empty") { EmptyState() }
            }

            item(key = "spacer") { Spacer(Modifier.height(12.dp)) }
        }
    }

    if (showJsonDialog && state.jobJson.isNotBlank()) {
        JobJsonDialog(
            json = state.jobJson,
            onDismiss = { showJsonDialog = false },
        )
    }
}

/* ---------------- Walk-through panel ---------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WalkthroughPanel(
    state: CaptureUiState,
    actions: CaptureActions,
    active: Boolean,
    streamOpen: Boolean,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(0.dp),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (active) {
                ActiveStatusRow(state)

                when {
                    state.preparingVideo -> Text(
                        "Converting video to H.265 for the glasses stream…",
                        fontSize = 12.sp,
                        color = Muted,
                    )
                    streamOpen -> {
                        StreamPreview(state, actions)
                        SessionControlsRow(state, actions)
                    }
                    else -> Text(
                        "Extracting objects, confidence scores, and draft line items…",
                        fontSize = 12.sp,
                        color = Muted,
                    )
                }
            } else {
                Text("New walk-through", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
                Text(
                    "Stream a walk-through through the mock glasses to extract equipment, damage, and draft estimate items.",
                    fontSize = 13.sp,
                    color = Muted,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = actions.onPickVideo,
                        colors = ButtonDefaults.buttonColors(containerColor = Accent),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Filled.VideoLibrary, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("Pick a video", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(onClick = actions.onUseCamera, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Filled.PhotoCamera, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Live camera")
                    }
                    OutlinedButton(onClick = actions.onRunDemo, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Try sample")
                    }
                }
                if (state.queuedCount > 0 && !state.online) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(AmberBg, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${state.queuedCount} capture(s) queued offline",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Amber,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.manualOffline) {
                            TextButton(
                                onClick = { actions.onSetOnline(true) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text("Upload now", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveStatusRow(state: CaptureUiState) {
    val isPaused = state.session == SessionPhase.PAUSED
    val isReconnecting = state.session == SessionPhase.DISCONNECTED
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (isPaused) {
            Icon(Icons.Filled.Pause, null, tint = Amber, modifier = Modifier.size(20.dp))
        } else {
            CircularProgressIndicator(
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(18.dp),
                color = if (isReconnecting) Amber else Accent,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            progressMessage(state),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = Ink,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun progressMessage(state: CaptureUiState): String = when {
    state.preparingVideo -> "Preparing video…"
    state.session == SessionPhase.DISCONNECTED -> "Glasses disconnected — reconnecting…"
    state.session == SessionPhase.PAUSED -> "Session paused"
    state.listening -> state.partialTranscript?.takeIf { it.isNotBlank() } ?: "Listening…"
    state.transcribing -> "Transcribing walk-through…"
    state.busy && (state.session == SessionPhase.STOPPED || state.session == SessionPhase.IDLE) -> "Processing findings…"
    state.busy -> state.statusLine
    state.audioReplaying -> "Watching & listening for findings…"
    state.session == SessionPhase.STARTING -> "Connecting to glasses…"
    else -> "Streaming live…"
}

@Composable
private fun StreamPreview(state: CaptureUiState, actions: CaptureActions) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF0E1216)),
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

        val badge = when (state.session) {
            SessionPhase.PAUSED -> "PAUSED" to Amber
            SessionPhase.DISCONNECTED -> "RECONNECTING" to Amber
            SessionPhase.STREAMING -> "LIVE" to Green
            else -> null
        }
        badge?.let { (text, dotColor) ->
            M3Surface(
                color = Color.Black.copy(alpha = 0.65f),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .background(dotColor, RoundedCornerShape(50)),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(text, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SessionControlsRow(state: CaptureUiState, actions: CaptureActions) {
    val isPaused = state.session == SessionPhase.PAUSED
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ControlChip(
                icon = if (isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                label = if (isPaused) "Resume" else "Pause",
                modifier = Modifier.weight(1f),
                onClick = if (isPaused) actions.onResumeSession else actions.onPauseSession,
            )
            ControlChip(
                icon = Icons.Filled.Stop,
                label = "Stop",
                modifier = Modifier.weight(1f),
                onClick = actions.onEndSession,
            )
            ControlChip(
                icon = Icons.Filled.LinkOff,
                label = "Drop",
                modifier = Modifier.weight(1f),
                onClick = actions.onSimulateDisconnect,
            )
            ControlChip(
                icon = if (state.online) Icons.Filled.Wifi else Icons.Filled.WifiOff,
                label = if (state.online) "Online" else "Offline",
                tint = if (state.online) Ink else Amber,
                bg = if (state.online) Canvas else AmberBg,
                modifier = Modifier.weight(1f),
                onClick = { actions.onSetOnline(!state.online) },
            )
        }
        if (state.liveCamera || state.voiceAvailable) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.liveCamera) {
                    ControlChip(
                        icon = Icons.Filled.PhotoCamera,
                        label = "Capture frame",
                        tint = Color.White,
                        bg = Accent,
                        modifier = Modifier.weight(1f),
                        onClick = { actions.onCapture("capture damage") },
                    )
                }
                if (state.voiceAvailable) {
                    ControlChip(
                        icon = if (state.listening) Icons.Filled.MicOff else Icons.Filled.Mic,
                        label = if (state.listening) "Listening…" else "Speak command",
                        tint = if (state.listening) Color.White else Accent,
                        bg = if (state.listening) Accent else Accent.copy(alpha = 0.10f),
                        modifier = Modifier.weight(1f),
                        onClick = if (state.listening) actions.onStopVoice else actions.onStartVoice,
                    )
                }
            }
        }
    }
}

@Composable
private fun ControlChip(
    icon: ImageVector,
    label: String,
    tint: Color = Ink,
    bg: Color = Canvas,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    M3Surface(
        onClick = onClick,
        color = bg,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun RetakeBanner(hint: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(AmberBg, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Warning, null, tint = Amber, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            "Retake suggested: $hint",
            color = Amber,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/* ---------------- Findings ---------------- */

@Composable
private fun FindingsHeader(captureCount: Int, lineItemCount: Int) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Findings", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink)
        Spacer(Modifier.width(8.dp))
        Text("$captureCount", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Muted)
        Spacer(Modifier.weight(1f))
        if (lineItemCount > 0) {
            Text("$lineItemCount line items", fontSize = 12.sp, color = Muted, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun EmptyState() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.VideoLibrary, null, tint = Line, modifier = Modifier.size(48.dp))
        Text("No findings yet", fontWeight = FontWeight.SemiBold, color = Ink)
        Text("Pick a walk-through or try the sample.", fontSize = 13.sp, color = Muted)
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
                        note = card.qualityNote,
                        modifier = Modifier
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
                        Text("Draft line items", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Ink)
                        card.lineItems.forEach { LineItemRow(it) }
                    }
                }
            }
        }
    }
}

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
            Spacer(Modifier.width(8.dp))
            ConfidencePill(obj.confidence)
        }
        obj.category?.let { CategoryChip(it) }
        obj.fields.forEach { field ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${field.key}: ", fontSize = 13.sp, color = Muted)
                Text(
                    field.value,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Ink,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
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
private fun QualityChip(note: String?, modifier: Modifier = Modifier) {
    val text = if (note.isNullOrBlank()) {
        "⚠ Low quality — retake recommended"
    } else {
        "⚠ $note — best available"
    }
    M3Surface(color = Color(0xFF1F2937).copy(alpha = 0.85f), shape = RoundedCornerShape(50), modifier = modifier) {
        Text(
            text,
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
        confidence >= 0.85 -> Green
        confidence >= 0.60 -> Amber
        else -> Red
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

/* ---------------- Job Record JSON modal ---------------- */

@Composable
private fun JobJsonDialog(json: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        M3Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(18.dp),
            color = Color.White,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Job Record JSON", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Ink, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", tint = Muted)
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0E1216))
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = json,
                        color = Color(0xFFE5E7EB),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(json))
                            copied = true
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (copied) "Copied" else "Copy")
                    }
                    Button(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(Intent.EXTRA_SUBJECT, "FieldCapture Job Record")
                                putExtra(Intent.EXTRA_TEXT, json)
                            }
                            context.startActivity(Intent.createChooser(send, "Share Job Record JSON"))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Accent),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Share, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share")
                    }
                }
            }
        }
    }
}
