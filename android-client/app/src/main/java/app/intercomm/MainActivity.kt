package app.intercomm

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb

class MainActivity : ComponentActivity() {
    private val setup: SetupModel by viewModels()
    private val team: TeamModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(Ink.Background.toArgb())
        enableEdgeToEdge(bars, bars)
        if (savedInstanceState == null) openChatFrom(intent)
        setContent {
            val state by setup.state.collectAsState()
            // The camera also fills the space behind the system bars.
            val fullScreen = state.screen == Screen.Scan
            Box(Modifier.fillMaxSize().background(Ink.Background).then(if (fullScreen) Modifier else Modifier.safeDrawingPadding())) {
                if (state.screen == Screen.Home) state.team?.let { TeamScreens(team, it, onInvite = setup::openInvite) }
                else SetupScreens(state, setup)
                // After leaving a team, the next one starts at its main screen.
                LaunchedEffect(state.team?.id) { if (state.team == null) team.home() }
                val ring by PrivateCalls.ring.collectAsState()
                if (ring?.isIncoming == true && state.screen != Screen.Home) { // Such as while inviting crew.
                    LaunchedEffect(ring?.id) { startActivity(Intent(this@MainActivity, RingActivity::class.java)) }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openChatFrom(intent)
    }

    private fun openChatFrom(intent: Intent) {
        val chat = intent.getStringExtra(MessageNotifier.EXTRA_CHAT) ?: return
        team.openChat(chat)
        if (intent.getBooleanExtra(MessageNotifier.EXTRA_JOIN, false)) team.join(chat)
    }

    override fun onStart() {
        super.onStart()
        MessageNotifier.appVisible.value = true
        setup.onVisible()
    }

    override fun onStop() {
        MessageNotifier.appVisible.value = false
        setup.onHidden()
        super.onStop()
    }
}
