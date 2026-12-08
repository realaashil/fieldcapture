package com.fieldcapture.app.ui

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.fieldcapture.app.capture.CaptureCardUi
import com.fieldcapture.app.capture.CaptureUiState
import com.fieldcapture.app.capture.CapturedObjectUi
import com.fieldcapture.app.capture.DeviceUiState
import com.fieldcapture.app.capture.LineItemUi
import com.fieldcapture.app.capture.SessionPhase

/** Action callbacks the screen fires; MainActivity wires these to the ViewModel. */
data class CaptureActions(
    val onRunDemo: () -> Unit = {},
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

private val QUICK_COMMANDS = listOf(
    "capture nameplate",
    "capture damage kitchen north wall",
    "note: subfloor soft by the cabinet",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureScreen(state: CaptureUiState, actions: CaptureActions) {
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.error) {
        val message = state.error
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            actions.onClearError()
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("FieldCapture") },
                actions = {
                    ExtractorBadge(state.extractorLabel)
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            StatusSection(state)
            PreviewSection(state, actions)
            ControlsSection(state, actions)
            ConnectivityRow(state, actions)
            CaptureInputSection(state, actions)
            SectionLabel("Captures")
            if (state.captures.isEmpty()) {
                EmptyResults()
            } else {
                // newest first
                state.captures.asReversed().forEach { card -> ResultCard(card) }
            }
            if (state.jobJson.isNotBlank()) {
                JsonSection(state.jobJson)
            }
        }
    }
}

/* ---------------- Status ---------------- */

@Composable
private fun StatusSection(state: CaptureUiState) {
    Card {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SessionChip(state.session)
                if (state.session == SessionPhase.STREAMING) {
                    Text(
                        "  ● streaming",
                        color = Color(0xFF2E7D32),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            DeviceChips(state.device)
            Text(
                state.statusLine,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SessionChip(phase: SessionPhase) {
    val (bg, fg) = when (phase) {
        SessionPhase.STREAMING, SessionPhase.STARTED -> Color(0xFFD7F3DC) to Color(0xFF1B5E20)
        SessionPhase.STARTING -> Color(0xFFFFF2CC) to Color(0xFF7A5900)
        SessionPhase.DISCONNECTED -> Color(0xFFFAD9D6) to Color(0xFF8B1A10)
        SessionPhase.STOPPED, SessionPhase.IDLE -> Color(0xFFE3E5EA) to Color(0xFF3A3D43)
    }
    M3Surface(color = bg, shape = RoundedCornerShape(50)) {
        Text(
            phase.name,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceChips(device: DeviceUiState) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StateDot("Mock", device.mockEnabled)
        StateDot("Paired", device.paired)
        StateDot("Power", device.poweredOn)
        StateDot("Donned", device.donned)
        StateDot("Unfolded", device.unfolded)
    }
}

@Composable
private fun StateDot(label: String, on: Boolean) {
    val color = if (on) Color(0xFF2E7D32) else Color(0xFFB0B4BB)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(9.dp)
                .background(color, RoundedCornerShape(50)),
        )
        Text(
            "  $label",
            fontSize = 12.sp,
            color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ExtractorBadge(label: String) {
    M3Surface(
        color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f),
        shape = RoundedCornerShape(50),
        modifier = Modifier.padding(end = 8.dp),
    ) {
        Text(
            "extractor: $label",
            color = MaterialTheme.colorScheme.tertiary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/* ---------------- Live preview ---------------- */

@Composable
private fun PreviewSection(state: CaptureUiState, actions: CaptureActions) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
            .background(Color(0xFF0E1216), RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                            actions.onSetSurface(Surface(st))
                        }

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
        val live = state.session == SessionPhase.STREAMING
        if (!live) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Filled.PhotoCamera,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.5f),
                    modifier = Modifier.size(40.dp),
                )
                Text(
                    when (state.session) {
                        SessionPhase.STARTING -> "Starting feed…"
                        SessionPhase.DISCONNECTED -> "Reconnecting…"
                        else -> "No feed — tap Run demo"
                    },
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 14.sp,
                )
            }
        }
        state.retakeHint?.let { hint ->
            M3Surface(
                color = Color(0xFFFFC107),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            ) {
                Text(
                    "⚠  Retake: $hint",
                    color = Color(0xFF3E2C00),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }
    }
}

/* ---------------- Controls ---------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlsSection(state: CaptureUiState, actions: CaptureActions) {
    val sessionLive = state.session == SessionPhase.STREAMING ||
        state.session == SessionPhase.STARTED ||
        state.session == SessionPhase.STARTING
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = actions.onRunDemo, enabled = !state.busy) {
            Text("Run demo")
        }
        OutlinedButton(onClick = actions.onEndSession, enabled = sessionLive) {
            Text("End session")
        }
        OutlinedButton(onClick = actions.onSimulateDisconnect, enabled = sessionLive) {
            Text("Simulate disconnect")
        }
        if (state.deepgramAvailable) {
            Button(
                onClick = actions.onCaptureFromAudio,
                enabled = state.session == SessionPhase.STREAMING && !state.busy && !state.transcribing,
            ) {
                Text(if (state.transcribing) "Transcribing…" else "Walk-through audio → commands")
            }
        }
    }
}

/* ---------------- Connectivity (offline queue) ---------------- */

@Composable
private fun ConnectivityRow(state: CaptureUiState, actions: CaptureActions) {
    Card {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (state.online) "Online" else "Offline — captures are queued",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = if (state.online) MaterialTheme.colorScheme.onSurface else Color(0xFF8B1A10),
                )
                Text(
                    if (state.online) "Captures extract immediately" else "They'll upload when you go back online",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.queuedCount > 0) {
                M3Surface(color = Color(0xFFFFE0B2), shape = RoundedCornerShape(50)) {
                    Text(
                        "${state.queuedCount} queued",
                        color = Color(0xFF8A4B00),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                Text("  ", fontSize = 12.sp)
            }
            Switch(
                checked = state.online,
                onCheckedChange = { actions.onSetOnline(it) },
                enabled = !state.busy,
            )
        }
    }
}

/* ---------------- Capture input ---------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaptureInputSection(state: CaptureUiState, actions: CaptureActions) {
    var text by remember { mutableStateOf("capture nameplate") }
    val canCapture = state.session == SessionPhase.STREAMING && !state.busy
    // Reflect the live transcript into the field while listening, so the tech sees what was heard.
    LaunchedEffect(state.partialTranscript) {
        state.partialTranscript?.takeIf { it.isNotBlank() }?.let { text = it }
    }
    Card {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Spoken command") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.weight(1f),
                )
                FilledTonalIconButton(
                    onClick = { if (state.listening) actions.onStopVoice() else actions.onStartVoice() },
                    enabled = canCapture || state.listening,
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Icon(
                        if (state.listening) Icons.Filled.Stop else Icons.Filled.Mic,
                        contentDescription = if (state.listening) "Stop listening" else "Speak a command",
                        tint = if (state.listening) Color(0xFFC62828) else MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (state.listening) {
                Text(
                    "● Listening — say \"capture nameplate\", \"capture damage…\", or \"note: …\"",
                    fontSize = 12.sp,
                    color = Color(0xFFC62828),
                    fontWeight = FontWeight.Medium,
                )
            } else if (!state.voiceAvailable) {
                Text(
                    "Voice input isn't available on this device (bare emulator) — type or tap a command below.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(
                    onClick = { actions.onCapture(text) },
                    enabled = canCapture,
                ) {
                    Text("Capture")
                }
                if (state.busy) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(start = 12.dp)
                            .size(20.dp),
                        strokeWidth = 2.dp,
                    )
                    Text("  extracting…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!canCapture && !state.busy) {
                Text(
                    "Start the stream (Run demo) to capture.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QUICK_COMMANDS.forEach { cmd ->
                    AssistChip(
                        onClick = { if (canCapture) actions.onCapture(cmd) },
                        enabled = canCapture,
                        label = { Text(cmd, fontSize = 12.sp) },
                    )
                }
            }
        }
    }
}

/* ---------------- Results ---------------- */

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun EmptyResults() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Text(
            "No captures yet. Run the demo, then say a command.",
            modifier = Modifier.padding(16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ResultCard(card: CaptureCardUi) {
    Card(elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                card.intent,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "${card.evidenceCount} evidence frame${if (card.evidenceCount == 1) "" else "s"}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            card.objects.forEach { ObjectBlock(it) }
            if (card.lineItems.isNotEmpty()) {
                HorizontalDivider()
                Text("Draft line items", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                card.lineItems.forEach { LineItemRow(it) }
            }
        }
    }
}

@Composable
private fun ObjectBlock(obj: CapturedObjectUi) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(obj.name, fontWeight = FontWeight.SemiBold)
            Text("   ", fontSize = 12.sp)
            ConfidencePill(obj.confidence)
        }
        obj.category?.let {
            Text("category: $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        obj.fields.forEach { field ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${field.key}: ",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(field.value, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text("  ", fontSize = 12.sp)
                ConfidencePill(field.confidence, small = true)
            }
        }
    }
}

@Composable
private fun ConfidencePill(confidence: Double, small: Boolean = false) {
    val pct = (confidence * 100).toInt()
    val color = when {
        confidence >= 0.85 -> Color(0xFF2E7D32)
        confidence >= 0.60 -> Color(0xFFF9A825)
        else -> Color(0xFFC62828)
    }
    M3Surface(color = color.copy(alpha = 0.15f), shape = RoundedCornerShape(50)) {
        Text(
            "$pct%",
            color = color,
            fontSize = if (small) 11.sp else 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun LineItemRow(item: LineItemUi) {
    val qty = if (item.quantity % 1.0 == 0.0) item.quantity.toInt().toString() else item.quantity.toString()
    Column(Modifier.padding(vertical = 2.dp)) {
        Row {
            Text(
                item.code,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
            Text("  $qty ${item.unit}", fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        Text(item.description, fontSize = 13.sp)
        if (item.rationale.isNotBlank()) {
            Text(
                item.rationale,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/* ---------------- JSON ---------------- */

@Composable
private fun JsonSection(json: String) {
    var expanded by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF14181D))) {
        Column(Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "JSON job record",
                    color = Color(0xFFE6E9F0),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Hide" else "Show")
                }
            }
            if (expanded) {
                Box(
                    Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    Text(
                        json,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = Color(0xFFBFE3C6),
                    )
                }
            }
        }
    }
}
