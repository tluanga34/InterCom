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
import android.os.SystemClock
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class ShiftState(
    val on: Boolean = false,
    /** The statuses in [crew] are current. */
    val live: Boolean = false,
    /** On shift, but the last attempt to reach the server failed. */
    val outOfRange: Boolean = false,
    /** Everyone in the team, including this phone. */
    val crew: List<Member> = emptyList(),
    /** The groups this person is in. */
    val groups: List<Group> = emptyList(),
    /** The calls going on in those groups. */
    val calls: List<Call> = emptyList(),
    /** The chat of a call that someone else has just started. */
    val newCall: String? = null,
    /** The team as the server last sent it. */
    val team: Team? = null,
)

/** For a private chat's key. */
fun personName(chat: String) = ShiftService.state.value.crew.find { it.chat == chat }?.name ?: "Someone"

/**
 * Runs while on shift and keeps the connection to the server. Its type is microphone from the start,
 * because Android won't let calls that arrive later turn the microphone on from the background.
 */
class ShiftService : LifecycleService() {
    private lateinit var wifi: WifiBinder
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var wifiLock: WifiManager.WifiLock
    private lateinit var settings: Settings
    private lateinit var notifier: MessageNotifier
    private val messages by lazy { AppDatabase.get(this).messages() }
    private var link: CrewLink? = null
    private var started = false

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        wifi = WifiBinder(this)
        notifier = MessageNotifier(this)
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
        } else if (intent?.action == ACTION_DECLINE) {
            if (PrivateCalls.ring.value?.isIncoming == true) PrivateCalls.end()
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
        val ringing = PrivateCalls.ring.map { ring -> ring?.takeIf { it.isIncoming } }.distinctUntilChanged()
        lifecycleScope.launch { ringing.collectLatest { if (it != null) ringPhone(this@ShiftService) } }
        lifecycleScope.launch {
            // While the app is on screen it shows the call itself.
            combine(ringing, MessageNotifier.appVisible) { ring, visible -> ring.takeIf { !visible } }.collect {
                if (it != null) notifier.ringing(it) else notifier.stoppedRinging()
            }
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
                PrivateCalls.send = link::send
                link.run(messages.lastSeq(), messages.unsent()) { received(it, login.id) }
            } catch (e: RejectedException) {
                Log.w("InterComm", "The server refused this phone: ${e.code}")
                if (e.code == 401 || e.code == 403) return leaveTeam()
            } catch (_: IOException) {
            } catch (e: JSONException) {
                Log.w("InterComm", "The server sent something unexpected", e)
            }
            lost()
            // The server's address may have changed.
            Discovery.find(this, network)?.let { settings.server = it }
            delay(RETRY_MS)
        }
    }

    private suspend fun received(json: JSONObject, me: String) {
        when (json.getString("type")) {
            "crew" -> {
                val crew = Member.parseAll(json.getJSONArray("crew"))
                settings.crew = crew
                mutableState.update { it.copy(live = true, outOfRange = false, crew = crew) }
            }
            "team" -> json.optJSONObject("team")?.let { showTeam(Team.parse(it)) }
            "groups" -> {
                val groups = Group.parseAll(json.getJSONArray("groups"))
                settings.groups = groups
                mutableState.update { it.copy(groups = groups) }
            }
            "calls" -> showCalls(json.getJSONArray("calls"), me)
            "private" -> {
                val inCallWith = CallService.state.value.run { chat.takeIf { inCall } }
                PrivateCalls.received(json, inCallWith, ::personName)?.let(notifier::missed)
            }
            "messages" -> {
                val list = json.getJSONArray("messages").let { all -> List(all.length()) { Message.parse(all.getJSONObject(it)) } }
                val known = messages.alreadyHave(list.map { it.id }).toSet()
                messages.save(list)
                list.filter { it.sender != me && it.id !in known }.groupBy { it.chat }.values
                    .forEach { notifier.show(it.last(), state.value.crew, state.value.groups) }
            }
            "refused" -> messages.refuse(json.getString("id"), json.getString("error"))
        }
    }

    /** The calls when this phone last heard. Null at first, so that calls already going on aren't announced. */
    private var knownCalls: Set<String>? = null

    private fun showCalls(json: JSONArray, me: String) {
        val calls = List(json.length()) { i ->
            val call = json.getJSONObject(i)
            val people = call.getJSONArray("people")
            Call(
                call.getString("chat"), SystemClock.elapsedRealtime() - call.getLong("seconds") * 1000,
                call.getString("startedBy"), List(people.length(), people::getString),
            )
        }
        val chats = calls.map { it.chat }.toSet()
        val started = calls.lastOrNull { call ->
            knownCalls?.contains(call.chat) == false && me !in call.people && call.startedBy != me
        }
        mutableState.update { state ->
            val announced = started?.chat ?: state.newCall
            state.copy(
                calls = calls,
                newCall = announced?.takeIf { chat -> calls.any { it.chat == chat && me !in it.people } },
            )
        }
        for (ended in knownCalls.orEmpty() - chats) notifier.callEnded(ended)
        if (started != null) notifier.callStarted(started, state.value.crew, state.value.groups)
        knownCalls = chats
    }

    private fun lost() {
        PrivateCalls.lostConnection()
        mutableState.update { it.copy(live = false, outOfRange = true) }
    }

    private fun leaveTeam() {
        if (!leavingTeam && !MessageNotifier.appVisible.value) settings.team?.let { notifier.lostTeam(it.name) }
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
        knownCalls.orEmpty().forEach(notifier::callEnded)
        PrivateCalls.endShift()
        notifier.stoppedRinging()
        CallService.leave(this) // Off shift means no calls.
        mutableState.update {
            it.copy(on = false, live = false, outOfRange = false, calls = emptyList(), newCall = null)
        }
    }

    companion object {
        private const val CHANNEL = "shift"
        private const val NOTIFICATION_ID = 2
        private const val RETRY_MS = 2_000L
        private const val ACTION_DECLINE = "app.intercomm.DECLINE"
        private const val ACTION_END = "app.intercomm.END_SHIFT"

        private val mutableState = MutableStateFlow(ShiftState())
        val state: StateFlow<ShiftState> = mutableState

        /** True once the server no longer knows this phone or its team. */
        private val mutableLostTeam = MutableStateFlow(false)
        val lostTeam: StateFlow<Boolean> = mutableLostTeam

        fun dismissNewCall() = mutableState.update { it.copy(newCall = null) }

        fun reportLostTeam() {
            mutableLostTeam.value = true
        }

        /** This person chose to leave or delete the team, so it's no surprise. */
        var leavingTeam = false

        fun showTeam(team: Team) = mutableState.update { it.copy(team = team) }

        fun teamHandled() {
            mutableLostTeam.value = false
            leavingTeam = false
            mutableState.update { it.copy(team = null) }
        }

        /** For when the list comes from elsewhere: saved from last time, or read while off shift. */
        fun show(crew: List<Member>, groups: List<Group>, live: Boolean) =
            mutableState.update { if (it.on) it else it.copy(crew = crew, groups = groups, live = live) }

        /** Straight after this phone changed a group, without waiting for the live connection. */
        fun showGroups(groups: List<Group>) = mutableState.update { it.copy(groups = groups) }

        private fun intent(context: Context, action: String? = null) =
            Intent(context, ShiftService::class.java).setAction(action)

        fun start(context: Context) = ContextCompat.startForegroundService(context, intent(context))

        fun declineCall(context: Context): PendingIntent =
            PendingIntent.getService(context, 0, intent(context, ACTION_DECLINE), PendingIntent.FLAG_IMMUTABLE)

        /** [forNow] still goes on shift by itself in the next team. */
        fun end(context: Context, forNow: Boolean = false) {
            if (!forNow) Settings(context).wantsShift = false
            context.stopService(intent(context))
        }
    }
}
