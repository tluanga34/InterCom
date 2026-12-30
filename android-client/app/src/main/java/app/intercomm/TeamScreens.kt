package app.intercomm

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed

/** The call screen, or the current page with the call bar and banner above it. */
@Composable
fun TeamScreens(model: TeamModel, team: Team, onInvite: () -> Unit) {
    val context = LocalContext.current
    val state by model.state.collectAsState()
    val call by CallService.state.collectAsState()
    val shift by ShiftService.state.collectAsState()

    fun micAllowed() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        val chat = model.state.value.joining
        if (chat != null && micAllowed()) {
            CallService.join(context, chat)
            ShiftService.dismissNewCall()
            model.joined()
        } else {
            model.notJoined()
        }
    }
    // Only when the app is on screen, or Android refuses to start the microphone.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.joining) {
        if (state.joining != null) lifecycle.withResumed {
            ask.launch(buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT) // For headsets.
            }.toTypedArray())
        }
    }
    LaunchedEffect(call.inCall, call.status) {
        if (!call.inCall && call.status.isNotEmpty()) {
            Toast.makeText(context, call.status, Toast.LENGTH_LONG).show()
            CallService.clearStatus()
        }
    }

    val alert = shift.alerting(model.me)
    if (alert != null) {
        BackHandler {} // Answer or close it.
        AlertScreen(alert, model.me, shift.crew, { model.onAlert(alert.id) }) {
            ShiftService.replyToAlert(alert.id, Alert.SEEN)
        }
        return
    }

    val ring by PrivateCalls.ring.collectAsState()
    val incoming = ring?.takeIf { it.isIncoming && it.chat != call.chat }
    if (incoming != null) {
        BackHandler {} // Accept or decline.
        // Kept, so that it doesn't change while the call is being accepted.
        val detail = remember(incoming.id) { incomingDetail(incoming, model.me, shift, call) }
        IncomingScreen(personName(incoming.chat), detail, null, PrivateCalls::end) { model.join(incoming.chat) }
        return
    }

    val ringingGroup = shift.groups.find { it.chat == shift.ringing && it.chat != call.chat }
    if (ringingGroup != null) {
        BackHandler {} // Accept or decline.
        IncomingGroupScreen(ringingGroup, shift) { model.join(ringingGroup.chat) }
        return
    }

    val testRinging by TestCalls.ringing.collectAsState()
    if (testRinging) {
        TestRingingScreen { TestCalls.worked(Settings(context)) }
        return
    }

    val group = shift.groups.find { it.chat == call.chat }
    val accent = group?.accent ?: Ink.Text
    if (call.inCall && state.callOpen && call.isPrivate) {
        BackHandler { model.openChat(call.chat) }
        PrivateCallScreen(
            personName(call.chat), call, onMinimise = { model.openChat(call.chat) },
            onSpeaker = { CallService.toggleSpeaker(context) }, onMic = CallService::toggleMic,
            onChat = { model.openChat(call.chat) }, onEnd = { CallService.leave(context) },
        )
        return
    }
    if (call.inCall && state.callOpen && group != null) {
        BackHandler { model.openChat(call.chat) }
        GroupCallScreen(
            group, model.me, shift, call, onMinimise = { model.openChat(call.chat) },
            onSpeaker = { CallService.toggleSpeaker(context) }, onMic = CallService::toggleMic,
            onChat = { model.openChat(call.chat) }, onLeave = { CallService.leave(context) },
        )
        return
    }
    Box(Modifier.fillMaxSize()) {
        Column {
            if (call.inCall) InCallBar(CallService.callTitle(call.chat), accent, call, model::openCall, CallService::toggleMic)
            Box(Modifier.weight(1f)) { Pages(model, team, onInvite) }
        }
        val started = shift.calls.find { it.chat == shift.newCall && shift.live }
        val startedIn = shift.groups.find { it.chat == started?.chat }
        if (started != null && startedIn != null) {
            val starter = shift.crew.find { it.id == started.startedBy }?.name ?: "someone"
            CallAlert(startedIn, starter, { model.join(started.chat) }, ShiftService::dismissNewCall)
        }
    }
}

/** Shows the current page of [TeamModel]. */
@Composable
private fun Pages(model: TeamModel, team: Team, onInvite: () -> Unit) {
    val state by model.state.collectAsState()
    val shift by ShiftService.state.collectAsState()
    BackHandler(enabled = state.pages.size > 1) { model.back() }

    val page = state.page
    val groupId = when (page) {
        is Page.Chat -> page.chat.removePrefix("group:").takeIf { page.chat.startsWith("group:") }
        is Page.Members -> page.groupId
        is Page.AddCrew -> page.groupId
        is Page.EditGroup -> page.groupId
        else -> null
    }
    val group = shift.groups.find { it.id == groupId }
    if (groupId != null && group == null) { // Deleted, or this person was removed from it.
        LaunchedEffect(page) { model.home() }
        return
    }
    val others = shift.crew.filter { it.id != model.me }
    key(page) {
        when (page) {
            Page.Home -> {
                val unread by remember { model.unread() }.collectAsState(emptyMap())
                // Null until loaded, so that "No messages yet" doesn't flash up first.
                val last by remember { model.last() }.collectAsState(null)
                var leaving by rememberSaveable { mutableStateOf(false) }
                Home(
                    team, model.me, unread, last, onInvite,
                    onOpen = { model.open(Page.Chat(it)) }, onNewGroup = { model.open(Page.NewGroup()) },
                    onJoin = model::join,
                    options = buildList {
                        add(MenuItem("View members") { model.open(Page.TeamMembers) })
                        if (team.managedBy(model.me)) add(MenuItem("Edit team") { model.open(Page.EditTeam) })
                        add(MenuItem("Phone setup") { model.open(Page.PhoneSetup) })
                        add(MenuItem("Leave team", danger = true) { leaving = true })
                    },
                    onPhoneSetup = { model.open(Page.PhoneSetup) }, onAlert = { model.open(Page.NewAlert()) },
                    onOpenAlert = { model.open(Page.OneAlert(it)) },
                )
                if (leaving) {
                    LeaveTeamSheet(
                        team, model.me, shift.crew.size, shift.live, state.busy, state.error, model::leaveTeam,
                    ) { leaving = false }
                }
            }
            is Page.Chat -> {
                val messages by remember { model.inChat(page.chat) }.collectAsState(null)
                val context = LocalContext.current
                LifecycleStartEffect(page.chat) {
                    MessageNotifier.opened(context, page.chat)
                    onStopOrDispose { MessageNotifier.closed(page.chat) }
                }
                LaunchedEffect(messages?.lastOrNull { it.seq != null }?.seq) { model.markRead(page.chat) }
                val send = { text: String -> model.send(page.chat, text) }
                if (group != null) {
                    GroupChatScreen(
                        group, model.me, shift, messages, state.busy, state.error, onBack = model::back, onSend = send,
                        onMembers = { model.open(Page.Members(group.id)) }, onAdd = { model.open(Page.AddCrew(group.id)) },
                        onEdit = { model.open(Page.EditGroup(group.id)) }, onLeave = { model.leave(group.id) }, onCall = { model.join(group.chat) },
                    )
                } else {
                    val person = others.find { it.chat == page.chat }
                    if (person != null) {
                        PrivateChatScreen(person, model.me, shift, messages, model::back, send) { model.join(person.chat) }
                    }
                }
            }
            is Page.NewGroup -> NewGroupScreen(others, state.busy, state.error, model::back) { name, members ->
                model.createGroup(page.id, name, members)
            }
            is Page.Members -> MembersScreen(
                group!!.name, shift.crew.filter { it.id in group.members }.sortedByDescending { it.id == group.owner },
                model.me, shift.live, state.busy, state.error, model::back, "Add crew", { model.open(Page.AddCrew(group.id)) },
                role = { "group owner".takeIf { _ -> it == group.owner } },
                action = { "Remove".takeIf { _ -> group.owner == model.me && it != model.me } },
                onAction = { model.remove(group.id, it) },
            )
            Page.PhoneSetup -> PhoneSetup(model::back) { model.open(Page.TestCall) }
            Page.TestCall -> TestCallPage(shift.on && shift.live && !shift.outOfRange, model::back)
            is Page.NewAlert -> NewAlertScreen(state.busy, state.error, model::back) { model.sendAlert(page.id, it) }
            is Page.OneAlert -> {
                val alert = shift.alerts.find { it.id == page.id }
                if (alert == null) {
                    LaunchedEffect(Unit) { model.home() } // It has ended.
                } else {
                    AlertStatusScreen(
                        alert, model.me, shift.crew, canEnd = alert.sender == model.me || team.managedBy(model.me),
                        live = shift.live && !shift.outOfRange, model::back, { model.onAlert(alert.id) }, { model.endAlert(alert.id) },
                    )
                }
            }
            Page.TeamMembers -> TeamMembersScreen(
                team, model.me, shift, state.busy, state.error, model::back, onInvite, model::setRole,
                model::removeFromTeam, model::clearError,
            )
            Page.EditTeam -> EditTeamScreen(
                team, state.busy, state.error, model::back, model::editTeam, 
                onDelete = if (team.owner == model.me) model::deleteTeam else null,
                onNewToken = {
                    model.newToken {
                        model.home()
                        onInvite() // Shows the new one.
                    }
                },
            )
            is Page.AddCrew -> AddCrewScreen(
                group!!, others.filter { it.id !in group.members }, state.busy, state.error, model::back,
            ) { model.addCrew(group.id, it) }
            is Page.EditGroup -> EditGroupScreen(
                group!!, state.busy, state.error, model::back, onSave = { model.rename(group.id, it) },
                onDelete = { model.delete(group.id) },
            )
        }
    }
}
