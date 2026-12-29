package app.intercomm

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.Channel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

enum class Status { On, Away, Off }

data class Member(val id: String, val name: String, val status: Status) {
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

/** One live connection to the server. Being connected is what makes this phone "on shift". */
class CrewLink(private val server: String, private val login: Login) {
    @Volatile private var socket: WebSocket? = null

    /** Calls [onCrew] on every change. Throws when the connection ends for any reason. */
    suspend fun run(onCrew: (List<Member>) -> Unit): Nothing {
        val lists = Channel<List<Member>>(Channel.CONFLATED)
        val request = try {
            Request.Builder().url("http://$server/live")
                .header("Authorization", "Bearer ${login.id}.${login.secret}").build()
        } catch (e: IllegalArgumentException) {
            throw IOException("Invalid server address", e)
        }
        val opened = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = runCatching { JSONObject(text) }.getOrNull() ?: return
                if (message.optString("type") == "crew") lists.trySend(Member.parseAll(message.getJSONArray("crew")))
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                lists.close(IOException("The server closed the connection: $code"))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code ?: 0
                lists.close(if (code in 400..499) RejectedException("Refused", code) else IOException(t))
            }
        })
        socket = opened
        try {
            while (true) onCrew(lists.receive())
        } finally {
            opened.cancel() // Does nothing if it has already been closed properly.
        }
    }

    /** Tells the server that this is the end of the shift, not a lost connection. */
    fun endShift() {
        socket?.close(OFF_SHIFT, null)
    }

    private companion object {
        const val OFF_SHIFT = 4000
        val http = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .pingInterval(4, TimeUnit.SECONDS) // Notices within about 8 seconds that this phone is out of range.
            .build()
    }
}
