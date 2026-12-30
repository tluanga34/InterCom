package app.intercomm

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.launch

/** An incoming private call, also over the lock screen. It shows nothing else of the app while locked. */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        val bars = SystemBarStyle.dark(Ink.Background.toArgb())
        enableEdgeToEdge(bars, bars)
        if (savedInstanceState == null) acceptIfAsked(intent)
        val me = Settings(this).login?.id.orEmpty()
        setContent {
            val ring by PrivateCalls.ring.collectAsState()
            val call by CallService.state.collectAsState()
            val shift by ShiftService.state.collectAsState()
            val incoming = ring?.takeIf { it.isIncoming && it.chat != call.chat }
            val inPrivateCall = call.inCall && call.chat.startsWith("crew:")
            Box(Modifier.fillMaxSize().background(Ink.Background).safeDrawingPadding()) {
                if (incoming != null) {
                    BackHandler {} // Accept or decline.
                    // Kept, so that it doesn't change while the call is being accepted.
                    val detail = remember(incoming.id) { incomingDetail(incoming, me, shift, call) }
                    IncomingScreen(personName(incoming.chat), detail, PrivateCalls::end) { accept() }
                } else if (inPrivateCall) {
                    BackHandler { openChat(call.chat) }
                    PrivateCallScreen(
                        personName(call.chat), call, onMinimise = { openChat(call.chat) },
                        onSpeaker = { CallService.toggleSpeaker(this@RingActivity) }, onMic = CallService::toggleMic,
                        onChat = { openChat(call.chat) }, onEnd = { CallService.leave(this@RingActivity) },
                    )
                } else {
                    LaunchedEffect(Unit) {
                        if (call.status.isNotEmpty()) {
                            Toast.makeText(applicationContext, call.status, Toast.LENGTH_LONG).show()
                            CallService.clearStatus()
                        }
                        finish()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        acceptIfAsked(intent)
    }

    private fun acceptIfAsked(intent: Intent) {
        // Only when on screen, or Android refuses to start the microphone.
        if (intent.getBooleanExtra(EXTRA_ACCEPT, false)) lifecycleScope.launch { lifecycle.withResumed { accept() } }
    }

    private fun accept() {
        PrivateCalls.ring.value?.takeIf { it.isIncoming }?.let { CallService.join(this, it.chat) }
    }

    /** Chats need the phone to be unlocked. */
    private fun openChat(chat: String) {
        val open = Intent(this, MainActivity::class.java).putExtra(MessageNotifier.EXTRA_CHAT, chat)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) {
            startActivity(open)
            finish()
            return
        }
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                startActivity(open)
                finish()
            }
        })
    }

    companion object {
        const val EXTRA_ACCEPT = "accept"
    }
}
