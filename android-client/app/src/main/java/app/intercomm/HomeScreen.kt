package app.intercomm

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/** Screen 5: asks for what Android needs before going on shift. */
@Composable
fun Home(team: Team, me: String?, onInvite: () -> Unit, onVoiceTest: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val shift by ShiftService.state.collectAsState()
    var micDenied by remember { mutableStateOf(false) }
    fun micAllowed() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        micDenied = !micAllowed()
        if (!micDenied) {
            ShiftService.start(context)
            if (!settings.askedForBackground) {
                settings.askedForBackground = true
                askToRunInBackground(context)
            }
        }
    }
    fun goOnShift() = ask.launch(buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray())

    // Each time the app comes to the front. Android allows a microphone service to start only then.
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (settings.wantsShift && !ShiftService.state.value.on) goOnShift()
    }
    HomeScreen(
        team.name, me, shift, micDenied && !shift.on, onInvite, onVoiceTest,
        onShift = { on ->
            if (on) {
                settings.wantsShift = true
                settings.askedForBackground = false // Ask again, as this matters for staying on shift.
                goOnShift()
            } else {
                ShiftService.end(context)
            }
        },
    )
}

@SuppressLint("BatteryLife") // Staying on shift needs this, and the app isn't on Google Play.
private fun askToRunInBackground(context: Context) {
    if (context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)) return
    // A few phones have no such page.
    runCatching {
        context.startActivity(
            Intent(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()),
        )
    }
}

/** Screens 5 and 5c-5f. Groups arrive in phase 4. */
@Composable
fun HomeScreen(
    teamName: String, me: String?, shift: ShiftState, micDenied: Boolean, onInvite: () -> Unit,
    onVoiceTest: () -> Unit, onShift: (Boolean) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val others = shift.crew.filter { it.id != me }
    val alone = shift.crew.isNotEmpty() && others.isEmpty()
    Column(
        Modifier.fillMaxSize().padding(start = 24.dp, top = 12.dp, end = 24.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        Header(teamName, shift, onInvite, onVoiceTest)
        ShiftSwitch(shift, onShift)
        if (micDenied) {
            Text(
                "Allow the microphone in Android settings first",
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = body(16.sp, Ink.Warning),
            )
        }
        if (alone) {
            NoOneYet(onInvite)
        } else {
            SearchBox(query) { query = it }
            val found = others.filter { it.name.contains(query.trim(), ignoreCase = true) }
            if (found.isEmpty() && query.isNotBlank()) {
                Text("No crew or groups match \"$query\"", style = body(17.sp, Ink.Dim))
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().alpha(if (shift.on && !shift.outOfRange) 1f else 0.4f)) {
                items(found, key = { it.id }) { CrewRow(it, showStatus = shift.live) }
            }
        }
    }
}

@Composable
private fun Header(teamName: String, shift: ShiftState, onInvite: () -> Unit, onVoiceTest: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                teamName,
                // Temporary, until phase 5: press and hold for the voice test.
                Modifier.combinedClickable(
                    remember { MutableInteractionSource() }, indication = null,
                    onLongClickLabel = "Voice test", onLongClick = onVoiceTest, onClick = {},
                ).semantics { heading() },
                maxLines = 2, overflow = TextOverflow.Ellipsis, style = heading(36.sp).copy(lineHeight = 1.05.em),
            )
            val status = when {
                !shift.on -> "Not connected"
                shift.outOfRange -> "Out of range, reconnecting"
                !shift.live -> "Connecting"
                else -> "Connected, ${shift.crew.count { it.status == Status.On }} of ${shift.crew.size} on shift"
            }
            Text(
                status, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = body(16.sp, if (shift.on && shift.outOfRange) Ink.Warning else Ink.Dim),
            )
        }
        Box {
            Box(
                Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(Ink.Text)
                    .clickable(role = Role.Button) { menuOpen = !menuOpen },
                Alignment.Center,
            ) { Icon(painterResource(R.drawable.ic_add), "Add", tint = Ink.Background) }
            if (menuOpen) {
                val below = with(LocalDensity.current) { 58.dp.roundToPx() }
                Popup(
                    Alignment.TopEnd, IntOffset(0, below), { menuOpen = false }, PopupProperties(focusable = true),
                ) {
                    Box(
                        Modifier.width(200.dp).heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).background(Ink.Text)
                            .clickable(role = Role.Button) {
                                menuOpen = false
                                onInvite()
                            }.padding(horizontal = 18.dp),
                        Alignment.CenterStart,
                    ) { Text("Invite crew", style = body(18.sp, Ink.Background, FontWeight.SemiBold)) }
                }
            }
        }
    }
}

@Composable
private fun ShiftSwitch(shift: ShiftState, onShift: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(16.dp)).background(Ink.Panel)
            .toggleable(shift.on, role = Role.Switch, onValueChange = onShift).padding(horizontal = 16.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
            Text(if (shift.on) "On shift" else "Off shift", Modifier.alignByBaseline(), style = heading(22.sp))
            val hint = when {
                !shift.on -> "No voice or messages"
                shift.outOfRange -> "Waiting for crew Wi-Fi"
                else -> "Voice and chat are on"
            }
            Text(hint, Modifier.alignByBaseline(), style = body(15.sp, Ink.Dim))
        }
        Box(
            Modifier.size(58.dp, 34.dp).background(if (shift.on) Ink.Text else Color(0xFF4A5157), CircleShape).padding(4.dp),
            if (shift.on) Alignment.CenterEnd else Alignment.CenterStart,
        ) { Box(Modifier.size(26.dp).background(if (shift.on) Ink.Background else Ink.Text, CircleShape)) }
    }
}

@Composable
private fun NoOneYet(onInvite: () -> Unit) {
    Column(Modifier.padding(top = 28.dp), Arrangement.spacedBy(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("No one else is here yet", style = heading(26.sp))
            Text("Show them the team's QR code to join.", style = body(16.sp, Ink.Dim))
        }
        WideButton("Invite crew", onClick = onInvite)
    }
}

@Composable
private fun SearchBox(query: String, onChange: (String) -> Unit) {
    val label = "Search crew and groups"
    val style = body(18.sp)
    BasicTextField(
        value = query, onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        textStyle = style, singleLine = true, cursorBrush = SolidColor(Ink.Text),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        decorationBox = { text ->
            Row(
                Modifier.heightIn(min = 52.dp).border(2.dp, Ink.Outline, RoundedCornerShape(16.dp))
                    .padding(start = 16.dp, end = 14.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_search), null, tint = Ink.Dim)
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(label, Modifier.clearAndSetSemantics {}, style = style.copy(color = Ink.Outline))
                    }
                    text()
                }
            }
        },
    )
}

@Composable
private fun CrewRow(member: Member, showStatus: Boolean) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).semantics(mergeDescendants = true) {},
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            val circle = Color(0xFF343A3F)
            Box(
                Modifier.size(48.dp).border(2.dp, circle, CircleShape)
                    .background(if (member.status == Status.On) circle else Color.Transparent, CircleShape)
                    .clearAndSetSemantics {},
                Alignment.Center,
            ) { Text(initial(member.name), style = heading(22.sp)) }
            Column {
                Text(member.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = heading(22.sp).copy(lineHeight = 1.15.em))
                if (showStatus) {
                    when (member.status) {
                        Status.On -> Text("On shift", style = body(15.sp, Ink.OnShift))
                        Status.Off -> Text("Off shift", style = body(15.sp, Ink.Dim))
                        Status.Away -> Text("Out of range", style = body(15.sp, Ink.Warning))
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.Control))
    }
}

private fun initial(name: String) =
    if (name.isEmpty()) "" else String(Character.toChars(name.codePointAt(0))).uppercase()
