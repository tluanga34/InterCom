package app.intercomm

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import java.util.Date

/** Screens 6 and 6c. */
@Composable
fun GroupChatScreen(
    group: Group, me: String, shift: ShiftState, messages: List<Message>?, busy: Boolean, error: String?,
    onBack: () -> Unit, onSend: (String) -> Unit, onMembers: () -> Unit, onAdd: () -> Unit, onEdit: () -> Unit,
    onLeave: () -> Unit, onCall: () -> Unit,
) {
    var leaving by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        ChatPage(
            header = {
                ChatHeader(onBack, { GroupIcon(group) }, group.name, { Text(membersLine(group, shift), style = body(15.sp, Ink.Dim)) }) {
                    OptionsMenu("Group options", buildList {
                        add(MenuItem("View members", onClick = onMembers))
                        add(MenuItem("Add crew", onClick = onAdd))
                        if (group.owner == me) add(MenuItem("Edit group", onClick = onEdit))
                        add(MenuItem("Leave group", danger = true) { leaving = true })
                    })
                }
            },
            name = group.name, me = me, shift = shift, messages = messages, onSend = onSend,
            underHeader = {
                val call = shift.calls.find { it.chat == group.chat && shift.live }
                val myCall by CallService.state.collectAsState()
                when {
                    myCall.inCall && myCall.chat == group.chat -> Unit // The bar at the top shows it.
                    call != null -> CallInProgress(call, shift.crew, onCall)
                    else -> CallButton("Call group", enabled = shift.live && shift.on, onCall)
                }
            },
        )
        if (leaving) {
            ConfirmSheet(
                "Leave ${group.name}?",
                if (group.members.size == 1) "You're the last one in it, so the group will be deleted."
                else "You won't get its messages or calls. Someone in the group can add you back.",
                "Leave group", busy, error, onConfirm = onLeave, onCancel = { leaving = false },
            )
        }
    }
}

private fun membersLine(group: Group, shift: ShiftState): String {
    val count = group.members.size
    val members = if (count == 1) "1 member" else "$count members"
    if (!shift.live) return members
    val on = shift.crew.count { it.id in group.members && it.status == Status.On }
    return if (on == count) "$members, all on shift" else "$members, $on on shift"
}

/** Screen 6b. */
@Composable
fun PrivateChatScreen(
    person: Member, me: String, shift: ShiftState, messages: List<Message>?, onBack: () -> Unit, onSend: (String) -> Unit,
    onCall: () -> Unit,
) = ChatPage(
    header = {
        ChatHeader(onBack, { Avatar(person) }, person.name, {
            Text(
                buildAnnotatedString {
                    append("Private chat")
                    if (shift.live) {
                        append(", ")
                        withStyle(SpanStyle(person.status.colour)) { append(person.status.label.lowercase()) }
                    }
                },
                style = body(15.sp, Ink.Dim),
            )
        })
    },
    name = person.name, me = me, shift = shift, messages = messages, onSend = onSend,
    underHeader = {
        val myCall by CallService.state.collectAsState()
        if (!myCall.inCall || myCall.chat != person.chat) {
            CallButton("Call ${person.name}", enabled = shift.live && shift.on && person.status == Status.On, onCall)
        }
    },
)

@Composable
private fun ChatPage(
    header: @Composable () -> Unit, name: String, me: String, shift: ShiftState, messages: List<Message>?,
    onSend: (String) -> Unit, underHeader: @Composable () -> Unit = {},
) {
    Column(
        Modifier.fillMaxSize().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 24.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        header()
        underHeader()
        val list = rememberLazyListState()
        val newestFirst = messages.orEmpty().asReversed()
        LaunchedEffect(newestFirst.firstOrNull()?.id) { list.scrollToItem(0) }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), list, reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom),
        ) {
            items(newestFirst, key = { it.id }) { message ->
                val sender = shift.crew.find { it.id == message.sender }?.name ?: "Someone"
                val group = shift.groups.find { it.chat == message.chat }
                val delivery = if (message.sender == me) shift.marks.status(message, me, group) else ""
                MessageBubble(message, mine = message.sender == me, sender, shift, delivery)
            }
        }
        MessageBox("Message $name", onSend)
    }
}

@Composable
private fun MessageBubble(message: Message, mine: Boolean, sender: String, shift: ShiftState, delivery: String) {
    val side = if (mine) Alignment.End else Alignment.Start
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp), side) {
        val context = LocalContext.current
        val time = remember(message.at) {
            val clock = DateFormat.getTimeFormat(context).format(Date(message.at))
            if (DateUtils.isToday(message.at)) clock else "${DateFormat.format("EEE", message.at)} $clock"
        }
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(Ink.Text, fontWeight = FontWeight.SemiBold)) { append(if (mine) "You" else sender) }
                append(" $time")
            },
            style = body(14.sp, Ink.Dim),
        )
        Text(
            message.text,
            Modifier.widthIn(max = 290.dp)
                .background(if (mine) Ink.Text else Ink.Panel, RoundedCornerShape(14.dp)).padding(14.dp, 10.dp),
            style = body(17.sp, if (mine) Ink.Background else Ink.Text),
        )
        if (mine) {
            val status = when {
                message.seq != null -> delivery
                message.error != null -> "Not sent. ${message.error}"
                shift.live && shift.on -> "Sending"
                shift.on -> "Waiting for Wi-Fi, sends by itself"
                else -> "Sends when you're on shift"
            }
            Text(status, style = body(14.sp, if (message.error == null) Ink.Dim else Ink.Warning))
        }
    }
}

private val QUICK_REPLIES = listOf("On my way", "Done", "Need help")

/** One tap sends it. Hidden while typing. */
@Composable
private fun QuickReplies(onSend: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        QUICK_REPLIES.forEach { reply ->
            val shape = RoundedCornerShape(14.dp)
            Box(
                Modifier.weight(1f).heightIn(min = 46.dp).clip(shape).border(2.dp, Ink.Outline, shape)
                    .clickable(onClickLabel = "Send", role = Role.Button) { onSend(reply) },
                Alignment.Center,
            ) { Text(reply, maxLines = 1, style = body(16.sp, weight = FontWeight.SemiBold)) }
        }
    }
}

@Composable
private fun MessageBox(hint: String, onSend: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    fun send() {
        if (text.isBlank()) return
        onSend(text.trim())
        text = ""
    }
    val shape = RoundedCornerShape(16.dp)
    val style = body(17.sp)
    if (text.isEmpty()) QuickReplies(onSend)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
        BasicTextField(
            value = text, onValueChange = { text = it.take(2000) },
            modifier = Modifier.weight(1f).semantics { contentDescription = hint },
            textStyle = style, maxLines = 4, cursorBrush = SolidColor(Ink.Text),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            decorationBox = { field ->
                Box(
                    Modifier.heightIn(min = 54.dp).background(Ink.Panel, shape).border(2.dp, Ink.Outline, shape)
                        .padding(16.dp, 10.dp),
                    Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) {
                        Text(hint, Modifier.clearAndSetSemantics {}, maxLines = 1, style = style.copy(color = Ink.Outline))
                    }
                    field()
                }
            },
        )
        Box(
            Modifier.size(58.dp, 54.dp).clip(shape).border(2.dp, Ink.Outline, shape)
                .clickable(role = Role.Button, onClick = ::send),
            Alignment.Center,
        ) { Icon(painterResource(R.drawable.ic_send), "Send", tint = Ink.Text) }
    }
}

@Composable
private fun ChatHeader(
    onBack: () -> Unit, icon: @Composable () -> Unit, title: String, line: @Composable () -> Unit,
    menu: @Composable () -> Unit = {},
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        BackButton(onBack)
        // Moves everything after the back button left, as in the design.
        Row(Modifier.weight(1f), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            icon()
            Column(Modifier.weight(1f)) {
                PageTitle(title, 28.sp)
                line()
            }
        }
        menu()
    }
}

class MenuItem(val text: String, val danger: Boolean = false, val onClick: () -> Unit)

@Composable
fun OptionsMenu(label: String, items: List<MenuItem>) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.offset(x = 12.dp)) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { open = !open },
            Alignment.Center,
        ) { Icon(painterResource(R.drawable.ic_more), label, tint = Ink.Text) }
        if (open) {
            val offset = with(LocalDensity.current) { IntOffset(-12.dp.roundToPx(), 54.dp.roundToPx()) }
            Popup(Alignment.TopEnd, offset, { open = false }, PopupProperties(focusable = true)) {
                Menu(216.dp, items.map { Triple(it.text, if (it.danger) Color(0xFFB42318) else Ink.Background, it.onClick) }) {
                    open = false
                }
            }
        }
    }
}
