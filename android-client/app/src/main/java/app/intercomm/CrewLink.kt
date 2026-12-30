package app.intercomm

import androidx.compose.ui.graphics.Color
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

enum class Status(val label: String, val colour: Color) {
    On("On shift", Ink.OnShift), Away("Out of range", Ink.Warning), Off("Off shift", Ink.Dim)
}

data class Member(val id: String, val name: String, val status: Status) {
    val chat get() = "crew:$id"

    companion object {
        fun parseAll(json: JSONArray): List<Member> = List(json.length()) { i ->
            val member = json.getJSONObject(i)
            val status = when (member.getString("status")) {
                "on" -> Status.On
                "away" -> Status.Away
                else -> Status.Off
            }
            Member(member.getString("id"), member.getString("name"), status)
        }

        fun toJson(crew: List<Member>) = JSONArray(
            crew.map { JSONObject().put("id", it.id).put("name", it.name).put("status", it.status.name.lowercase()) },
        )
    }
}

data class Group(val id: String, val name: String, val colour: Int, val owner: String, val members: List<String>) {
    val chat get() = "group:$id"

    companion object {
        fun parseAll(json: JSONArray): List<Group> = List(json.length()) { i ->
            val group = json.getJSONObject(i)
            val members = group.getJSONArray("members")
            Group(
                group.getString("id"), group.getString("name"), group.getInt("colour"), group.getString("owner"),
                List(members.length(), members::getString),
            )
        }

        fun toJson(groups: List<Group>) = JSONArray(
            groups.map {
                JSONObject().put("id", it.id).put("name", it.name).put("colour", it.colour).put("owner", it.owner)
                    .put("members", JSONArray(it.members))
            },
        )
    }
}

/** One live connection to the server. Being connected is what makes this phone "on shift". */
class CrewLink(private val server: String, private val login: Login) {
    @Volatile private var socket: WebSocket? = null

    /**
     * Asks for the messages after [after], sends [unsent] ones and what this person has [read] as they
     * appear, and passes everything the server sends to [onReceive], in order. Throws when the connection ends for any reason.
     */
    suspend fun run(
        after: Long, unsent: Flow<List<Message>>, read: Flow<List<ReadMark>>, onReceive: suspend (JSONObject) -> Unit,
    ) {
        val received = Channel<JSONObject>(Channel.UNLIMITED)
        val request = try {
            Request.Builder().url("http://$server/live")
                .header("Authorization", "Bearer ${login.id}.${login.secret}").build()
        } catch (e: IllegalArgumentException) {
            throw IOException("Invalid server address", e)
        }
        val opened = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { JSONObject(text) }.getOrNull()?.let(received::trySend)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                received.close(
                    if (code == NOT_IN_TEAM) RejectedException("Not in the team", 403)
                    else IOException("The server closed the connection: $code"),
                )
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code ?: 0
                received.close(if (code in 400..499) RejectedException("Refused", code) else IOException(t))
            }
        })
        socket = opened
        try {
            coroutineScope {
                // Always first, so that this phone can't skip messages it missed.
                opened.send(JSONObject().put("type", "sync").put("after", after).toString())
                launch {
                    val sent = mutableSetOf<String>()
                    unsent.collect { messages ->
                        for (message in messages) if (sent.add(message.id)) opened.send(toJson(message))
                    }
                }
                launch {
                    val told = mutableMapOf<String, Long>()
                    read.collect { marks ->
                        for ((chat, seq) in marks) {
                            if (told.put(chat, seq) == seq) continue
                            opened.send(JSONObject().put("type", "read").put("chat", chat).put("seq", seq).toString())
                        }
                    }
                }
                while (true) onReceive(received.receive())
            }
        } finally {
            opened.cancel() // Does nothing if it has already been closed properly.
        }
    }

    private fun toJson(message: Message) = JSONObject()
        .put("type", "send").put("id", message.id).put("chat", message.chat).put("text", message.text).toString()

    /** Returns false if there is no connection to send it on. */
    fun send(message: JSONObject): Boolean = socket?.send(message.toString()) == true

    /** Tells the server that this is the end of the shift, not a lost connection. */
    fun endShift() {
        socket?.close(OFF_SHIFT, null)
    }

    private companion object {
        const val OFF_SHIFT = 4000
        const val NOT_IN_TEAM = 4003
        val http = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .pingInterval(8, TimeUnit.SECONDS) // Notices a dead connection within 16 seconds. Phones that save power can be slow.
            .build()
    }
}
