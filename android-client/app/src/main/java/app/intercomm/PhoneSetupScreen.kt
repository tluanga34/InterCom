package app.intercomm

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.telephony.TelephonyManager
import android.widget.Toast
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
import kotlinx.coroutines.delay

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
            "Search the phone's settings for Autostart and turn it on for InterComm.",
            "Search for background power and allow high use.",
            "If listed, allow showing on the lock screen and background pop-ups.", LOCK_IN_RECENTS,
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

class SetupCheck(
    val name: String, val allowed: Boolean, val good: String = "Allowed", val bad: String = "Not allowed yet",
    val action: String = "Allow", val optional: Boolean = false, val onAllow: () -> Unit,
)

/** The optional checks that aren't done. While there are any, the main screen reminds them. */
fun phoneSetupLeft(context: Context) = checks(context, {}, {}).filter { it.optional && !it.allowed }.map { it.name }

/** From the main screen or its menu. */
@Composable
fun PhoneSetup(onBack: () -> Unit, onTest: () -> Unit) = PhoneSetup(onBack, first = false, onTest, onDone = onBack)

/** Before anything else on a new phone. */
@Composable
fun FirstPhoneSetup(onDone: () -> Unit) = PhoneSetup(onBack = {}, first = true, onTest = {}, onDone)

@Composable
private fun PhoneSetup(onBack: () -> Unit, first: Boolean, onTest: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var shown by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { shown++ } // Back from Android's settings.
    LaunchedEffect(Unit) {
        while (true) { // Wi-Fi takes a moment to connect.
            delay(1_000)
            shown++
        }
    }
    // Android stops asking after two refusals, so then open the settings instead.
    val askMicrophone = rememberLauncherForActivityResult(RequestPermission()) {
        if (it) {
            shown++
        } else { // Only system apps may open the microphone's own page.
            Toast.makeText(context, "Tap Permissions, then Microphone", Toast.LENGTH_LONG).show()
            openAppSettings(context)
        }
    }
    val askNotifications = rememberLauncherForActivityResult(RequestPermission()) {
        if (it) shown++ else openNotificationSettings(context)
    }
    val checks = key(shown) { checks(context, askMicrophone::launch, askNotifications::launch) }
    PhoneSetupScreen(
        checks, Brand.of(Build.MANUFACTURER), onBack,
        onSettings = {
            // On vivo these aren't on the app's own page, so people search for them.
            if (Brand.of(Build.MANUFACTURER) == Brand.Vivo) open(context, Intent(AndroidSettings.ACTION_SETTINGS))
            else openAppSettings(context)
        },
        onDone = {
            Settings(context).phoneSetupDone = true
            onDone()
        },
        first = first, onTest = onTest,
    )
}

@SuppressLint("InlinedApi")
private fun checks(
    context: Context, askMicrophone: (String) -> Unit, askNotifications: (String) -> Unit,
): List<SetupCheck> {
    fun allowed(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    val notifications = context.getSystemService(NotificationManager::class.java)
    val name = context.packageName
    return listOf(
        SetupCheck("Connect to Wi-Fi", onWifi(context), "Connected", "Not connected", "Connect") {
            open(context, Intent(AndroidSettings.ACTION_WIFI_SETTINGS))
        },
        SetupCheck("Turn off mobile data", !mobileDataOn(context), "Off", "Still on", "Turn off", optional = true) {
            open(context, Intent(AndroidSettings.ACTION_NETWORK_OPERATOR_SETTINGS), Intent(AndroidSettings.ACTION_WIRELESS_SETTINGS))
        },
        SetupCheck("Microphone", allowed(Manifest.permission.RECORD_AUDIO)) {
            askMicrophone(Manifest.permission.RECORD_AUDIO)
        },
        SetupCheck("Notifications", notifications.areNotificationsEnabled()) {
            if (Build.VERSION.SDK_INT >= 33 && !allowed(Manifest.permission.POST_NOTIFICATIONS)) {
                askNotifications(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                openNotificationSettings(context)
            }
        },
        SetupCheck(
            "Run in the background", context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(name),
            optional = true,
        ) { askToRunInBackground(context) },
        SetupCheck(
            "Calls over the lock screen", Build.VERSION.SDK_INT < 34 || notifications.canUseFullScreenIntent(),
            optional = true,
        ) { open(context, Intent(AndroidSettings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, "package:$name".toUri())) },
    )
}

@Suppress("DEPRECATION") // Its replacement only tells about changes.
private fun onWifi(context: Context): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    return manager.allNetworks.any {
        manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }
}

/** Without a SIM card the switch can still be on, but does nothing. */
@Suppress("DEPRECATION")
private fun mobileDataOn(context: Context): Boolean {
    val phone = context.getSystemService(TelephonyManager::class.java) ?: return false
    if ((0 until phone.phoneCount).all { phone.getSimState(it) == TelephonyManager.SIM_STATE_ABSENT }) return false
    return try {
        phone.isDataEnabled
    } catch (_: SecurityException) { // Some phones may refuse to say.
        false
    }
}

private fun openAppSettings(context: Context) = open(
    context, Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()),
)

private fun openNotificationSettings(context: Context) = open(
    context,
    Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName),
)

/** Opens the first of [pages] that this phone has. A few phones leave some out. */
private fun open(context: Context, vararg pages: Intent) {
    pages.any { runCatching { context.startActivity(it) }.isSuccess }
}

/** Screen 12, and screens 0 and 0b the [first] time. */
@Composable
fun PhoneSetupScreen(
    checks: List<SetupCheck>, brand: Brand, onBack: () -> Unit, onSettings: () -> Unit, onDone: () -> Unit,
    first: Boolean = false, onTest: () -> Unit = {},
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                .padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 24.dp),
            Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                if (first) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        PageTitle("Set up your phone", 36.sp)
                        Text("So calls reach you, even when it's locked.", style = body(16.sp, Ink.Dim))
                    }
                } else {
                    PageHeader("Phone setup", null, onBack)
                }
                Column { checks.forEach { CheckRow(it, first) } }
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
                if (first) {
                    WideButton("Continue", busy = !checks.all { it.allowed || it.optional }, onClick = onDone)
                } else {
                    OutlineButton("Test a call", Ink.Outline, Ink.Text, onClick = onTest)
                    WideButton("Done", onClick = onDone)
                }
            }
        }
    }
}

@Composable
private fun CheckRow(check: SetupCheck, first: Boolean) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            RowName(check.name)
            if (check.allowed) Text(check.good, style = body(15.sp, Ink.OnShift))
            else if (first && check.optional) Text("${check.bad}, optional", style = body(15.sp, Ink.Dim))
            else Text(check.bad, style = body(15.sp, Ink.Warning))
        }
        if (!check.allowed) {
            val shape = RoundedCornerShape(14.dp)
            Box(
                Modifier.heightIn(min = 46.dp).clip(shape).border(2.dp, Ink.Outline, shape)
                    .clickable(role = Role.Button, onClick = check.onAllow)
                    .semantics { contentDescription = if (check.action == "Allow") "Allow ${check.name}" else check.name }.padding(horizontal = 16.dp),
                Alignment.Center,
            ) { Text(check.action, style = heading(19.sp)) }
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
