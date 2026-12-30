package app.intercomm

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

/** Screens 1-4 of the design linked in plan.md, plus 2a-2c. Their wording, sizes and colours come from it. */
@Composable
fun SetupScreens(state: SetupState, model: SetupModel) {
    BackHandler(enabled = state.screen != Screen.Phone && state.screen != Screen.Name) { model.back() }
    when (state.screen) {
        Screen.Phone -> FirstPhoneSetup(model::openName)
        Screen.Name -> NameScreen(state, model::setName, model::proceed)
        Screen.Team -> TeamScreen(
            state, model::openCamera, model::setToken, model::join, model::openCreateTeam,
            model::setAddress, model::tryAgain,
        )
        Screen.Scan -> ScanScreen(model::scanned, model::back)
        Screen.CreateTeam -> CreateTeamScreen(state, model::setTeamName, model::setDescription, model::createTeam)
        Screen.Invite -> state.team?.let { InviteScreen(it, state.server, model::openGetApp, model::done) }
        Screen.GetApp -> GetAppScreen(state.server, model::back)
        Screen.Home -> Unit
    }
}

@Composable
fun NameScreen(state: SetupState, onName: (String) -> Unit, onProceed: () -> Unit) {
    Page(top = 168.dp, gap = 20.dp) {
        Title("Your name")
        WithError(state.nameError) {
            InputBox(
                state.name, onName, "Your name", error = state.nameError, height = 64.dp, padding = 18.dp,
                style = body(22.sp), onDone = onProceed,
                keyboard = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            )
        }
        WideButton("Proceed", onClick = onProceed)
    }
}

@Composable
fun TeamScreen(
    state: SetupState, onCamera: (allowed: Boolean) -> Unit, onToken: (String) -> Unit, onJoin: () -> Unit,
    onCreate: () -> Unit, onAddress: (String) -> Unit, onTryAgain: () -> Unit,
) {
    val context = LocalContext.current
    val askCamera = rememberLauncherForActivityResult(RequestPermission(), onCamera)
    Page {
        Title("Join your team")
        WithError(state.cameraError) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = 196.dp).dimWhen(state.busy).clip(RoundedCornerShape(24.dp))
                    .background(Ink.Text).clickable(enabled = !state.busy, role = Role.Button) {
                        val permission = Manifest.permission.CAMERA
                        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) {
                            onCamera(true)
                        } else {
                            askCamera.launch(permission)
                        }
                    },
                Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
            ) {
                Icon(painterResource(R.drawable.ic_scan), null, Modifier.size(80.dp), Ink.Background)
                Text("Scan QR code", style = heading(28.sp, Ink.Background))
            }
        }
        if (state.serverMissing) {
            ServerMissing(state, onAddress, onTryAgain)
        } else {
            WithError(state.tokenError) {
                Label("Or enter the team token")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    InputBox(
                        state.token, onToken, "Team token", Modifier.weight(1f), state.tokenError, onDone = onJoin,
                        keyboard = KeyboardOptions(
                            KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Go,
                        ),
                    )
                    FilledButton("Join", Modifier.heightIn(min = 60.dp), state.busy, 26.dp, onClick = onJoin)
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF343A3F)))
            Box(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).dimWhen(state.busy).clip(RoundedCornerShape(16.dp))
                    .border(2.dp, Ink.Outline, RoundedCornerShape(16.dp))
                    .clickable(enabled = !state.busy, role = Role.Button, onClick = onCreate),
                Alignment.Center,
            ) { Text("Create team", style = heading(24.sp)) }
        }
    }
}

@Composable
private fun ServerMissing(state: SetupState, onAddress: (String) -> Unit, onTryAgain: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Ink.Panel).padding(20.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Can't find the InterComm server", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = heading(26.sp, Ink.Warning),
            )
            Text(
                "Check that you're on the crew Wi-Fi. The QR code also has the address.", style = body(16.sp, Ink.Dim),
            )
        }
        Label("Server address")
        WithError(state.addressError) {
            InputBox(
                state.address, onAddress, "Server address", error = state.addressError, fill = Ink.Background,
                hint = "192.168.0.10:8080", onDone = onTryAgain,
                keyboard = KeyboardOptions(
                    autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go,
                ),
            )
        }
        FilledButton("Try again", Modifier.fillMaxWidth().heightIn(min = 60.dp), state.busy, onClick = onTryAgain)
    }
}

@Composable
fun CreateTeamScreen(
    state: SetupState, onName: (String) -> Unit, onDescription: (String) -> Unit, onCreate: () -> Unit,
) {
    Page {
        Title("Create team")
        WithError(state.teamNameError) {
            Label("Team name", "Required")
            InputBox(
                state.teamName, onName, "Team name", error = state.teamNameError,
                keyboard = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            )
        }
        WithError(null) {
            Label("Description", "Optional")
            InputBox(
                state.description, onDescription, "Description", height = 132.dp, lines = 4,
                keyboard = KeyboardOptions(KeyboardCapitalization.Sentences),
            )
        }
        WithError(state.createError) { WideButton("Create team", state.busy, onClick = onCreate) }
    }
}

@Composable
fun InviteScreen(team: Team, server: String, onGetApp: () -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 40.dp, bottom = 16.dp),
            Arrangement.spacedBy(28.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Title("Invite your crew")
                Text("Scan to join ${team.name}", style = body(18.sp, Ink.Dim))
            }
            QrCode(JoinCode(server, team.token).toString(), "Team QR code", Modifier.align(Alignment.CenterHorizontally).widthIn(max = 300.dp))
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                Text("Or enter this team token", style = body(18.sp, Ink.Dim))
                Text(
                    team.token, textAlign = TextAlign.Center, style = heading(44.sp).copy(letterSpacing = 0.04.em),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            OutlineButton("They need the app", Ink.Outline, Ink.Text, onClick = onGetApp)
            WideButton("Done", onClick = onDone)
        }
    }
}

/** Screen 4b: for a phone that doesn't have InterComm yet. */
@Composable
fun GetAppScreen(server: String, onDone: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 40.dp, bottom = 16.dp),
            Arrangement.spacedBy(28.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Title("Get the app")
                Text("Scan with the phone's camera to download InterComm", style = body(18.sp, Ink.Dim))
            }
            QrCode("http://$server", "Download QR code", Modifier.align(Alignment.CenterHorizontally).widthIn(max = 300.dp))
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Or open this in its browser", style = body(18.sp, Ink.Dim))
                Text(server, style = heading(32.sp))
                Text(
                    "Join the crew Wi-Fi first, and turn off mobile data.", Modifier.padding(top = 10.dp),
                    textAlign = TextAlign.Center, style = body(16.sp, Ink.Dim),
                )
            }
        }
        WideButton("Done", onClick = onDone)
    }
}

@Composable
private fun QrCode(text: String, label: String, modifier: Modifier) {
    val qr = remember(text) { qrCode(text) }
    Canvas(
        modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)).background(Color.White)
            .semantics { contentDescription = label },
    ) {
        val margin = 2
        val step = size.width / (qr.width + 2 * margin)
        // Edges land on whole pixels, so there are no faint lines between squares.
        fun edge(i: Int) = kotlin.math.round((i + margin) * step)
        for (y in 0 until qr.height) for (x in 0 until qr.width) {
            if (qr[x, y]) {
                drawRect(
                    Ink.Background, Offset(edge(x), edge(y)), Size(edge(x + 1) - edge(x), edge(y + 1) - edge(y)),
                )
            }
        }
    }
}

@Composable
private fun Page(top: Dp = 40.dp, gap: Dp = 28.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 24.dp, top = top, end = 24.dp, bottom = 32.dp),
        Arrangement.spacedBy(gap), content = content,
    )
}

@Composable
private fun Title(text: String) = Text(text, Modifier.semantics { heading() }, style = heading(40.sp))

@Composable
fun Label(text: String, note: String? = null) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(text, Modifier.alignByBaseline(), style = body(18.sp, weight = FontWeight.SemiBold))
        if (note != null) Text(note, Modifier.alignByBaseline(), style = body(15.sp, Ink.Dim))
    }
}

/** The pattern of screen 2c: one line under the thing that is wrong. */
@Composable
fun WithError(error: String?, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        content()
        if (error != null) {
            Text(error, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = body(16.sp, Ink.Warning))
        }
    }
}

@Composable
fun InputBox(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, error: String? = null,
    height: Dp = 60.dp, padding: Dp = 16.dp, style: TextStyle = body(20.sp), fill: Color = Ink.Panel,
    hint: String = "", lines: Int = 1, keyboard: KeyboardOptions = KeyboardOptions.Default, onDone: (() -> Unit)? = null,
) {
    BasicTextField(
        value = value, onValueChange = onChange,
        modifier = modifier.fillMaxWidth().semantics {
            contentDescription = label
            if (error != null) error(error)
        },
        textStyle = style, singleLine = lines == 1, maxLines = lines, cursorBrush = SolidColor(Ink.Text),
        keyboardOptions = keyboard,
        keyboardActions = if (onDone == null) KeyboardActions.Default else KeyboardActions { onDone() },
        decorationBox = { text ->
            val shape = RoundedCornerShape(16.dp)
            Box(
                Modifier.heightIn(min = height).background(fill, shape)
                    .border(2.dp, if (error == null) Ink.Outline else Ink.Warning, shape)
                    .padding(horizontal = padding, vertical = if (lines > 1) 14.dp else 0.dp),
                if (lines > 1) Alignment.TopStart else Alignment.CenterStart,
            ) {
                if (value.isEmpty() && hint.isNotEmpty()) Text(hint, style = style.copy(color = Ink.Outline))
                text()
            }
        },
    )
}

@Composable
fun WideButton(
    text: String, busy: Boolean = false, fill: Color = Ink.Text, colour: Color = Ink.Background, onClick: () -> Unit,
) = FilledButton(
    text, Modifier.fillMaxWidth().heightIn(min = 64.dp), busy, size = 24, fill = fill, colour = colour, onClick = onClick,
)

@Composable
private fun FilledButton(
    text: String, modifier: Modifier, busy: Boolean, padding: Dp = 16.dp, size: Int = 22, fill: Color = Ink.Text,
    colour: Color = Ink.Background, onClick: () -> Unit,
) {
    Box(
        modifier.dimWhen(busy).clip(RoundedCornerShape(16.dp)).background(fill)
            .clickable(enabled = !busy, role = Role.Button, onClick = onClick).padding(horizontal = padding),
        Alignment.Center,
    ) { Text(text, style = heading(size.sp, colour)) }
}

fun Modifier.dimWhen(busy: Boolean) = if (busy) alpha(0.5f) else this
