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

/** Screens 11 and 11b. */
@Composable
fun TeamMembersScreen(
    team: Team, me: String, shift: ShiftState, busy: Boolean, error: String?, onBack: () -> Unit, onInvite: () -> Unit,
    onRemove: (String) -> Unit,
) {
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val person = shift.crew.find { it.id == removing } // Null once they have gone.
    Box(Modifier.fillMaxSize()) {
        MembersScreen(
            team.name, team.owner, "team owner", shift.crew, me, shift.live, busy, error.takeIf { person == null }, onBack,
            "Invite crew", onInvite, onRemove = { removing = it },
        )
        if (person != null) {
            ConfirmSheet(
                "Remove ${person.name}?",
                "They lose the team's chats and calls at once. The team also gets a new token, so the old one can't " +
                    "bring them back.",
                "Remove", busy, error, onConfirm = { onRemove(person.id) }, onCancel = { removing = null },
            )
        }
    }
}

/** Screens 11c, 11d and 11f. */
@Composable
fun EditTeamScreen(
    team: Team, busy: Boolean, error: String?, onBack: () -> Unit, onSave: (name: String, description: String) -> Unit,
    onNewToken: () -> Unit, onDelete: () -> Unit,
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
                    OutlineButton("Delete team", Ink.Warning, Ink.Warning, busy) { deleting = true }
                }
            }
        }
        if (newToken) {
            ConfirmSheet(
                "Get a new team token?", "The old token and QR code stop working. Everyone already in the team stays.",
                "Get new token", busy, error, onConfirm = onNewToken, onCancel = { newToken = false }, danger = false,
            )
        }
        if (deleting) {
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
    team: Team, me: String, crewCount: Int, busy: Boolean, error: String?, onLeave: () -> Unit, onCancel: () -> Unit,
) = ConfirmSheet(
    "Leave ${team.name}?",
    when {
        crewCount == 1 -> "You're the last one in it, so the team and its groups will be deleted."
        team.owner == me -> "You lose its chats and calls. The person who has been here longest becomes the owner."
        else -> "You lose its chats and calls. You can join again with the team token."
    },
    "Leave team", busy, error, onConfirm = onLeave, onCancel = onCancel,
)
