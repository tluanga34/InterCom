package app.intercomm

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.twilio.audioswitch.AudioDevice
import io.livekit.android.AudioOptions
import io.livekit.android.LiveKit
import io.livekit.android.LiveKitOverrides
import io.livekit.android.audio.AudioSwitchHandler
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.participant.Participant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class Person(val id: String, val name: String, val micOn: Boolean, val talking: Boolean)

data class CallState(
    /** The chat whose call this is. */
    val chat: String = "",
    val inCall: Boolean = false,
    /** A private call that hasn't been answered. */
    val ringing: Boolean = false,
    val connected: Boolean = false,
    /** What is happening while not connected, or why the last call ended. */
    val status: String = "",
    /** [SystemClock.elapsedRealtime] when this phone first connected, or 0. */
    val joinedAt: Long = 0,
    val micOn: Boolean = false,
    /** The microphone is on only until they let go. */
    val holding: Boolean = false,
    val speakerOn: Boolean = false,
    val me: Person? = null,
    val others: List<Person> = emptyList(),
) {
    val isPrivate get() = chat.startsWith("crew:")
}

/** Keeps the call connected with the screen off, until the crew member leaves it. */
class CallService : LifecycleService() {
    private lateinit var wifi: WifiBinder
    private lateinit var log: TestLog
    private lateinit var audio: AudioSwitchHandler
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var earLock: PowerManager.WakeLock
    private lateinit var wifiLock: WifiManager.WifiLock
    private var started = false
    private var connection: Job? = null

    override fun onCreate() {
        super.onCreate()
        wifi = WifiBinder(this)
        log = TestLog(this)
        audio = AudioSwitchHandler(this).apply {
            preferredDeviceList = AUDIO_PRIORITY
            registerAudioDeviceChangeListener { _, selected ->
                mutableState.update { it.copy(speakerOn = selected is AudioDevice.Speakerphone) }
            }
        }
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "intercomm:call")
        earLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "intercomm:ear")
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 34) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = applicationContext.getSystemService(WifiManager::class.java).createWifiLock(mode, "intercomm:call")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_LEAVE -> stopSelf()
            ACTION_TOGGLE_MIC -> toggleMic()
            ACTION_TOGGLE_SPEAKER -> toggleSpeaker()
            else -> intent?.getStringExtra(EXTRA_CHAT)?.let(::begin)
        }
        // Android won't let a restarted service use the microphone, so don't ask for a restart.
        return START_NOT_STICKY
    }

    @SuppressLint("WakelockTimeout") // Held for the whole call and released in onDestroy.
    private fun begin(chat: String) {
        if (started && chat == state.value.chat) return
        val before = mutableState.value
        mutableState.value = CallState(chat = chat, inCall = true, status = "Connecting").let {
            // Group calls start muted.
            if (it.isPrivate) it.copy(micOn = true, ringing = PrivateCalls.ring.value?.isIncoming != true) else it
        }
        try {
            createChannel()
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(mutableState.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: Exception) { // Not visible, or the microphone permission is missing.
            log.add("start_refused", e.toString())
            mutableState.value = if (started) before else CallState(status = "Android refused to start the call. Open the app and try again.")
            if (!started) stopSelf()
            return
        }
        log.add("call_start", "${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE}")
        // Changing calls: leave the old one first.
        val old = connection
        val isPrivate = mutableState.value.isPrivate
        if (before.inCall && before.isPrivate && PrivateCalls.ring.value?.chat == before.chat) PrivateCalls.end()
        connection = lifecycleScope.launch {
            old?.cancelAndJoin()
            // Private calls start at the ear, like a phone call.
            audio.preferredDeviceList = if (isPrivate) AUDIO_PRIORITY - SPEAKER + SPEAKER else AUDIO_PRIORITY
            if (isPrivate) privateCall(chat) else stayConnected(chat)
        }
        if (started) return
        started = true
        wakeLock.acquire()
        wifiLock.acquire()
        wifi.start()
        lifecycleScope.launch {
            while (true) {
                delay(60_000)
                log.add("heartbeat", mutableState.value.run { if (connected) "Connected" else status })
            }
        }
        lifecycleScope.launch {
            state.map { it.isPrivate && it.connected && !it.speakerOn }.distinctUntilChanged().collect(::followEar)
        }
        lifecycleScope.launch {
            state.map { listOf(it.chat, it.ringing, it.connected, it.status, it.micOn) }.distinctUntilChanged().collect {
                if (!mutableState.value.inCall) return@collect
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(mutableState.value))
            }
        }
    }

    /** Turns the screen off at the ear, so that a cheek can't press anything. */
    private fun followEar(atEar: Boolean) {
        if (atEar && !earLock.isHeld) earLock.acquire(EAR_LOCK_MS)
        else if (!atEar && earLock.isHeld) earLock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
    }

    private fun toggleSpeaker() {
        if (!started) return
        val devices = audio.availableAudioDevices
        val speakerOn = audio.selectedAudioDevice is AudioDevice.Speakerphone
        val next = if (speakerOn) {
            AUDIO_PRIORITY.filter { it != AudioDevice.Speakerphone::class.java }
                .firstNotNullOfOrNull { type -> devices.firstOrNull(type::isInstance) }
        } else {
            devices.firstOrNull { it is AudioDevice.Speakerphone }
        }
        if (next != null) audio.selectDevice(next)
    }

    /** Rings until the other person answers, then talks until either of them ends it. */
    private suspend fun privateCall(chat: String) {
        PrivateCalls.callOrAnswer(chat)
        val mine = PrivateCalls.ring.map { ring -> ring?.takeIf { it.chat == chat } }
        coroutineScope {
            val voice = launch {
                if (mutableState.value.ringing) withRingingTone { mine.first { it?.answered == true } }
                else mine.first { it?.answered == true }
                mutableState.update { it.copy(ringing = false) }
                stayConnected(chat)
            }
            mine.first { it == null }
            voice.cancel()
        }
        log.add("private_ended", PrivateCalls.endedBecause)
        mutableState.value = CallState(status = PrivateCalls.endedBecause)
        stopSelf()
    }

    private suspend fun withRingingTone(wait: suspend () -> Unit) {
        // Android can run out of tone players. The screen still says that it's ringing.
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60) }.getOrNull()
        try {
            tone?.startTone(ToneGenerator.TONE_SUP_RINGTONE)
            wait()
        } finally {
            tone?.release()
        }
    }

    private suspend fun stayConnected(chat: String) {
        val settings = Settings(this)
        while (true) {
            if (wifi.network.value == null) {
                setOffline("Waiting for Wi-Fi")
                wifi.network.first { it != null }
            }
            setOffline(if (mutableState.value.joinedAt == 0L) "Connecting" else "Reconnecting")
            try {
                val login = settings.login ?: throw RejectedException("This phone isn't signed in", 401)
                stayInRoom(Backend.callToken(settings.server, login, chat))
            } catch (e: CancellationException) {
                throw e
            } catch (e: RejectedException) {
                log.add("rejected", e.message.orEmpty())
                mutableState.value = CallState(status = if (e.code == 403) "You're no longer in that call" else e.message.orEmpty())
                stopSelf()
                return
            } catch (e: Exception) {
                log.add("connect_failed", e.toString())
                setOffline("Can't reach the server, retrying")
            }
            delay(RETRY_MS)
        }
    }

    /** Returns once LiveKit gives up reconnecting by itself. */
    private suspend fun stayInRoom(access: VoiceToken) {
        val room = LiveKit.create(
            applicationContext,
            overrides = LiveKitOverrides(audioOptions = AudioOptions(audioHandler = audio)),
        )
        try {
            coroutineScope {
                val ended = CompletableDeferred<String>()
                val events = launch {
                    room.events.collect { event ->
                        when (event) {
                            // Only now is there an audio path; connect() returns before that.
                            is RoomEvent.Connected -> {
                                log.add("connected")
                                setOnline()
                            }
                            is RoomEvent.Reconnecting -> {
                                log.add("reconnecting")
                                setOffline("Reconnecting")
                            }
                            is RoomEvent.Reconnected -> {
                                log.add("reconnected")
                                setOnline()
                            }
                            is RoomEvent.Disconnected -> ended.complete(event.reason.toString())
                            else -> Unit
                        }
                        showPeople(room)
                    }
                }
                room.connect(access.url, access.token)
                log.add("joined")
                showPeople(room)
                val mic = launch {
                    // Also restores an open microphone after a lost connection.
                    var last = false
                    state.map { it.micOn }.distinctUntilChanged().collect { on ->
                        if (on != last) {
                            last = on
                            room.localParticipant.setMicrophoneEnabled(on)
                            log.add(if (on) "unmuted" else "muted")
                            showPeople(room)
                        }
                    }
                }
                log.add("disconnected", ended.await())
                events.cancel()
                mic.cancel()
            }
        } finally {
            mutableState.update { it.copy(connected = false, others = emptyList()) }
            room.disconnect()
            room.release()
        }
    }

    private fun showPeople(room: Room) {
        fun Participant.toPerson() =
            Person(identity?.value ?: sid.value, name?.ifBlank { null } ?: "Unknown", isMicrophoneEnabled, isSpeaking)
        mutableState.update { s ->
            s.copy(
                me = room.localParticipant.toPerson(),
                others = room.remoteParticipants.values.map { it.toPerson() }.sortedBy { it.name.lowercase() },
            )
        }
    }

    private fun setOffline(status: String) = mutableState.update { it.copy(connected = false, status = status) }

    private fun setOnline() = mutableState.update {
        it.copy(connected = true, status = "", joinedAt = if (it.joinedAt == 0L) SystemClock.elapsedRealtime() else it.joinedAt)
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Calls", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notification(s: CallState): Notification {
        fun service(action: String) = PendingIntent.getService(this, 0, intent(this, action), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(callTitle(s.chat))
            .setContentText(if (s.ringing) "Ringing" else if (!s.connected) s.status else if (s.micOn) "Microphone on" else "Muted")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, if (s.micOn) "Mute" else "Unmute", service(ACTION_TOGGLE_MIC))
            .addAction(0, if (s.isPrivate) "End" else "Leave", service(ACTION_LEAVE))
            .build()
    }

    override fun onDestroy() {
        super.onDestroy() // Cancels lifecycleScope, which closes the room.
        if (!started) return
        // Not for someone else who has just started ringing.
        val ended = mutableState.value
        if (ended.inCall && ended.isPrivate && PrivateCalls.ring.value?.chat == ended.chat) PrivateCalls.end()
        followEar(false)
        wifi.stop()
        wifiLock.release()
        wakeLock.release()
        log.add("call_end")
        mutableState.update { if (it.inCall) CallState() else it } // Keep a rejection message visible.
    }

    companion object {
        private const val CHANNEL = "call"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_CHAT = "chat"
        private const val RETRY_MS = 3_000L
        private const val ACTION_LEAVE = "app.intercomm.LEAVE"
        private const val ACTION_TOGGLE_MIC = "app.intercomm.TOGGLE_MIC"
        private const val ACTION_TOGGLE_SPEAKER = "app.intercomm.TOGGLE_SPEAKER"
        /** Longer than any private call. Released when it ends. */
        private const val EAR_LOCK_MS = 4 * 60 * 60 * 1000L
        private val SPEAKER = AudioDevice.Speakerphone::class.java
        private val AUDIO_PRIORITY = listOf(
            AudioDevice.BluetoothHeadset::class.java,
            AudioDevice.WiredHeadset::class.java,
            AudioDevice.Speakerphone::class.java,
            AudioDevice.Earpiece::class.java,
        )

        private val mutableState = MutableStateFlow(CallState())
        val state: StateFlow<CallState> = mutableState

        private fun intent(context: Context, action: String? = null) =
            Intent(context, CallService::class.java).setAction(action)

        fun callTitle(chat: String) =
            if (chat.startsWith("crew:")) "Call with ${personName(chat)}"
            else "${ShiftService.state.value.groups.find { it.chat == chat }?.name ?: "InterComm"} call"

        /** Leaves any other call first. */
        fun join(context: Context, chat: String) =
            ContextCompat.startForegroundService(context, intent(context).putExtra(EXTRA_CHAT, chat))

        /** After showing why the last call ended. */
        fun clearStatus() = mutableState.update { if (it.inCall) it else CallState() }

        fun leave(context: Context) {
            context.stopService(intent(context))
        }

        fun toggleMic() = mutableState.update { it.copy(micOn = !it.micOn, holding = false) }

        /** Hold to talk. Does nothing if the microphone was already on. */
        fun talk(on: Boolean) = mutableState.update {
            if (on && it.inCall && !it.micOn) it.copy(micOn = true, holding = true)
            else if (!on && it.holding) it.copy(micOn = false, holding = false)
            else it
        }

        fun toggleSpeaker(context: Context) {
            context.startService(intent(context, ACTION_TOGGLE_SPEAKER))
        }
    }
}
