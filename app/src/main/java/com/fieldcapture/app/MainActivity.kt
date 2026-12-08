package com.fieldcapture.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fieldcapture.app.capture.CaptureViewModel
import com.fieldcapture.app.ui.CaptureActions
import com.fieldcapture.app.ui.CaptureScreen
import com.fieldcapture.app.ui.FieldCaptureTheme

class MainActivity : ComponentActivity() {

    // Mic permission for phone-mic STT; the voice button no-ops gracefully until it's granted.
    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private var vmRef: CaptureViewModel? = null

    // Video picker (single-tap photo picker, videos only); the ViewModel imports + runs it.
    private val pickVideo =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) vmRef?.onVideoPicked(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
        setContent {
            FieldCaptureTheme {
                val vm: CaptureViewModel = viewModel()
                vmRef = vm
                val state by vm.uiState.collectAsStateWithLifecycle()
                CaptureScreen(
                    state = state,
                    actions = CaptureActions(
                        onRunDemo = vm::runDemo,
                        onPickVideo = {
                            pickVideo.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.VideoOnly,
                                ),
                            )
                        },
                        // "Try sample" streams the bundled HEVC walk-through (no pick/transcode).
                        onUseCamera = vm::runDemo,
                        onEndSession = vm::endSession,
                        onSimulateDisconnect = vm::simulateDisconnect,
                        onCapture = vm::capture,
                        onSetSurface = vm::setSurface,
                        onClearError = vm::clearError,
                        onSetOnline = vm::setOnline,
                        onStartVoice = vm::startListening,
                        onStopVoice = vm::stopListening,
                        onCaptureFromAudio = vm::captureFromWalkthroughAudio,
                    ),
                )
            }
        }
    }
}
