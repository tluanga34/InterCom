package app.intercomm

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val AcceptGreen = Color(0xFF1B7F45)

/** Screens 9 and 9b, and 9c for a [group]. [detail] is the line under the name. */
@Composable
fun IncomingScreen(name: String, detail: String, group: Group?, onDecline: () -> Unit, onAccept: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(start = 24.dp, top = 56.dp, end = 24.dp, bottom = 40.dp)) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            Arrangement.spacedBy(32.dp), Alignment.CenterHorizontally,
        ) {
            Text(if (group == null) "Incoming private call" else "Incoming group call", style = body(20.sp, Ink.Dim))
            if (group == null) BigAvatar(name) else BigGroupIcon(group)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    name, Modifier.semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = heading(56.sp).copy(textAlign = TextAlign.Center),
                )
                if (detail.isNotEmpty()) Text(detail, style = body(20.sp, Ink.Dim).copy(textAlign = TextAlign.Center))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Answer("Decline", R.drawable.ic_hang_up, Ink.Red, onDecline)
            Answer("Accept", R.drawable.ic_phone, AcceptGreen, onAccept)
        }
    }
}

/** Screen 9c. */
@Composable
fun IncomingGroupScreen(group: Group, shift: ShiftState, onAccept: () -> Unit) {
    val startedBy = shift.calls.find { it.chat == group.chat }?.startedBy
    val starter = shift.crew.find { it.id == startedBy }?.name ?: "someone"
    IncomingScreen(group.name, "Started by $starter", group, ShiftService::declineGroupCall, onAccept)
}

/** What the screen says under the caller's name. */
fun incomingDetail(ring: Ring, me: String, shift: ShiftState, call: CallState): String {
    val current = shift.groups.find { it.chat == call.chat }
    if (call.inCall && current != null) return "Accepting leaves the ${current.name} call"
    val shared = shift.groups.find { me in it.members && ring.chat.removePrefix("crew:") in it.members }
    return shared?.let { "${it.name} group" }.orEmpty()
}

@Composable
private fun RowScope.Answer(label: String, @DrawableRes icon: Int, colour: Color, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onClick),
        Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(96.dp).background(colour, CircleShape), Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(44.dp), Color.White)
        }
        Text(label, style = body(20.sp, weight = FontWeight.SemiBold))
    }
}

@Composable
private fun BigAvatar(name: String) {
    Box(Modifier.size(184.dp).background(Ink.Avatar, CircleShape).clearAndSetSemantics {}, Alignment.Center) {
        Text(initial(name), style = heading(84.sp))
    }
}

@Composable
private fun BigGroupIcon(group: Group) {
    Box(Modifier.size(184.dp).background(group.accent, RoundedCornerShape(46.dp)), Alignment.Center) {
        Icon(painterResource(R.drawable.ic_group), null, Modifier.size(100.dp), Ink.Background)
    }
}

/** Screens 10 and 10b. */
@Composable
fun PrivateCallScreen(
    name: String, state: CallState,
    onMinimise: () -> Unit, onSpeaker: () -> Unit, onMic: () -> Unit, onChat: () -> Unit, onEnd: () -> Unit,
) {
    val other = state.others.firstOrNull()
    Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(18.dp)) {
        CallHeader(
            name,
            when {
                state.ringing -> "Private call"
                state.connected -> "Private call, ${clock(secondsSince(state.joinedAt))}"
                else -> state.status
            },
            onMinimise,
        )
        Column(
            Modifier.weight(1f).fillMaxWidth().background(Ink.Panel, RoundedCornerShape(28.dp)).padding(16.dp),
            Arrangement.spacedBy(22.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            BigAvatar(name)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = heading(38.sp))
                val line = when {
                    state.ringing -> "Ringing"
                    !state.connected || other == null -> "Connecting"
                    !other.micOn -> "Muted"
                    other.talking -> "Talking"
                    else -> "Microphone on"
                }
                Text(line, style = body(18.sp, Ink.Dim))
            }
        }
        Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(4.dp)) {
            if (!state.ringing) {
                Control("Speaker", R.drawable.ic_speaker, state.speakerOn, onClick = onSpeaker)
                if (state.micOn) Control("Mute", R.drawable.ic_mic, true, onClick = onMic)
                else Control("Unmute", R.drawable.ic_mic_off, false, onClick = onMic)
                Control("Chat", R.drawable.ic_chat, false, onClick = onChat)
            }
            Control("End", R.drawable.ic_hang_up, false, idle = Ink.Red, onClick = onEnd)
        }
    }
}
