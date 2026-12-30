package app.intercomm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** Sent to everyone on shift. It goes on until its sender or an owner ends it, or for 30 minutes. */
data class Alert(
    val id: String, val sender: String, val text: String, val at: Long,
    /** By crew id: [SEEN] or [ON_IT]. */
    val replies: Map<String, String> = emptyMap(),
) {
    companion object {
        const val SEEN = "seen"
        const val ON_IT = "on-it"
        const val MAX_LENGTH = 200

        fun parseAll(json: JSONArray, now: Long): List<Alert> = List(json.length()) { i ->
            val alert = json.getJSONObject(i)
            val replies = alert.getJSONObject("replies")
            Alert(
                alert.getString("id"), alert.getString("sender"), alert.getString("text"),
                now - alert.getLong("seconds") * 1000, replies.keys().asSequence().associateWith(replies::getString),
            )
        }

        fun reply(id: String, state: String): JSONObject =
            JSONObject().put("type", "alert-reply").put("id", id).put("state", state)
    }
}

/** The alert to show over everything else, until this person closes it or is on it. */
fun ShiftState.alerting(me: String): Alert? =
    alerts.firstOrNull { it.sender != me && me !in it.replies && it.id !in alertReplies }

/** What this person answered that the server doesn't know yet, such as after a lost connection. */
fun ShiftState.unsentReplies(me: String): Map<String, String> = alertReplies.filter { (id, reply) ->
    val known = alerts.find { it.id == id }?.replies?.get(me)
    known != reply && known != Alert.ON_IT
}

/** Such as "Ravi is on it", or null if nobody is. */
fun Alert.whoIsOnIt(me: String, crew: List<Member>): String? {
    val people = replies.filterValues { it == Alert.ON_IT }.keys.sortedByDescending { it == me }
    if (people.isEmpty()) return null
    if (people == listOf(me)) return "You're on it"
    return namesOf(people, crew.map { if (it.id == me) it.copy(name = "You") else it }) +
        if (people.size == 1) " is on it" else " are on it"
}

/** What screen 13c says about each person, in its order. */
enum class AlertStatus(val label: String, val colour: Color) {
    OnIt("On it", Ink.OnShift), Seen("Seen", Ink.Text), NotSeen("Not seen yet", Ink.Dim),
    OutOfRange("Out of range", Ink.Warning), OffShift("Off shift", Ink.Dim),
}

fun Alert.statusOf(person: Member): AlertStatus = when (replies[person.id]) {
    Alert.ON_IT -> AlertStatus.OnIt
    Alert.SEEN -> AlertStatus.Seen
    else -> when (person.status) {
        Status.On -> AlertStatus.NotSeen
        Status.Away -> AlertStatus.OutOfRange
        Status.Off -> AlertStatus.OffShift
    }
}

/** The phone's alarm sound at full volume, also when the phone is on silent, until cancelled. */
suspend fun soundAlert(context: Context): Nothing {
    val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
    val tone = RingtoneManager.getRingtone(context, sound)
    tone?.audioAttributes = attributes
    val audio = context.getSystemService(AudioManager::class.java)
    val volume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
    fun setVolume(level: Int) { // Some Do not disturb settings refuse this.
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, level, 0) }
    }
    @Suppress("DEPRECATION") // The replacement needs Android 12.
    val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    try {
        setVolume(audio.getStreamMaxVolume(AudioManager.STREAM_ALARM))
        @Suppress("DEPRECATION")
        vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 200, 600, 600), 0), attributes)
        while (true) {
            if (tone?.isPlaying == false) tone.play()
            delay(500)
        }
    } finally {
        tone?.stop()
        vibrator.cancel()
        setVolume(volume)
    }
}
