package app.intercomm

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The microphone is on only while this is held. Shown in group calls. */
@Composable
fun HoldToTalkButton(call: CallState, accent: Color, onTalk: (Boolean) -> Unit) {
    val enabled = call.connected && (call.holding || !call.micOn)
    // Others can hear this person only once the microphone is really on.
    val live = call.holding && call.me?.micOn == true
    val talk by rememberUpdatedState(onTalk)
    DisposableEffect(enabled) {
        VolumeKeys.available = enabled
        onDispose {
            VolumeKeys.available = false
            talk(false)
        }
    }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(live) { if (live) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    val shape = RoundedCornerShape(20.dp)
    val colour = if (live) Ink.Background else Ink.Text
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).dimWhen(!enabled).clip(shape)
            .background(if (live) accent else Color.Transparent).border(2.dp, if (live) accent else Ink.Outline, shape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (!enabled) disabled()
                onClick("Start or stop talking") { // For screen readers, which can't hold.
                    talk(!call.holding)
                    true
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onPress = {
                    talk(true)
                    try {
                        awaitRelease()
                    } finally {
                        talk(false)
                    }
                })
            },
        Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_mic), null, Modifier.size(28.dp), colour)
        Column {
            Text(if (live) "Talking" else if (call.holding) "Wait" else "Hold to talk", style = heading(24.sp, colour))
            Text(if (call.holding) "Let go to mute" else "Or hold a volume button", style = body(15.sp, colour))
        }
    }
}

/** While the button above is on screen, holding a volume button does the same. A short press still changes the volume. */
class VolumeKeys(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var down = false
    private var talking = false
    private val start = Runnable {
        talking = true
        CallService.talk(true)
    }

    /** Returns whether the press was handled here. */
    fun pressed(event: KeyEvent): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> AudioManager.ADJUST_RAISE
            KeyEvent.KEYCODE_VOLUME_DOWN -> AudioManager.ADJUST_LOWER
            else -> return false
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (!available && !down) return false
            if (!down) handler.postDelayed(start, HOLD_MS)
            down = true
            return true
        }
        if (!down) return false
        if (!talking) {
            context.getSystemService(AudioManager::class.java)
                .adjustSuggestedStreamVolume(direction, AudioManager.STREAM_VOICE_CALL, AudioManager.FLAG_SHOW_UI)
        }
        release()
        return true
    }

    /** Let go, or the screen is no longer in front. */
    fun release() {
        handler.removeCallbacks(start)
        down = false
        if (!talking) return
        talking = false
        CallService.talk(false)
    }

    companion object {
        private const val HOLD_MS = 200L
        var available = false
    }
}
