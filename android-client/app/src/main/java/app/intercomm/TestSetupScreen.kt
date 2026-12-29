package app.intercomm

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri

/** Temporary, for the phase 1 voice test only. Opened by holding the team name. Phase 5 removes it. */
@Composable
fun TestSetupScreen(message: String) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    var server by remember { mutableStateOf(settings.server) }
    var name by remember { mutableStateOf(settings.name) }
    var code by remember { mutableStateOf(settings.joinCode) }
    var micDenied by remember { mutableStateOf(false) }

    val askPermissions = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        micDenied = !granted
        if (granted) CallService.join(context)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Voice test", style = heading(40.sp))
        val problem = if (micDenied) "Allow the microphone in Android settings to join." else message
        if (problem.isNotEmpty()) Text(problem, style = body(16.sp, Ink.Warning))
        Field("Your name", name) { name = it.take(40) }
        Field("Server address, like 192.168.0.10:8080", server) { server = it }
        Field("Join code", code) { code = it }
        BigButton("Join call", enabled = server.isNotBlank() && name.isNotBlank() && code.isNotBlank()) {
            settings.server = server.trim().removePrefix("http://").trimEnd('/')
            settings.name = name.trim()
            settings.joinCode = code.trim()
            askPermissions.launch(buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }.toTypedArray())
        }
        BatteryButton()
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), singleLine = true, textStyle = body(20.sp),
        label = { Text(label, style = body(15.sp, Ink.Dim)) }, shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Ink.Text, unfocusedBorderColor = Ink.Outline, cursorColor = Ink.Text,
            focusedContainerColor = Ink.Panel, unfocusedContainerColor = Ink.Panel,
        ),
    )
}

@Composable
private fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick, Modifier.fillMaxWidth().heightIn(min = 64.dp), enabled, RoundedCornerShape(16.dp),
        ButtonDefaults.buttonColors(
            containerColor = Ink.Text, contentColor = Ink.Background,
            disabledContainerColor = Ink.Control, disabledContentColor = Ink.Dim,
        ),
    ) { Text(text, style = heading(24.sp, if (enabled) Ink.Background else Ink.Dim)) }
}

@SuppressLint("BatteryLife") // Staying in a call needs this, and the app isn't on Google Play.
@Composable
private fun BatteryButton() {
    val context = LocalContext.current
    fun exempt() = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    var done by remember { mutableStateOf(exempt()) }
    val ask = rememberLauncherForActivityResult(StartActivityForResult()) { done = exempt() }
    if (!done) {
        BigButton("Allow running in the background") {
            ask.launch(Intent(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()))
        }
    }
}
