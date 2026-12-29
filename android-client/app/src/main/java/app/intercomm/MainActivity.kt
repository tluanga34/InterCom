package app.intercomm

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb

class MainActivity : ComponentActivity() {
    private val setup: SetupModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(Ink.Background.toArgb())
        enableEdgeToEdge(bars, bars)
        setContent {
            val call by CallService.state.collectAsState()
            val state by setup.state.collectAsState()
            // The camera also fills the space behind the system bars.
            val fullScreen = !call.inCall && state.screen == Screen.Scan
            Box(Modifier.fillMaxSize().background(Ink.Background).then(if (fullScreen) Modifier else Modifier.safeDrawingPadding())) {
                when {
                    call.inCall -> CallScreen(
                        call,
                        onMinimise = { moveTaskToBack(true) },
                        onSpeaker = { CallService.toggleSpeaker(this@MainActivity) },
                        onMic = CallService::toggleMic,
                        onLeave = { CallService.leave(this@MainActivity) },
                    )
                    state.screen == Screen.VoiceTest -> {
                        BackHandler { setup.back() }
                        TestSetupScreen(call.status)
                    }
                    state.screen == Screen.Home -> state.team?.let {
                        Home(it, setup.crewId, onInvite = setup::openInvite, onVoiceTest = setup::openVoiceTest)
                    }
                    else -> SetupScreens(state, setup)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        setup.onVisible()
    }

    override fun onStop() {
        setup.onHidden()
        super.onStop()
    }
}
