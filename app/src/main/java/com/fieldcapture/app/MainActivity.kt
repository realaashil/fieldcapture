package com.fieldcapture.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fieldcapture.app.capture.CaptureViewModel
import com.fieldcapture.app.ui.CaptureActions
import com.fieldcapture.app.ui.CaptureScreen
import com.fieldcapture.app.ui.FieldCaptureTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            FieldCaptureTheme {
                val vm: CaptureViewModel = viewModel()
                val state by vm.uiState.collectAsStateWithLifecycle()
                CaptureScreen(
                    state = state,
                    actions = CaptureActions(
                        onRunDemo = vm::runDemo,
                        onEndSession = vm::endSession,
                        onSimulateDisconnect = vm::simulateDisconnect,
                        onCapture = vm::capture,
                        onSetSurface = vm::setSurface,
                        onClearError = vm::clearError,
                        onSetOnline = vm::setOnline,
                    ),
                )
            }
        }
    }
}
