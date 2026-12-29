package app.intercomm

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShiftState(
    val on: Boolean = false,
    /** The statuses in [crew] are current. */
    val live: Boolean = false,
    /** On shift, but the last attempt to reach the server failed. */
    val outOfRange: Boolean = false,
    /** Everyone in the team, including this phone. */
    val crew: List<Member> = emptyList(),
)

/**
 * Runs while on shift and keeps the connection to the server. Its type is microphone from the start,
 * because Android won't let calls that arrive later turn the microphone on from the background.
 */
class ShiftService : LifecycleService() {
    private lateinit var wifi: WifiBinder
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var wifiLock: WifiManager.WifiLock
    private lateinit var settings: Settings
    private var link: CrewLink? = null
    private var started = false

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        wifi = WifiBinder(this)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "intercomm:shift")
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 34) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = applicationContext.getSystemService(WifiManager::class.java).createWifiLock(mode, "intercomm:shift")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_END) {
            settings.wantsShift = false
            stopSelf()
        } else {
            begin()
        }
        // Android won't let a restarted service use the microphone, so don't ask for a restart.
        return START_NOT_STICKY
    }

    @SuppressLint("WakelockTimeout") // Held for the whole shift and released in onDestroy.
    private fun begin() {
        if (started) return
        try {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "On shift", NotificationManager.IMPORTANCE_LOW))
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(false), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: Exception) { // Not visible, or the microphone permission is missing.
            Log.w("InterComm", "Android refused to start the shift", e)
            stopSelf()
            return
        }
        started = true
        wakeLock.acquire()
        wifiLock.acquire()
        wifi.start()
        mutableState.update { it.copy(on = true, live = false, outOfRange = false) }
        lifecycleScope.launch {
            // A new Wi-Fi network cancels the old connection.
            wifi.network.collectLatest { network -> if (network == null) noWifi() else stayConnected(network) }
        }
        lifecycleScope.launch {
            state.map { it.outOfRange }.distinctUntilChanged().collect {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(it))
            }
        }
    }

    private suspend fun noWifi() {
        delay(1_000) // Wi-Fi is always missing for a moment at the start.
        lost()
    }

    private suspend fun stayConnected(network: Network) {
        while (true) {
            val login = settings.login ?: return leaveTeam()
            try {
                val link = CrewLink(settings.server, login).also { link = it }
                link.run { crew ->
                    settings.crew = crew
                    mutableState.update { it.copy(live = true, outOfRange = false, crew = crew) }
                }
            } catch (e: RejectedException) {
                Log.w("InterComm", "The server refused this phone: ${e.code}")
                if (e.code == 401 || e.code == 403) return leaveTeam()
            } catch (_: IOException) {
            }
            lost()
            // The server's address may have changed.
            Discovery.find(this, network)?.let { settings.server = it }
            delay(RETRY_MS)
        }
    }

    private fun lost() = mutableState.update { it.copy(live = false, outOfRange = true) }

    private fun leaveTeam() {
        reportLostTeam()
        stopSelf()
    }

    private fun notification(outOfRange: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val end = PendingIntent.getService(this, 0, intent(this, ACTION_END), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_radio)
            .setContentTitle("On shift")
            .setContentText(if (outOfRange) "Out of range, reconnecting" else "Voice and chat are on")
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Go off shift", end)
            .build()
    }

    override fun onDestroy() {
        link?.endShift() // Before the coroutine is cancelled, which would look like walking out of range.
        super.onDestroy()
        if (!started) return
        wifi.stop()
        wifiLock.release()
        wakeLock.release()
        mutableState.update { it.copy(on = false, live = false, outOfRange = false) }
    }

    companion object {
        private const val CHANNEL = "shift"
        private const val NOTIFICATION_ID = 2
        private const val RETRY_MS = 2_000L
        private const val ACTION_END = "app.intercomm.END_SHIFT"

        private val mutableState = MutableStateFlow(ShiftState())
        val state: StateFlow<ShiftState> = mutableState

        /** True once the server no longer knows this phone or its team. */
        private val mutableLostTeam = MutableStateFlow(false)
        val lostTeam: StateFlow<Boolean> = mutableLostTeam

        fun reportLostTeam() {
            mutableLostTeam.value = true
        }

        fun teamHandled() {
            mutableLostTeam.value = false
        }

        /** For when the list comes from elsewhere: saved from last time, or read while off shift. */
        fun show(crew: List<Member>, live: Boolean) = mutableState.update { if (it.on) it else it.copy(crew = crew, live = live) }

        private fun intent(context: Context, action: String? = null) =
            Intent(context, ShiftService::class.java).setAction(action)

        fun start(context: Context) = ContextCompat.startForegroundService(context, intent(context))

        fun end(context: Context) {
            Settings(context).wantsShift = false
            context.stopService(intent(context))
        }
    }
}
