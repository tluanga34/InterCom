package app.intercomm

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.launch

/** An incoming call or alert, also over the lock screen. It shows nothing else of the app while locked. */
class RingActivity : ComponentActivity() {
    /** The group whose call was accepted here, which is then shown here too. */
    private var acceptedGroup by mutableStateOf<String?>(null)

    private val volumeKeys = VolumeKeys(this)

    override fun onKeyDown(keyCode: Int, event: KeyEvent) = volumeKeys.pressed(event) || super.onKeyDown(keyCode, event)
    override fun onKeyUp(keyCode: Int, event: KeyEvent) = volumeKeys.pressed(event) || super.onKeyUp(keyCode, event)

    override fun onPause() {
        volumeKeys.release()
        super.onPause()
    }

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
            val alert = shift.alerting(me)
            val testRinging by TestCalls.ringing.collectAsState()
            val incoming = ring?.takeIf { it.isIncoming && it.chat != call.chat }
            val ringingGroup = shift.groups.find { it.chat == shift.ringing }
            val callGroup = shift.groups.find { call.inCall && it.chat == call.chat && it.chat == acceptedGroup }
            val inPrivateCall = call.inCall && call.chat.startsWith("crew:")
            Box(Modifier.fillMaxSize().background(if (alert == null) Ink.Background else Ink.Red).safeDrawingPadding()) {
                if (alert != null) {
                    BackHandler {} // Answer or close it.
                    AlertScreen(alert, me, shift.crew, { ShiftService.replyToAlert(alert.id, Alert.ON_IT) }) {
                        ShiftService.replyToAlert(alert.id, Alert.SEEN)
                    }
                } else if (incoming != null) {
                    BackHandler {} // Accept or decline.
                    // Kept, so that it doesn't change while the call is being accepted.
                    val detail = remember(incoming.id) { incomingDetail(incoming, me, shift, call) }
                    IncomingScreen(personName(incoming.chat), detail, null, PrivateCalls::end) { accept() }
                } else if (inPrivateCall) {
                    BackHandler { openChat(call.chat) }
                    PrivateCallScreen(
                        personName(call.chat), call, onMinimise = { openChat(call.chat) },
                        onSpeaker = { CallService.toggleSpeaker(this@RingActivity) }, onMic = CallService::toggleMic,
                        onChat = { openChat(call.chat) }, onEnd = { CallService.leave(this@RingActivity) },
                    )
                } else if (callGroup != null) {
                    BackHandler { openChat(call.chat) }
                    GroupCallScreen(
                        callGroup, me, shift, call, onMinimise = { openChat(call.chat) },
                        onSpeaker = { CallService.toggleSpeaker(this@RingActivity) }, onMic = CallService::toggleMic,
                        onChat = { openChat(call.chat) }, onLeave = { CallService.leave(this@RingActivity) },
                    )
                } else if (ringingGroup != null) {
                    BackHandler {} // Accept or decline.
                    IncomingGroupScreen(ringingGroup, shift) { accept() }
                } else if (testRinging) {
                    TestRingingScreen { TestCalls.worked(Settings(this@RingActivity)) }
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
        val private = PrivateCalls.ring.value?.takeIf { it.isIncoming }
        if (private == null) acceptedGroup = ShiftService.state.value.ringing
        if (private == null && acceptedGroup == null && TestCalls.ringing.value) TestCalls.worked(Settings(this))
        (private?.chat ?: acceptedGroup)?.let { CallService.join(this, it) }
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
