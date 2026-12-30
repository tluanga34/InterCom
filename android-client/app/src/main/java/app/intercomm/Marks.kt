package app.intercomm

import org.json.JSONArray
import org.json.JSONObject

/** How far everyone's phones and eyes are, as message numbers. The server sends it all at first, then each change. */
data class Marks(
    /** The last message each phone has, by crew id. */
    val got: Map<String, Long> = emptyMap(),
    /** The last message each person has read, by chat and crew id. */
    val reads: Map<String, Map<String, Long>> = emptyMap(),
    /** Group members can't see messages up to this one. By chat and crew id. */
    val joined: Map<String, Map<String, Long>> = emptyMap(),
) {
    fun withGot(json: JSONObject) = copy(got = got + (json.getString("crew") to json.getLong("seq")))

    fun withRead(json: JSONObject): Marks {
        val chat = json.getString("chat")
        return copy(reads = reads + (chat to reads[chat].orEmpty() + (json.getString("crew") to json.getLong("seq"))))
    }

    /** The line under a message from this person that the server has. */
    fun status(message: Message, me: String, group: Group?): String {
        val seq = message.seq ?: return ""
        val people = if (group == null) listOf(message.chat.removePrefix("crew:"))
        else group.members.filter { it != me && (joined[message.chat]?.get(it) ?: 0) < seq }
        val seen = people.count { (reads[message.chat]?.get(it) ?: 0) >= seq }
        val delivered = people.count { (got[it] ?: 0) >= seq || (reads[message.chat]?.get(it) ?: 0) >= seq }
        return when {
            people.isEmpty() -> "Sent"
            seen == people.size -> if (group == null) "Seen" else "Seen by everyone"
            seen > 0 -> "Seen by $seen of ${people.size}"
            delivered == people.size -> "Delivered"
            delivered > 0 -> "Delivered to $delivered of ${people.size}"
            else -> "Sent"
        }
    }

    fun toJson(): JSONObject = JSONObject().put("got", JSONObject(got)).put("reads", list(reads)).put("joined", list(joined))

    companion object {
        fun parse(json: JSONObject): Marks {
            val got = json.getJSONObject("got")
            return Marks(
                got.keys().asSequence().associateWith(got::getLong), byChat(json.getJSONArray("reads")),
                byChat(json.getJSONArray("joined")),
            )
        }

        private fun byChat(json: JSONArray): Map<String, Map<String, Long>> =
            List(json.length(), json::getJSONObject).groupBy { it.getString("chat") }
                .mapValues { (_, all) -> all.associate { it.getString("crew") to it.getLong("seq") } }

        private fun list(marks: Map<String, Map<String, Long>>) = JSONArray(
            marks.flatMap { (chat, people) ->
                people.map { (crew, seq) -> JSONObject().put("chat", chat).put("crew", crew).put("seq", seq) }
            },
        )
    }
}
