package app.intercomm

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A group call with everyone in the group, in it or not. */
@Composable
fun GroupCallScreen(
    group: Group, me: String, shift: ShiftState, call: CallState,
    onMinimise: () -> Unit, onSpeaker: () -> Unit, onMic: () -> Unit, onChat: () -> Unit, onLeave: () -> Unit,
) {
    val startedAt = shift.calls.find { it.chat == group.chat }?.startedAt ?: 0
    val now = startedAt + secondsSince(startedAt) * 1000
    val name = shift.crew.find { it.id == me }?.name.orEmpty()
    CallScreen(
        group.name, group.accent, call.copy(me = call.me ?: Person(me, name, micOn = false, talking = false)),
        onMinimise, onSpeaker, onMic, onChat, onLeave, absent = shift.absent(group, me, call.others.map { it.id }, now),
    )
}

/** Screens 8 and 8b-8d of the design. */
@Composable
fun CallScreen(
    title: String,
    accent: Color,
    state: CallState,
    onMinimise: () -> Unit,
    onSpeaker: () -> Unit,
    onMic: () -> Unit,
    onChat: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
    absent: List<Absent> = emptyList(),
    onTalk: (Boolean) -> Unit = CallService::talk,
) {
    Column(modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        CallHeader(
            title, if (state.connected) "Group call, ${clock(secondsSince(state.joinedAt))}" else state.status, onMinimise,
        )
        Tiles(state, absent, accent, Modifier.weight(1f))
        HoldToTalkButton(state, accent, onTalk)
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Control("Speaker", R.drawable.ic_speaker, state.speakerOn, onClick = onSpeaker)
            if (state.micOn && !state.holding) Control("Mute", R.drawable.ic_mic, true, onClick = onMic)
            else Control("Unmute", R.drawable.ic_mic_off, false, onClick = onMic)
            Control("Chat", R.drawable.ic_chat, false, onClick = onChat)
            Control("Leave", R.drawable.ic_hang_up, false, idle = Ink.Red, onClick = onLeave)
        }
    }
}

@Composable
fun CallHeader(title: String, status: String, onMinimise: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onMinimise),
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(R.drawable.ic_minimise), "Minimise call", tint = Ink.Text) }
        Column {
            PageTitle(title, 28.sp)
            Text(status, style = body(15.sp, Ink.Dim))
        }
    }
}

/** By name, so that people keep their place when they join. Two per row, with an odd last person (always you) across the full width. Scrolls when they no longer fit. */
@Composable
private fun Tiles(state: CallState, absent: List<Absent>, accent: Color, modifier: Modifier) {
    val others = state.others.map { it to null } + absent.map { Person(it.id, it.name, micOn = false, talking = false) to it.why }
    val rows = (others.sortedBy { it.first.name.lowercase() } + listOfNotNull(state.me).map { it to null }).chunked(2)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (rows.isEmpty()) return@BoxWithConstraints
        val gap = 12.dp
        val height = ((maxHeight - gap * (maxOf(rows.size, 2) - 1)) / maxOf(rows.size, 2)).coerceAtLeast(112.dp)
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(gap)) {
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { (person, absence) ->
                        key(person.id) {
                            Tile(person, absence, person.id == state.me?.id, accent, height, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(
    person: Person, absence: Absence?, isMe: Boolean, accent: Color, height: Dp, modifier: Modifier,
) {
    val talking = person.talking && person.micOn
    val avatar = if (height >= 184.dp) 92.dp else 52.dp
    val shape = RoundedCornerShape(20.dp)
    val edge = if (absence != null) Ink.Avatar else if (talking) accent else Ink.Panel
    val faded = absence != null && absence != Absence.Ringing && absence != Absence.Joining
    Column(
        modifier.height(height).clip(shape).background(if (absence == null) Ink.Panel else Ink.Background)
            .border(if (absence == null) 3.dp else 2.dp, edge, shape).padding(if (avatar == 92.dp) 8.dp else 4.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(if (avatar == 92.dp) 12.dp else 2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(avatar).then(if (absence == Absence.Ringing) Modifier.pulse() else Modifier)
                .background(if (faded) Ink.Control else Ink.Avatar, CircleShape).clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            val size = if (avatar == 92.dp) 42.sp else 24.sp
            Text(initial(person.name), style = heading(size).copy(color = if (faded) Ink.Dim else Ink.Text))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (isMe) "You" else person.name, style = heading(24.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val icon = if (absence != null) absence.icon else R.drawable.ic_mic_off.takeIf { !person.micOn }
                val colour = absence?.colour ?: Ink.Dim
                if (icon != null) Icon(painterResource(icon), null, Modifier.size(18.dp), colour)
                val label = absence?.label ?: if (talking) "Talking" else if (person.micOn) "Microphone on" else "Muted"
                Text(label, style = body(15.sp, colour), maxLines = 1)
            }
        }
    }
}

/** A ring that swells and fades around someone whose phone is ringing. */
@Composable
private fun Modifier.pulse(): Modifier {
    val swell by rememberInfiniteTransition(label = "ringing")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "ringing")
    return drawBehind { drawCircle(Ink.Text.copy(alpha = 0.16f * swell), size.minDimension / 2 + 8.dp.toPx() * swell) }
}

@Composable
fun RowScope.Control(
    label: String,
    @DrawableRes icon: Int,
    on: Boolean,
    idle: Color = Ink.Control,
    onClick: () -> Unit,
) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(20.dp))
            .clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(68.dp).background(if (on) Ink.Text else idle, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(28.dp), if (on) Ink.Background else Ink.Text)
        }
        Text(label, style = body(15.sp, weight = FontWeight.SemiBold))
    }
}
