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
fun Home(
    team: Team, me: String, unread: Map<String, Int>, last: Map<String, Message>?, onInvite: () -> Unit,
    onOpen: (chat: String) -> Unit, onNewGroup: () -> Unit, onJoin: (chat: String) -> Unit, options: List<MenuItem>,
    onPhoneSetup: () -> Unit, onAlert: () -> Unit, onOpenAlert: (id: String) -> Unit,
) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val shift by ShiftService.state.collectAsState()
    var micDenied by remember { mutableStateOf(false) }
    var needsSetup by remember { mutableStateOf(phoneSetupLeft(context).isNotEmpty()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { needsSetup = phoneSetupLeft(context).isNotEmpty() }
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
        team.name, me, shift, unread, last, micDenied && !shift.on, onInvite, onOpen, onNewGroup, onJoin, options,
        onShift = { on ->
            if (on) {
                settings.wantsShift = true
                settings.askedForBackground = false // Ask again, as this matters for staying on shift.
                goOnShift()
            } else {
                ShiftService.end(context)
            }
        },
        onAlert = onAlert, onOpenAlert = onOpenAlert,
        panel = {
            val update by Updates.state.collectAsState()
            val release = update.release
            if (release != null) {
                HomePanel(
                    "Update ready", update.error ?: "Version ${release.name}. Restarts the app",
                    update.progress?.let { "$it%" } ?: "Update", enabled = update.progress == null,
                ) { Updates.install(context.applicationContext, settings.server) }
            } else if (needsSetup) {
                HomePanel("Set up this phone", "So calls reach you when it's locked", "Set up", onClick = onPhoneSetup)
            }
        },
    )
}

@SuppressLint("BatteryLife") // Staying on shift needs this, and the app isn't on Google Play.
fun askToRunInBackground(context: Context) {
    if (context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)) return
    // A few phones have no such page.
    runCatching {
        context.startActivity(
            Intent(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()),
        )
    }
}

/** Screens 5 and 5c-5l. */
@Composable
fun HomeScreen(
    teamName: String, me: String, shift: ShiftState, unread: Map<String, Int>, last: Map<String, Message>?,
    micDenied: Boolean,
    onInvite: () -> Unit, onOpen: (chat: String) -> Unit, onNewGroup: () -> Unit, onJoin: (chat: String) -> Unit,
    options: List<MenuItem>, onShift: (Boolean) -> Unit, onAlert: () -> Unit = {}, onOpenAlert: (id: String) -> Unit = {},
    panel: @Composable () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    val others = shift.crew.filter { it.id != me }
    val alone = shift.crew.isNotEmpty() && others.isEmpty() && shift.groups.isEmpty()
    Column(
        Modifier.fillMaxSize().padding(start = 24.dp, top = 12.dp, end = 24.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        Header(teamName, shift, onInvite, onNewGroup, options)
        ShiftSwitch(shift, onShift)
        shift.alerts.take(2).forEach { alert -> key(alert.id) { AlertPanel(alert, me, shift.crew) { onOpenAlert(alert.id) } } }
        panel()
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
            fun matches(name: String) = name.contains(query.trim(), ignoreCase = true)
            val groups = shift.groups.filter { matches(it.name) }
            val found = others.filter { matches(it.name) }
            if (groups.isEmpty() && found.isEmpty() && query.isNotBlank()) {
                Text("No crew or groups match \"$query\"", style = body(17.sp, Ink.Dim))
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().alpha(if (shift.on && !shift.outOfRange) 1f else 0.4f)) {
                items(groups, key = { it.chat }) { group ->
                    val call = shift.calls.find { it.chat == group.chat && shift.live }
                    val join = { onJoin(group.chat) }.takeIf { call != null && me !in call.people }
                    ListRow({ GroupIcon(group) }, group.name, unread[group.chat], { onOpen(group.chat) }, onJoin = join) {
                        if (call != null) InCallLine(call.people.size, group.accent)
                        else if (last != null) LastMessage(last[group.chat], me, shift.crew, unread[group.chat] != null)
                    }
                }
                items(found, key = { it.chat }) { person ->
                    ListRow(
                        { Avatar(person) }, person.name, unread[person.chat], { onOpen(person.chat) },
                        status = person.status.takeIf { shift.live },
                    ) {
                        if (last != null) LastMessage(last[person.chat], me, null, unread[person.chat] != null)
                    }
                }
            }
            Box(Modifier.padding(bottom = 20.dp)) { AlertButton(shift.on && shift.live && !shift.outOfRange, onAlert) }
        }
    }
}

@Composable
private fun Header(
    teamName: String, shift: ShiftState, onInvite: () -> Unit, onNewGroup: () -> Unit, options: List<MenuItem>,
) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                teamName,
                Modifier.semantics { heading() },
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
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            AddMenu(onInvite, onNewGroup)
            // Its 48dp reach 12dp into the page margin.
            Box(Modifier.width(36.dp).wrapContentWidth(Alignment.End, unbounded = true)) {
                OptionsMenu("Team options", options)
            }
        }
    }
}

@Composable
private fun AddMenu(onInvite: () -> Unit, onNewGroup: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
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
                Menu(
                    200.dp,
                    listOf(
                        Triple("New group", Ink.Background, onNewGroup), Triple("Invite crew", Ink.Background, onInvite),
                    ),
                ) { menuOpen = false }
            }
        }
    }
}

@Composable
private fun ShiftSwitch(shift: ShiftState, onShift: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 66.dp).clip(RoundedCornerShape(16.dp)).background(Ink.Panel)
            .toggleable(shift.on, role = Role.Switch, onValueChange = onShift).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(if (shift.on) "On shift" else "Off shift", style = heading(22.sp))
            val hint = when {
                !shift.on -> "No voice or messages"
                shift.outOfRange -> "Waiting for crew Wi-Fi"
                else -> "Voice and chat are on"
            }
            Text(hint, style = body(15.sp, Ink.Dim))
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
private fun InCallLine(count: Int, colour: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_phone_fill), null, Modifier.size(15.dp), colour)
        Text("$count in call", style = body(15.sp, colour, FontWeight.SemiBold))
    }
}

@Composable
private fun UnreadCount(count: Int) = Box(
    Modifier.heightIn(min = 22.dp).widthIn(min = 22.dp).background(Ink.Text, CircleShape).padding(horizontal = 7.dp)
        .semantics { contentDescription = if (count == 1) "1 new message" else "$count new messages" },
    Alignment.Center,
) { Text(if (count > 99) "99+" else "$count", style = heading(15.sp, Ink.Background)) }

/** On one line. [crew] is given for groups, to name the sender. */
@Composable
private fun LastMessage(message: Message?, me: String, crew: List<Member>?, unread: Boolean) {
    val sender = when {
        message == null -> null
        message.sender == me -> "You"
        crew != null -> crew.find { it.id == message.sender }?.name ?: "Someone"
        else -> null
    }
    val text = message?.text?.trim()?.replace(Regex("\\s+"), " ") ?: "No messages yet"
    Text(
        if (sender == null) text else "$sender: $text", maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = if (unread) body(15.sp, Ink.Unread, FontWeight.SemiBold) else body(15.sp, Ink.Dim),
    )
}

@Composable
private fun ListRow(
    icon: @Composable () -> Unit, name: String, unread: Int?, onClick: () -> Unit, status: Status? = null,
    onJoin: (() -> Unit)? = null, line: @Composable () -> Unit,
) {
    Column(Modifier.clickable(role = Role.Button, onClick = onClick)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            icon()
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RowName(name, Modifier.weight(1f).alignByBaseline())
                    if (status != null) StatusText(status, Modifier.alignByBaseline())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { line() }
                    if (unread != null) UnreadCount(unread)
                }
            }
            if (onJoin != null) {
                Box(
                    Modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(14.dp)).background(Ink.Text)
                        .clickable(role = Role.Button, onClick = onJoin)
                        .semantics { contentDescription = "Join $name call" }.padding(horizontal = 18.dp),
                    Alignment.Center,
                ) { Text("Join call", style = heading(19.sp, Ink.Background)) }
            }
        }
        Divider()
    }
}
