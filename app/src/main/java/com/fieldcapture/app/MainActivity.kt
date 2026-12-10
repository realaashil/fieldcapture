package com.fieldcapture.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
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

    // Mic + Bluetooth permissions for voice STT and DAT device discovery.
    private val runtimePermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    private var vmRef: CaptureViewModel? = null

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) vmRef?.startLiveCamera()
        }

    // Video picker (single-tap photo picker, videos only); the ViewModel imports + runs it.
    private val pickVideo =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) vmRef?.onVideoPicked(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val needed = buildList {
            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (needed.isNotEmpty()) runtimePermissions.launch(needed.toTypedArray())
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
                        onUseCamera = {
                            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                                == PackageManager.PERMISSION_GRANTED
                            ) {
                                vm.startLiveCamera()
                            } else {
                                cameraPermission.launch(Manifest.permission.CAMERA)
                            }
                        },
                        onPauseSession = vm::pauseSession,
                        onResumeSession = vm::resumeSession,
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
