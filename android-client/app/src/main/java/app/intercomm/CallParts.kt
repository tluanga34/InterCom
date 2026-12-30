package app.intercomm

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** A call that this person can join. */
data class Call(
    val chat: String,
    /** [SystemClock.elapsedRealtime] when it started. */
    val startedAt: Long,
    val startedBy: String,
    val people: List<String>,
    /** What the server knows about people who aren't in the call, such as "ringing". */
    val statuses: Map<String, String> = emptyMap(),
)

val Group.accent: Color get() = Ink.Groups[colour % Ink.Groups.size]

/** Seconds since [start], updated every second. */
@Composable
fun secondsSince(start: Long): Long {
    fun now() = (SystemClock.elapsedRealtime() - start) / 1000
    val seconds by produceState(now(), start) {
        while (true) {
            value = now()
            delay(1000)
        }
    }
    return seconds
}

fun clock(seconds: Long): String {
    val time = "%02d:%02d".format(seconds / 60 % 60, seconds % 60)
    return if (seconds >= 3600) "${seconds / 3600}:$time" else time
}

/** The big button of screens 6 and 6b. */
@Composable
fun CallButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).dimWhen(!enabled).clip(RoundedCornerShape(16.dp))
            .background(Ink.Text).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_phone), null, tint = Ink.Background)
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = heading(24.sp, Ink.Background))
    }
}

/** The panel of screen 6c. */
@Composable
fun CallInProgress(call: Call, crew: List<Member>, onJoin: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Ink.Panel, RoundedCornerShape(20.dp))
            .padding(start = 18.dp, top = 14.dp, end = 14.dp, bottom = 14.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Call in progress", style = heading(22.sp))
            val minutes = secondsSince(call.startedAt) / 60
            val time = when {
                minutes < 1 -> "just started"
                minutes < 60 -> "$minutes min"
                else -> "${minutes / 60} h ${minutes % 60} min"
            }
            Text("${namesOf(call.people, crew)}, $time", style = body(15.sp, Ink.Dim))
        }
        Row(
            Modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(Ink.Text)
                .clickable(role = Role.Button, onClick = onJoin).padding(horizontal = 24.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_phone), null, tint = Ink.Background)
            Text("Join", style = heading(24.sp, Ink.Background))
        }
    }
}

fun namesOf(people: List<String>, crew: List<Member>): String {
    val names = people.map { id -> crew.find { it.id == id }?.name ?: "Someone" }
    return when (names.size) {
        0, 1 -> names.joinToString()
        2 -> "${names[0]} and ${names[1]}"
        3 -> "${names[0]}, ${names[1]} and ${names[2]}"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} more"
    }
}

/** Screen 5b: someone else has started a call. */
@Composable
fun CallAlert(group: Group, startedBy: String, onJoin: () -> Unit, onDismiss: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 84.dp).shadow(12.dp, shape)
            .background(Ink.Text, shape).padding(start = 14.dp, top = 12.dp, end = 6.dp, bottom = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Assertive },
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).background(group.accent, RoundedCornerShape(12.dp)), Alignment.Center) {
            Icon(painterResource(R.drawable.ic_phone_fill), null, tint = Ink.Background)
        }
        Column(Modifier.weight(1f)) {
            Text(
                "${group.name} call", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = heading(24.sp, Ink.Background),
            )
            Text(
                "Started by $startedBy", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = body(16.sp, Color(0xFF4A5157)),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(Ink.Background)
                    .clickable(role = Role.Button, onClick = onJoin)
                    .semantics { contentDescription = "Join ${group.name} call" }.padding(horizontal = 22.dp),
                Alignment.Center,
            ) { Text("Join", style = heading(20.sp)) }
            Box(
                Modifier.size(44.dp, 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onDismiss),
                Alignment.Center,
            ) { Icon(painterResource(R.drawable.ic_close), "Dismiss", tint = Ink.Background) }
        }
    }
}

/** Screens 5h and 6h: shown above every page while the call screen is minimised. */
@Composable
fun InCallBar(title: String, accent: Color, call: CallState, onReturn: () -> Unit, onMic: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp).fillMaxWidth().heightIn(min = 64.dp).clip(shape)
            .background(accent).clickable(role = Role.Button, onClick = onReturn)
            .semantics { contentDescription = "Return to $title" }
            .padding(start = 16.dp, top = 6.dp, end = 8.dp, bottom = 6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            val time = if (call.connected) ", ${clock(secondsSince(call.joinedAt))}" else ""
            Text(title + time, maxLines = 1, overflow = TextOverflow.Ellipsis, style = heading(22.sp, Ink.Background))
            val status = if (!call.connected) call.status else if (call.micOn) "Microphone on" else "Muted"
            Text("$status. Tap to return", maxLines = 1, style = body(15.sp, Ink.Background))
        }
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(if (call.micOn) Ink.Text else Ink.Background)
                .clickable(role = Role.Button, onClick = onMic),
            Alignment.Center,
        ) {
            Icon(
                painterResource(if (call.micOn) R.drawable.ic_mic else R.drawable.ic_mic_off),
                if (call.micOn) "Mute" else "Unmute", tint = if (call.micOn) Ink.Background else Ink.Text,
            )
        }
    }
}
