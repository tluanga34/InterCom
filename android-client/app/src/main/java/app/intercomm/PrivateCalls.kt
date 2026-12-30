package app.intercomm

import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/** This phone's private call, ringing or answered. */
data class Ring(val id: String, val chat: String, val incoming: Boolean, val answered: Boolean) {
    /** Someone is calling, and this phone hasn't answered. */
    val isIncoming get() = incoming && !answered
}

/**
 * The server decides about private calls and sends every change over the live connection. This keeps
 * the latest state. [CallService] carries the voice, and ends when the call here does.
 */
object PrivateCalls {
    private val mutable = MutableStateFlow<Ring?>(null)
    val ring: StateFlow<Ring?> = mutable

    /** Sends to the server, or returns false without a connection. */
    var send: (JSONObject) -> Boolean = { false }

    /** Why the last call ended, or empty when this person ended it. */
    var endedBecause = ""
        private set

    /** Calls ended here. The server may have missed it, so it's told again if it still thinks they're going on. */
    private val endedHere = mutableSetOf<String>()

    /** Answers this person if they are calling, or calls them. */
    fun callOrAnswer(chat: String) {
        endedBecause = ""
        val now = ring.value
        if (now?.chat == chat && now.isIncoming) {
            send(message("answer", now.id))
            return
        }
        val call = Ring(UUID.randomUUID().toString(), chat, incoming = false, answered = false)
        mutable.value = call
        if (!send(message("call", call.id).put("chat", chat))) finish("You're out of range")
    }

    /** Hangs up, cancels or declines. */
    fun end() {
        val call = ring.value ?: return
        endedHere += call.id
        send(message("end", call.id))
        finish("")
    }

    /**
     * Takes the server's "private" message. [inCallWith] is the chat [CallService] is running for.
     * Returns the chat of a call that this person has just missed.
     */
    fun received(json: JSONObject, inCallWith: String?, nameOf: (chat: String) -> String): String? {
        val before = ring.value
        val call = json.optJSONObject("call")
        if (call == null) {
            val ended = json.optJSONObject("ended")
            if (before == null || (ended != null && ended.getString("id") != before.id)) return null
            val reason = ended?.getString("reason")
            finish(explain(reason, nameOf(before.chat)))
            return before.chat.takeIf { before.isIncoming && (reason == "cancelled" || reason == "no-answer") }
        }
        val now = Ring(call.getString("id"), call.getString("chat"), call.getBoolean("incoming"), call.getBoolean("answered"))
        if (now.id in endedHere || (!now.isIncoming && inCallWith != now.chat)) {
            send(message("end", now.id)) // Such as after this app was restarted during the call.
            if (before?.id == now.id) finish("")
        } else {
            mutable.value = now
        }
        return null
    }

    /** The connection to the server is gone. An answered call carries on while LiveKit reconnects. */
    fun lostConnection() {
        val call = ring.value ?: return
        if (call.answered) return
        if (!call.incoming) endedHere += call.id
        finish("You're out of range")
    }

    fun endShift() = finish("")

    private fun finish(because: String) {
        endedBecause = because
        mutable.value = null
    }

    private fun message(type: String, id: String) = JSONObject().put("type", type).put("id", id)

    private fun explain(reason: String?, name: String) = when (reason) {
        "declined" -> "$name declined"
        "no-answer" -> "$name didn't answer"
        "busy" -> "$name is on another private call"
        "off-shift" -> "$name is off shift"
        "out-of-range" -> "$name is out of range"
        "lost" -> "Lost the connection to $name"
        else -> "Call ended"
    }
}
