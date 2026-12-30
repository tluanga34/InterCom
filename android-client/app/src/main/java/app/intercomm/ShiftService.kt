package app.intercomm

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.Network
import android.net.wifi.WifiManager
import android.os.BatteryManager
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
    /** The chat of a group call that is ringing on this phone. */
    val ringing: String? = null,
    /** What this person did about calls that started: "missed" or "declined". */
    val answers: Map<String, String> = emptyMap(),
    /** The team as the server last sent it. */
    val team: Team? = null,
    /** Alerts that are going on, newest first. */
    val alerts: List<Alert> = emptyList(),
    /** What this person answered here, by alert id. */
    val alertReplies: Map<String, String> = emptyMap(),
    val marks: Marks = Marks(),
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
    /** The server has answered on the current connection. */
    private var connected = false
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
            when {
                PrivateCalls.ring.value?.isIncoming == true -> PrivateCalls.end()
                state.value.ringing != null -> declineGroupCall()
                else -> TestCalls.worked(settings) // They have heard it.
            }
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
        val groupRinging = state.map { it.ringing }.distinctUntilChanged()
        lifecycleScope.launch {
            combine(ringing, groupRinging, TestCalls.ringing) { ring, group, test -> ring?.id ?: group ?: "test".takeIf { test } }
                .distinctUntilChanged()
                .collectLatest { if (it != null) ringPhone(this@ShiftService) }
        }
        lifecycleScope.launch {
            groupRinging.collectLatest { chat ->
                val call = state.value.calls.find { it.chat == chat } ?: return@collectLatest
                delay(call.startedAt + GROUP_RING_MS - SystemClock.elapsedRealtime())
                stopGroupRinging(call.chat)
            }
        }
        lifecycleScope.launch {
            // Accepted, or another call came first.
            val current = CallService.state.map { call -> call.chat.takeIf { call.inCall } }.distinctUntilChanged()
            combine(ringing, groupRinging, current, ::Triple).collect { (ring, group, inCallWith) ->
                if (group == null) return@collect
                if (inCallWith == group) dismissNewCall()
                else if (inCallWith != null || ring != null) stopGroupRinging(group)
            }
        }
        lifecycleScope.launch {
            val current = CallService.state.map { call -> call.chat.takeIf { call.inCall } }
            combine(state, current) { shift, inCallWith -> shift.reports(settings.login?.id.orEmpty(), inCallWith) }
                .distinctUntilChanged().collect { report() }
        }
        lifecycleScope.launch {
            TestCalls.ringing.collectLatest { rings ->
                if (!rings) return@collectLatest
                delay(TEST_RING_MS)
                TestCalls.stopRinging()
            }
        }
        val alerting = state.map { it.alerting(settings.login?.id.orEmpty()) }.distinctUntilChanged { a, b -> a?.id == b?.id }
        lifecycleScope.launch {
            alerting.collectLatest { alert ->
                // Only briefly during a call, or the others would hear it all the time.
                val length = if (CallService.state.value.inCall) ALERT_IN_CALL_MS else ALERT_SOUND_MS
                if (alert != null) withTimeoutOrNull(length) { soundAlert(this@ShiftService) }
            }
        }
        lifecycleScope.launch {
            combine(alerting, MessageNotifier.appVisible, ::Pair).collect { (alert, visible) ->
                if (alert == null || visible) notifier.alertHandled()
                else notifier.alert(alert, state.value.crew.find { it.id == alert.sender }?.name ?: "Someone")
            }
        }
        lifecycleScope.launch {
            while (true) { // For the battery level on the server's status page.
                delay(ABOUT_PHONE_MS)
                tellAboutPhone()
            }
        }
        lifecycleScope.launch {
            // While the app is on screen it shows the call itself.
            combine(ringing, groupRinging, MessageNotifier.appVisible, TestCalls.ringing) { ring, chat, visible, test ->
                val group = state.value.groups.find { it.chat == chat }
                when {
                    visible -> notifier.stoppedRinging()
                    ring != null -> notifier.ringing(personName(ring.chat), "Incoming private call")
                    group != null -> notifier.ringing(group.name, "Incoming group call")
                    test -> notifier.ringing("Test call", "Tap Answer if you hear it")
                    else -> notifier.stoppedRinging()
                }
            }.collect {}
        }
        lifecycleScope.launch {
            state.map { it.outOfRange }.distinctUntilChanged().collect {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(it))
            }
        }
    }

    private fun noWifi() = dropped() // Also for a moment at the start.

    /** Counts down to telling this person that they are out of range. */
    private var losing: Job? = null

    /** The connection is gone, often only for a moment. */
    private fun dropped() {
        reported.clear()
        if (losing?.isActive == true || state.value.outOfRange) return
        losing = lifecycleScope.launch {
            delay(GRACE_MS)
            lost()
        }
    }

    private suspend fun stayConnected(network: Network) {
        while (true) {
            connected = false
            val login = settings.login ?: return leaveTeam()
            try {
                val link = CrewLink(settings.server, login).also { link = it }
                PrivateCalls.send = link::send
                link.run(messages.lastSeq(), messages.unsent(), messages.readMarks()) { received(it, login.id) }
            } catch (e: RejectedException) {
                Log.w("InterComm", "The server refused this phone: ${e.code}")
                if (e.code == 401 || e.code == 403) return leaveTeam()
            } catch (_: IOException) {
            } catch (e: JSONException) {
                Log.w("InterComm", "The server sent something unexpected", e)
            }
            dropped()
            if (connected) { // It worked until now, so first try the same address again.
                delay(QUICK_RETRY_MS)
                continue
            }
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
                connected = true
                losing?.cancel()
                mutableState.update { it.copy(live = true, outOfRange = false, crew = crew) }
            }
            "team" -> {
                json.optJSONObject("team")?.let { showTeam(Team.parse(it)) }
                tellAboutPhone()
            }
            "alerts" -> {
                val alerts = Alert.parseAll(json.getJSONArray("alerts"), System.currentTimeMillis())
                val ids = alerts.map { it.id }
                mutableState.update { s -> s.copy(alerts = alerts, alertReplies = s.alertReplies.filterKeys { it in ids }) }
                state.value.unsentReplies(me).forEach { (id, reply) -> send(Alert.reply(id, reply)) }
            }
            "marks" -> showMarks(Marks.parse(json))
            "got" -> showMarks(state.value.marks.withGot(json))
            "read" -> showMarks(state.value.marks.withRead(json))
            "test-ring" -> {
                val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
                TestCalls.rang(settings, json.getString("id"), locked)
            }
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
                val last = messages.lastSeq()
                if (last > 0) send(JSONObject().put("type", "got").put("seq", last))
                list.filter { it.sender != me && it.id !in known }.groupBy { it.chat }.values
                    .forEach { notifier.show(it.last(), state.value.crew, state.value.groups) }
            }
            "refused" -> messages.refuse(json.getString("id"), json.getString("error"))
        }
    }

    private fun showMarks(marks: Marks) {
        settings.marks = marks
        mutableState.update { it.copy(marks = marks) }
    }

    /** For the server's status page. */
    private fun tellAboutPhone() {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) // Only reads the latest.
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        send(
            JSONObject().put("type", "phone").put("version", BuildConfig.VERSION_NAME)
                .put("battery", if (level >= 0 && scale > 0) level * 100 / scale else JSONObject.NULL)
                .put("charging", (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0),
        )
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
                call.optJSONObject("statuses")?.let { all -> all.keys().asSequence().associateWith(all::getString) }.orEmpty(),
            )
        }
        val chats = calls.map { it.chat }.toSet()
        val current = CallService.state.value
        val privateRinging = PrivateCalls.ring.value?.isIncoming == true
        val before = state.value.newCall
        mutableState.update {
            it.withCalls(
                calls, knownCalls, me, current.chat.takeIf { current.inCall }, privateRinging, SystemClock.elapsedRealtime(),
            )
        }
        for (ended in knownCalls.orEmpty() - chats) notifier.callEnded(ended)
        val announced = calls.find { it.chat == state.value.newCall && it.chat != before }
        if (announced != null) notifier.callStarted(announced, state.value.crew, state.value.groups)
        knownCalls = chats
        report()
    }

    /** What the server last heard from this phone about each call. */
    private val reported = mutableMapOf<String, String>()

    /** Tells the server what this phone is doing about each call, for the others' call screens. */
    private fun report() {
        val call = CallService.state.value
        val reports = state.value.reports(settings.login?.id ?: return, call.chat.takeIf { call.inCall })
        reported.keys.retainAll(reports.keys) // The server forgets this when someone joins or the call ends.
        for ((chat, now) in reports) {
            if (reported[chat] == now) continue
            val message = JSONObject().put("type", "group-call").put("chat", chat).put("state", now)
            if (link?.send(message) == true) reported[chat] = now
        }
    }

    private fun stopGroupRinging(chat: String) {
        val now = state.value
        if (now.ringing != chat) return
        mutableState.update { it.stoppedRinging() }
        now.calls.find { it.chat == chat }?.let { notifier.callStarted(it, now.crew, now.groups, silent = true) }
    }

    private fun lost() {
        PrivateCalls.lostConnection()
        mutableState.update { it.stoppedRinging().copy(live = false, outOfRange = true) }
    }

    private fun leaveTeam() {
        if (settings.team == null) return stopSelf() // The app has already handled it.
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
        TestCalls.stopRinging()
        notifier.stoppedRinging()
        notifier.alertHandled()
        CallService.leave(this) // Off shift means no calls.
        mutableState.update {
            it.copy(on = false, live = false, outOfRange = false, calls = emptyList(), newCall = null, ringing = null,
                answers = emptyMap(), alerts = emptyList(), alertReplies = emptyMap(),
            )
        }
    }

    companion object {
        private const val CHANNEL = "shift"
        private const val NOTIFICATION_ID = 2
        private const val RETRY_MS = 2_000L
        private const val QUICK_RETRY_MS = 300L
        /** How long a lost connection stays quiet. */
        private const val GRACE_MS = 10_000L
        private const val ALERT_SOUND_MS = 60_000L
        private const val ALERT_IN_CALL_MS = 3_000L
        private const val ABOUT_PHONE_MS = 5 * 60_000L
        private const val ACTION_DECLINE = "app.intercomm.DECLINE"
        private const val ACTION_END = "app.intercomm.END_SHIFT"

        private val mutableState = MutableStateFlow(ShiftState())
        val state: StateFlow<ShiftState> = mutableState

        /** True once the server no longer knows this phone or its team. */
        private val mutableLostTeam = MutableStateFlow(false)
        val lostTeam: StateFlow<Boolean> = mutableLostTeam

        fun declineGroupCall() = mutableState.update { it.declined() }

        /** Joined, or doesn't want the banner. */
        fun dismissNewCall() = mutableState.update { it.copy(newCall = null, ringing = null) }

        fun reportLostTeam() {
            mutableLostTeam.value = true
        }

        /** This person chose to leave or delete the team, so it's no surprise. */
        var leavingTeam = false

        fun showTeam(team: Team) = mutableState.update { it.copy(team = team) }

        fun teamHandled() {
            mutableLostTeam.value = false
            leavingTeam = false
            mutableState.update { it.copy(team = null, marks = Marks()) }
        }

        /** Returns false if there is no connection to send it on. */
        fun send(message: JSONObject): Boolean = PrivateCalls.send(message)

        /** Closes the alert here at once. The server is told as soon as it can be. */
        fun replyToAlert(id: String, reply: String) {
            mutableState.update { it.copy(alertReplies = it.alertReplies + (id to reply)) }
            send(Alert.reply(id, reply))
        }

        /** As saved last time. */
        fun loadMarks(settings: Settings) =
            mutableState.update { if (it.marks == Marks()) it.copy(marks = settings.marks) else it }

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
