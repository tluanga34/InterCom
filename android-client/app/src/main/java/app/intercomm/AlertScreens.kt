package app.intercomm

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Date

/** At the bottom of the main screen. */
@Composable
fun AlertButton(enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).alpha(if (enabled) 1f else 0.4f).clip(shape)
            .border(2.dp, Ink.Red, shape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_alert), null, tint = Ink.Warning)
        Text("Alert everyone", style = heading(22.sp))
    }
}

/** Screen 5l: an alert that is going on. */
@Composable
fun AlertPanel(alert: Alert, me: String, crew: List<Member>, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Ink.Red, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(alert.text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = heading(22.sp, Color.White))
            val whose = if (alert.sender == me) "Your alert" else "${nameOf(alert.sender, crew)}'s alert"
            Text("$whose. ${alert.whoIsOnIt(me, crew) ?: "Nobody is on it yet"}", style = body(15.sp, Color.White))
        }
        Box(
            Modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(14.dp)).background(Ink.Text)
                .clickable(role = Role.Button, onClick = onOpen).padding(horizontal = 18.dp),
            Alignment.Center,
        ) { Text("Open", style = heading(19.sp, Ink.Background)) }
    }
}

private fun nameOf(id: String, crew: List<Member>) = crew.find { it.id == id }?.name ?: "Someone"

/** The buttons' texts, and what each puts in the box. */
private val STARTS = listOf(
    "Medical" to "Medical at ", "Security" to "Security at ", "Fire" to "Fire at ", "Stop the show" to "Stop the show",
)

/** Screen 13. */
@Composable
fun NewAlertScreen(busy: Boolean, error: String?, onBack: () -> Unit, start: String = "", onSend: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(start) }
    AlertPage("Alert everyone", onBack, button = {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).dimWhen(busy || text.isBlank()).clip(RoundedCornerShape(16.dp))
                .background(Ink.Red)
                .clickable(enabled = !busy && text.isNotBlank(), role = Role.Button) { onSend(text.trim()) },
            Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_alert), null, tint = Color.White)
            Text("Send alert", style = heading(24.sp, Color.White))
        }
    }) {
        Text("Rings loudly on every phone on shift, even on silent.", style = body(17.sp, Ink.Dim))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            STARTS.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (label, starts) ->
                        val shape = RoundedCornerShape(16.dp)
                        Box(
                            Modifier.weight(1f).heightIn(min = 58.dp).clip(shape).border(2.dp, Ink.Outline, shape)
                                .clickable(role = Role.Button) { text = starts },
                            Alignment.Center,
                        ) { Text(label, style = heading(22.sp)) }
                    }
                }
            }
        }
        WithError(error) {
            InputBox(
                text, { text = it.take(Alert.MAX_LENGTH) }, "What's happening, and where?", height = 112.dp,
                hint = "What's happening, and where?", lines = 4,
                keyboard = KeyboardOptions(KeyboardCapitalization.Sentences),
            )
        }
    }
}

@Composable
private fun AlertPage(
    title: String, onBack: () -> Unit, button: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 24.dp),
        Arrangement.spacedBy(18.dp),
    ) {
        PageHeader(title, null, onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(18.dp), content = content,
        )
        button()
    }
}

/** Screen 13b, also over the lock screen. */
@Composable
fun AlertScreen(alert: Alert, me: String, crew: List<Member>, onItNow: () -> Unit, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Ink.Red).padding(start = 24.dp, top = 56.dp, end = 24.dp, bottom = 24.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .semantics { liveRegion = LiveRegionMode.Assertive },
            Arrangement.spacedBy(28.dp), Alignment.CenterHorizontally,
        ) {
            Text("Alert from ${nameOf(alert.sender, crew)}", style = body(20.sp, Color.White))
            Icon(painterResource(R.drawable.ic_alert), null, Modifier.size(120.dp), Color.White)
            Text(
                alert.text, Modifier.semantics { heading() },
                style = heading(48.sp, Color.White).copy(textAlign = TextAlign.Center),
            )
            val onIt = alert.whoIsOnIt(me, crew)
            if (onIt != null) Text(onIt, style = body(20.sp, Color.White).copy(textAlign = TextAlign.Center))
        }
        Box(
            Modifier.fillMaxWidth().heightIn(min = 76.dp).clip(RoundedCornerShape(16.dp)).background(Ink.Text)
                .clickable(role = Role.Button, onClick = onItNow),
            Alignment.Center,
        ) { Text("I'm on it", style = heading(24.sp, Ink.Background)) }
        OutlineButton("Close", Color.White, Color.White, onClick = onClose)
    }
}

/** Screen 13c. */
@Composable
fun AlertStatusScreen(
    alert: Alert, me: String, crew: List<Member>, canEnd: Boolean, live: Boolean, onBack: () -> Unit,
    onItNow: () -> Unit, onEnd: () -> Unit,
) = AlertPage("Alert", onBack, button = {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (alert.sender != me && alert.replies[me] != Alert.ON_IT) WideButton("I'm on it", onClick = onItNow)
        if (canEnd) OutlineButton("End alert", Ink.Outline, Ink.Text, busy = !live, onClick = onEnd)
    }
}) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().background(Ink.Red, RoundedCornerShape(16.dp)).padding(18.dp, 16.dp)) {
        Text(alert.text, style = heading(28.sp, Color.White))
        val time = remember(alert.at / 60_000) { DateFormat.getTimeFormat(context).format(Date(alert.at)) }
        val from = if (alert.sender == me) "you" else nameOf(alert.sender, crew)
        Text("From $from, $time", Modifier.padding(top = 4.dp), style = body(16.sp, Color.White))
    }
    Column {
        crew.filter { it.id != alert.sender }.sortedBy { alert.statusOf(it) }.forEach { person ->
            val status = alert.statusOf(person)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).semantics(mergeDescendants = true) {},
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                RowName(if (person.id == me) "You" else person.name, Modifier.weight(1f))
                val weight = if (status == AlertStatus.OnIt) FontWeight.SemiBold else FontWeight.Normal
                Text(status.label, style = body(16.sp, status.colour, weight))
            }
            Divider()
        }
    }
}
