package app.intercomm

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp

private enum class Asking { Manage, MakeOwner, Remove }

/** Screens 11, 11b, 11g and 11h. The owner manages everyone. Co-owners can only remove ordinary members. */
@Composable
fun TeamMembersScreen(
    team: Team, me: String, shift: ShiftState, busy: Boolean, error: String?, onBack: () -> Unit, onInvite: () -> Unit,
    onRole: (crewId: String, role: String, then: () -> Unit) -> Unit, onRemove: (String) -> Unit, onClearError: () -> Unit,
) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by rememberSaveable { mutableStateOf(Asking.Manage) }
    val person = shift.crew.find { it.id == chosen } // Null once they have gone.
    val crew = shift.crew.sortedByDescending { if (it.id == team.owner) 2 else if (it.id in team.coOwners) 1 else 0 }
    fun ask(question: Asking) {
        onClearError()
        asking = question
    }
    val close = {
        onClearError()
        chosen = null
    }
    Box(Modifier.fillMaxSize()) {
        MembersScreen(
            team.name, crew, me, shift.live, busy, error.takeIf { person == null }, onBack, "Invite crew", onInvite,
            role = { if (it == team.owner) "team owner" else if (it in team.coOwners) "co-owner" else null },
            action = {
                when {
                    it == me -> null
                    team.owner == me -> "Manage"
                    me in team.coOwners && !team.managedBy(it) -> "Remove"
                    else -> null
                }
            },
            onAction = {
                ask(if (team.owner == me) Asking.Manage else Asking.Remove)
                chosen = it
            },
        )
        if (person != null) when (asking) {
            Asking.Manage -> Sheet(person.name, "Co-owners can edit the team, get a new token and remove crew.", close) {
                WithError(error) {
                    if (person.id in team.coOwners) {
                        WideButton("Make ordinary member", busy) { onRole(person.id, "member", close) }
                    } else {
                        WideButton("Make co-owner", busy) { onRole(person.id, "co-owner", close) }
                    }
                }
                OutlineButton("Make owner", Ink.Outline, Ink.Text, busy) { ask(Asking.MakeOwner) }
                OutlineButton("Remove from team", Ink.Warning, Ink.Warning, busy) { ask(Asking.Remove) }
                OutlineButton("Cancel", Ink.Outline, Ink.Text, onClick = close)
            }
            Asking.MakeOwner -> ConfirmSheet(
                "Make ${person.name} the owner?",
                "Only the owner can choose co-owners and delete the team. You'll stay as a co-owner.",
                "Make owner", busy, error, onConfirm = { onRole(person.id, "owner", close) }, onCancel = close, danger = false,
            )
            Asking.Remove -> ConfirmSheet(
                "Remove ${person.name}?",
                "They lose the team's chats and calls at once. The team also gets a new token, so the old one can't " +
                    "bring them back.",
                "Remove", busy, error, onConfirm = { onRemove(person.id) }, onCancel = close,
            )
        }
    }
}

/** Screens 11c, 11d and 11f. */
@Composable
fun EditTeamScreen(
    team: Team, busy: Boolean, error: String?, onBack: () -> Unit, onSave: (name: String, description: String) -> Unit,
    onNewToken: () -> Unit,
    /** Null for co-owners, who can't delete it. */
    onDelete: (() -> Unit)?,
) {
    var name by rememberSaveable { mutableStateOf(team.name) }
    var description by rememberSaveable { mutableStateOf(team.description) }
    var newToken by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints {
            Column(
                Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                    .padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 24.dp),
                Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    PageHeader("Edit team", null, onBack)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Label("Team name")
                        InputBox(
                            name, { name = it.take(40) }, "Team name", height = 58.dp,
                            keyboard = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Label("Description")
                        InputBox(
                            description, { description = it.take(200) }, "Description", height = 132.dp, lines = 4,
                            keyboard = KeyboardOptions(KeyboardCapitalization.Sentences),
                        )
                    }
                    WithError(error.takeIf { !newToken && !deleting }) {
                        WideButton("Save", busy) { onSave(name, description) }
                    }
                }
                Column(Modifier.padding(top = 18.dp), Arrangement.spacedBy(18.dp)) {
                    OutlineButton("New team token", Ink.Outline, Ink.Text, busy) { newToken = true }
                    if (onDelete != null) OutlineButton("Delete team", Ink.Warning, Ink.Warning, busy) { deleting = true }
                }
            }
        }
        if (newToken) {
            ConfirmSheet(
                "Get a new team token?", "The old token and QR code stop working. Everyone already in the team stays.",
                "Get new token", busy, error, onConfirm = onNewToken, onCancel = { newToken = false }, danger = false,
            )
        }
        if (deleting && onDelete != null) {
            ConfirmSheet(
                "Delete ${team.name}?",
                "Everyone loses the team, its groups and its messages. This can't be undone.",
                "Delete team", busy, error, onConfirm = onDelete, onCancel = { deleting = false },
            )
        }
    }
}

/** Screen 11e, over the main screen. */
@Composable
fun LeaveTeamSheet(
    team: Team, me: String, crewCount: Int, live: Boolean, busy: Boolean, error: String?, onLeave: () -> Unit,
    onCancel: () -> Unit,
) = ConfirmSheet(
    "Leave ${team.name}?",
    when {
        crewCount == 1 && !live ->
            "You're the last one in it, so the team and its groups will be deleted once this phone reaches the server."
        crewCount == 1 -> "You're the last one in it, so the team and its groups will be deleted."
        team.owner == me && team.coOwners.isNotEmpty() -> "You lose its chats and calls. A co-owner takes over."
        team.owner == me -> "You lose its chats and calls. The person who has been here longest becomes the owner."
        else -> "You lose its chats and calls. You can join again with the team token."
    } + if (live || crewCount == 1) "" else {
        " This phone can't reach the server, so the crew will see you in the team until it can."
    },
    "Leave team", busy, error, onConfirm = onLeave, onCancel = onCancel,
)
