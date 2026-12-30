package app.intercomm

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Screen 7. */
@Composable
fun NewGroupScreen(
    crew: List<Member>, busy: Boolean, error: String?, onBack: () -> Unit, onCreate: (String, Set<String>) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val button = if (picked.isEmpty()) "Create group" else "Create group of ${picked.size + 1}"
    GroupPage("New group", null, onBack, button, busy, error, { onCreate(name, picked) }) {
        item {
            Column(Modifier.padding(bottom = 18.dp), Arrangement.spacedBy(8.dp)) {
                Label("Group name", "Required")
                GroupNameBox(name) { name = it }
            }
        }
        item {
            Column(Modifier.padding(bottom = 6.dp)) {
                Label("Add crew")
                Text("You're included automatically", style = body(15.sp, Ink.Dim))
            }
        }
        items(crew, key = { it.id }) { person ->
            PickRow(person, person.id in picked) { picked = if (it) picked + person.id else picked - person.id }
        }
    }
}

/** Screen 6e. */
@Composable
fun AddCrewScreen(
    group: Group, crew: List<Member>, busy: Boolean, error: String?, onBack: () -> Unit, onAdd: (Set<String>) -> Unit,
) {
    var picked by rememberSaveable { mutableStateOf(emptySet<String>()) }
    GroupPage(
        "Add crew", group.name, onBack, if (picked.isEmpty()) "Add" else "Add ${picked.size}", busy || picked.isEmpty(),
        error, { onAdd(picked) },
    ) {
        if (crew.isEmpty()) item { Text("Everyone in the team is already here", style = body(17.sp, Ink.Dim)) }
        items(crew, key = { it.id }) { person ->
            PickRow(person, person.id in picked) { picked = if (it) picked + person.id else picked - person.id }
        }
    }
}

/** Screen 6d, and screen 11 for the team. */
@Composable
fun MembersScreen(
    name: String, crew: List<Member>, me: String, live: Boolean, busy: Boolean, error: String?, onBack: () -> Unit,
    button: String, onButton: () -> Unit, role: (id: String) -> String?,
    /** The button on someone's row, such as "Remove". */
    action: (id: String) -> String?, onAction: (id: String) -> Unit,
) = GroupPage("Members", name, onBack, button, busy, error, onButton) {
    items(crew, key = { it.id }) { person ->
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Avatar(person)
                Column(Modifier.weight(1f)) {
                    RowName(person.name)
                    val roles = listOfNotNull("You".takeIf { person.id == me }, role(person.id))
                        .joinToString().replaceFirstChar { it.uppercase() }
                    when {
                        roles.isNotEmpty() -> Text(roles, style = body(15.sp, Ink.Dim))
                        live -> StatusText(person.status)
                    }
                }
                val label = action(person.id)
                if (label != null) {
                    val shape = RoundedCornerShape(14.dp)
                    Box(
                        Modifier.heightIn(min = 46.dp).dimWhen(busy).clip(shape).border(2.dp, Ink.Outline, shape)
                            .clickable(enabled = !busy, role = Role.Button) { onAction(person.id) }
                            .semantics { contentDescription = "$label ${person.name}" }.padding(horizontal = 16.dp),
                        Alignment.Center,
                    ) { Text(label, style = heading(19.sp)) }
                }
            }
            Divider()
        }
    }
}

/** Screen 6f. */
@Composable
fun EditGroupScreen(
    group: Group, busy: Boolean, error: String?, onBack: () -> Unit, onSave: (String) -> Unit, onDelete: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(group.name) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 24.dp),
            Arrangement.spacedBy(18.dp),
        ) {
            PageHeader("Edit group", null, onBack)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("Group name")
                GroupNameBox(name) { name = it }
            }
            WithError(error.takeIf { !deleting }) { WideButton("Save", busy) { onSave(name) } }
            Spacer(Modifier.weight(1f))
            OutlineButton("Delete group", Ink.Warning, Ink.Warning, busy) { deleting = true }
        }
        if (deleting) {
            ConfirmSheet(
                "Delete ${group.name}?", "Everyone loses the group and its messages. This can't be undone.",
                "Delete group", busy, error, onConfirm = onDelete, onCancel = { deleting = false },
            )
        }
    }
}

/** Screen 6g, also used for the team. */
@Composable
fun ConfirmSheet(
    title: String, text: String, action: String, busy: Boolean, error: String?, onConfirm: () -> Unit, onCancel: () -> Unit,
    danger: Boolean = true,
) = Sheet(title, text, onCancel) {
    WithError(error) {
        if (danger) WideButton(action, busy, Ink.Red, Color.White, onConfirm)
        else WideButton(action, busy, onClick = onConfirm)
    }
    OutlineButton("Cancel", Ink.Outline, Ink.Text, onClick = onCancel)
}

/** A question over the page, with [buttons] under it. Touching the page behind it cancels. */
@Composable
fun Sheet(title: String, text: String, onCancel: () -> Unit, buttons: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onCancel)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onCancel),
        Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().background(Ink.Panel, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .padding(start = 24.dp, top = 28.dp, end = 24.dp, bottom = 32.dp),
            Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(6.dp)) {
                PageTitle(title, 30.sp, lines = 2)
                Text(text, style = body(17.sp, Ink.Dim))
            }
            buttons()
        }
    }
}

@Composable
private fun GroupPage(
    title: String, subtitle: String?, onBack: () -> Unit, button: String, busy: Boolean, error: String?,
    onButton: () -> Unit, content: LazyListScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 24.dp),
        Arrangement.spacedBy(18.dp),
    ) {
        PageHeader(title, subtitle, onBack)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), content = content)
        WithError(error) { WideButton(button, busy, onClick = onButton) }
    }
}

@Composable
fun PageHeader(title: String, subtitle: String?, onBack: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        BackButton(onBack)
        Column {
            PageTitle(title, 36.sp)
            if (subtitle != null) Text(subtitle, style = body(15.sp, Ink.Dim))
        }
    }
}

@Composable
private fun GroupNameBox(name: String, onChange: (String) -> Unit) = InputBox(
    name, { onChange(it.take(30)) }, "Group name", height = 58.dp,
    keyboard = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done),
)

@Composable
private fun PickRow(person: Member, picked: Boolean, onPick: (Boolean) -> Unit) {
    Column(Modifier.toggleable(picked, role = Role.Checkbox, onValueChange = onPick)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 55.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).background(Color(0xFF343A3F), CircleShape).clearAndSetSemantics {}, Alignment.Center,
            ) { Text(initial(person.name), style = heading(20.sp)) }
            RowName(person.name, Modifier.weight(1f))
            val shape = RoundedCornerShape(4.dp)
            Box(
                Modifier.size(26.dp).background(if (picked) Ink.Text else Color.Transparent, shape)
                    .border(2.dp, if (picked) Ink.Text else Ink.Outline, shape),
                Alignment.Center,
            ) { if (picked) Icon(painterResource(R.drawable.ic_check), null, tint = Ink.Background) }
        }
        Divider()
    }
}

// Small parts shared by the main, chat and group screens.

@Composable
fun PageTitle(text: String, size: TextUnit, lines: Int = 1) = Text(
    text, Modifier.semantics { heading() }, maxLines = lines, overflow = TextOverflow.Ellipsis,
    style = heading(size).copy(lineHeight = 1.05.em),
)

@Composable
fun RowName(name: String, modifier: Modifier = Modifier) = Text(
    name, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis, style = heading(22.sp).copy(lineHeight = 1.15.em),
)

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.Control))

@Composable
fun StatusText(status: Status, modifier: Modifier = Modifier) = Text(status.label, modifier, style = body(15.sp, status.colour))

@Composable
fun BackButton(onBack: () -> Unit) = Box(
    // Takes 34dp of width, as it sits 10dp into the page margin.
    Modifier.width(34.dp).wrapContentWidth(Alignment.End, unbounded = true).size(44.dp, 48.dp).clip(CircleShape)
        .clickable(role = Role.Button, onClick = onBack),
    Alignment.Center,
) { Icon(painterResource(R.drawable.ic_back), "Back", tint = Ink.Text) }

@Composable
fun Avatar(person: Member) {
    val circle = Color(0xFF343A3F)
    Box(
        Modifier.size(48.dp).border(2.dp, circle, CircleShape)
            .background(if (person.status == Status.On) circle else Color.Transparent, CircleShape)
            .clearAndSetSemantics {},
        Alignment.Center,
    ) { Text(initial(person.name), style = heading(22.sp)) }
}

@Composable
fun GroupIcon(group: Group) = Box(
    Modifier.size(48.dp).background(group.accent, RoundedCornerShape(12.dp)),
    Alignment.Center,
) { Icon(painterResource(R.drawable.ic_group), null, tint = Ink.Background) }

@Composable
fun OutlineButton(text: String, border: Color, colour: Color, busy: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).dimWhen(busy).clip(shape).border(2.dp, border, shape)
            .clickable(enabled = !busy, role = Role.Button, onClick = onClick),
        Alignment.Center,
    ) { Text(text, style = heading(24.sp, colour)) }
}

/** Each item is its text, colour and action. */
@Composable
fun Menu(width: Dp, items: List<Triple<String, Color, () -> Unit>>, onClose: () -> Unit) {
    Column(Modifier.width(width).clip(RoundedCornerShape(16.dp)).background(Ink.Text)) {
        items.forEachIndexed { i, (text, colour, onClick) ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFCFCDC8)))
            Box(
                Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(role = Role.Button) {
                    onClose()
                    onClick()
                }.padding(horizontal = 18.dp),
                Alignment.CenterStart,
            ) { Text(text, style = body(18.sp, colour, androidx.compose.ui.text.font.FontWeight.SemiBold)) }
        }
    }
}

fun initial(name: String) = if (name.isEmpty()) "" else String(Character.toChars(name.codePointAt(0))).uppercase()
