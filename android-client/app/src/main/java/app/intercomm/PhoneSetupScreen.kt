package app.intercomm

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/** What each brand adds on top of Android, which an app can neither check nor change. */
enum class Brand(val title: String, val steps: List<String>) {
    Xiaomi(
        "On Xiaomi, Redmi and POCO phones",
        listOf(
            "Turn on Background autostart.", "Set Battery saver to No restrictions.",
            "Under Other permissions, allow showing on the lock screen and pop-ups in the background.", LOCK_IN_RECENTS,
        ),
    ),
    Vivo(
        "On vivo and iQOO phones",
        listOf(
            "Turn on Autostart.", "Allow high background power use, under Battery.",
            "Under Permissions, allow showing on the lock screen and background pop-ups.", LOCK_IN_RECENTS,
        ),
    ),
    Oppo(
        "On OnePlus, OPPO and realme phones",
        listOf("Under Battery usage, allow background activity and auto launch.", LOCK_IN_RECENTS),
    ),
    Samsung(
        "On Samsung phones",
        listOf(
            "Under Battery, choose Unrestricted.",
            "In the phone's Battery settings, under Background usage limits, add InterComm to the apps that never sleep.",
        ),
    ),
    Other("On this phone", listOf("Under App battery usage, choose Unrestricted."));

    companion object {
        fun of(manufacturer: String): Brand = when (manufacturer.lowercase()) {
            "xiaomi", "redmi", "poco" -> Xiaomi
            "vivo", "iqoo" -> Vivo
            "oneplus", "oppo", "realme" -> Oppo
            "samsung" -> Samsung
            else -> Other
        }
    }
}

private const val LOCK_IN_RECENTS = "Open recent apps and lock InterComm there."

class SetupCheck(val name: String, val allowed: Boolean, val onAllow: () -> Unit)

@Composable
fun PhoneSetup(onBack: () -> Unit) {
    val context = LocalContext.current
    var shown by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { shown++ } // Back from Android's settings.
    // Android stops asking after two refusals, so then open the settings instead.
    val ask = rememberLauncherForActivityResult(RequestPermission()) { if (it) shown++ else openAppSettings(context) }
    PhoneSetupScreen(
        key(shown) { checks(context, ask::launch) }, Brand.of(Build.MANUFACTURER), onBack,
        onSettings = { openAppSettings(context) },
        onDone = {
            Settings(context).phoneSetupDone = true
            onBack()
        },
    )
}

@SuppressLint("InlinedApi")
private fun checks(context: Context, ask: (String) -> Unit): List<SetupCheck> {
    fun allowed(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    val notifications = context.getSystemService(NotificationManager::class.java)
    val name = context.packageName
    return listOf(
        SetupCheck("Microphone", allowed(Manifest.permission.RECORD_AUDIO)) { ask(Manifest.permission.RECORD_AUDIO) },
        SetupCheck("Notifications", notifications.areNotificationsEnabled()) {
            if (Build.VERSION.SDK_INT >= 33 && !allowed(Manifest.permission.POST_NOTIFICATIONS)) {
                ask(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                open(context, Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, name))
            }
        },
        SetupCheck(
            "Run in the background", context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(name),
        ) { askToRunInBackground(context) },
        SetupCheck(
            "Calls over the lock screen", Build.VERSION.SDK_INT < 34 || notifications.canUseFullScreenIntent(),
        ) { open(context, Intent(AndroidSettings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, "package:$name".toUri())) },
    )
}

private fun openAppSettings(context: Context) = open(
    context, Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
)

private fun open(context: Context, page: Intent) {
    runCatching { context.startActivity(page) } // A few phones leave out some of these pages.
}

/** Screen 12. */
@Composable
fun PhoneSetupScreen(
    checks: List<SetupCheck>, brand: Brand, onBack: () -> Unit, onSettings: () -> Unit, onDone: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                .padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 24.dp),
            Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                PageHeader("Phone setup", null, onBack)
                Column { checks.forEach { CheckRow(it) } }
                Column {
                    Text(brand.title, style = heading(26.sp))
                    Text("Names can differ a little on your phone.", style = body(15.sp, Ink.Dim))
                    brand.steps.forEachIndexed { i, step ->
                        Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(12.dp)) {
                            Text("${i + 1}", Modifier.width(18.dp).alignByBaseline(), style = heading(20.sp))
                            Text(step, Modifier.alignByBaseline(), style = body(17.sp))
                        }
                    }
                }
            }
            Column(Modifier.padding(top = 18.dp), Arrangement.spacedBy(14.dp)) {
                OutlineButton("Open settings", Ink.Outline, Ink.Text, onClick = onSettings)
                WideButton("Done", onClick = onDone)
            }
        }
    }
}

@Composable
private fun CheckRow(check: SetupCheck) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            RowName(check.name)
            if (check.allowed) Text("Allowed", style = body(15.sp, Ink.OnShift))
            else Text("Not allowed yet", style = body(15.sp, Ink.Warning))
        }
        if (!check.allowed) {
            val shape = RoundedCornerShape(14.dp)
            Box(
                Modifier.heightIn(min = 46.dp).clip(shape).border(2.dp, Ink.Outline, shape)
                    .clickable(role = Role.Button, onClick = check.onAllow)
                    .semantics { contentDescription = "Allow ${check.name}" }.padding(horizontal = 16.dp),
                Alignment.Center,
            ) { Text("Allow", style = heading(19.sp)) }
        }
    }
    Divider()
}

/** The panel of screens 5j and 5k. */
@Composable
fun HomePanel(title: String, text: String, button: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Ink.Panel, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = heading(22.sp))
            Text(text, style = body(15.sp, Ink.Dim))
        }
        Box(
            Modifier.heightIn(min = 46.dp).dimWhen(!enabled).clip(RoundedCornerShape(14.dp)).background(Ink.Text)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp),
            Alignment.Center,
        ) { Text(button, style = heading(19.sp, Ink.Background)) }
    }
}
