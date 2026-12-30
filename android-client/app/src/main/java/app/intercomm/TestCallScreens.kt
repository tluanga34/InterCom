package app.intercomm

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Date
import kotlinx.coroutines.delay

private val STEPS = listOf(
    "Choose when it should ring.", "Lock the phone and leave it alone.", "When it rings, tap It works.",
)

/** Screen 12b, with the last test's result. */
@Composable
fun TestCallPage(ready: Boolean, onBack: () -> Unit) {
    val settings = Settings(LocalContext.current)
    LaunchedEffect(Unit) { TestCalls.load(settings) }
    val test by TestCalls.last.collectAsState()
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    TestCallScreen(test, now, ready, onBack, { TestCalls.start(settings, it) }, { TestCalls.cancel(settings) })
}

/** Screens 12b and 12d-12f. */
@Composable
fun TestCallScreen(
    test: TestCall?, now: Long, ready: Boolean, onBack: () -> Unit, onStart: (seconds: Int) -> Unit, onCancel: () -> Unit,
) {
    val context = LocalContext.current
    fun time(at: Long) = DateFormat.getTimeFormat(context).format(Date(at))
    val result = test?.result(now)
    Column(
        Modifier.fillMaxSize().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 24.dp),
        Arrangement.spacedBy(18.dp),
    ) {
        PageHeader("Test a call", null, onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(18.dp)) {
            Text("Checks that this phone rings while it's locked.", style = body(17.sp, Ink.Dim))
            when (result) {
                null -> Unit
                TestResult.Waiting, TestResult.Ringing ->
                    Result("Lock the phone now", Ink.Text, "It rings at ${time(test.due)}.")
                TestResult.Worked -> Result(
                    "It works", Ink.OnShift,
                    if (test.locked) "Rang at ${time(test.rangAt)} while the phone was locked."
                    else "Rang at ${time(test.rangAt)}, but the phone wasn't locked. Lock it for a real test.",
                )
                TestResult.NotAnswered -> Result(
                    "Did you hear it?", Ink.Warning, "It rang at ${time(test.rangAt)}, but nobody tapped It works.",
                )
                TestResult.DidNotRing -> Result(
                    "It didn't ring", Ink.Warning,
                    "It should have rung at ${time(test.due)}. Go through the steps in Phone setup, then test again.",
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                STEPS.forEachIndexed { i, step ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${i + 1}", Modifier.width(18.dp).alignByBaseline(), style = heading(20.sp))
                        Text(step, Modifier.alignByBaseline(), style = body(17.sp))
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (result == TestResult.Waiting) {
                OutlineButton("Cancel test", Ink.Outline, Ink.Text, onClick = onCancel)
            } else {
                OutlineButton("Ring in 20 seconds", Ink.Outline, Ink.Text, busy = !ready) { onStart(20) }
                OutlineButton("Ring in 30 minutes", Ink.Outline, Ink.Text, busy = !ready) { onStart(30 * 60) }
                Text(
                    if (ready) "The longer test also finds battery settings that stop InterComm after a while."
                    else "Go on shift and connect to the crew Wi-Fi first.",
                    style = body(15.sp, Ink.Dim),
                )
            }
        }
    }
}

@Composable
private fun Result(title: String, colour: Color, text: String) {
    Column(
        Modifier.fillMaxWidth().background(Ink.Panel, RoundedCornerShape(16.dp)).padding(18.dp, 14.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(title, style = heading(24.sp, colour))
        Text(text, style = body(16.sp, Ink.Dim))
    }
}

/** Screen 12c, also over the lock screen. */
@Composable
fun TestRingingScreen(onWorks: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(start = 24.dp, top = 56.dp, end = 24.dp, bottom = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            Arrangement.spacedBy(32.dp), Alignment.CenterHorizontally,
        ) {
            Text("Test call", style = body(20.sp, Ink.Dim))
            Box(Modifier.size(184.dp).background(Ink.Avatar, CircleShape), Alignment.Center) {
                Icon(painterResource(R.drawable.ic_phone), null, Modifier.size(92.dp), Ink.Text)
            }
            Text(
                "This phone rings", Modifier.semantics { heading() },
                style = heading(56.sp).copy(textAlign = TextAlign.Center),
            )
        }
        Column(
            Modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onWorks),
            Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(96.dp).background(AcceptGreen, CircleShape), Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(44.dp), Color.White)
            }
            Text("It works", style = body(20.sp, weight = FontWeight.SemiBold))
        }
    }
}
