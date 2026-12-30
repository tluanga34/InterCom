package app.intercomm

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class VoiceToken(val url: String, val token: String)

/** [name] is the name the server knows, which can be behind the one typed on this phone. */
class Login(val id: String, val secret: String, val name: String)

data class Team(
    val id: String, val name: String, val description: String, val token: String,
    /** Who may change the team. Empty when saved by an older version of the app. */
    val owner: String = "",
    /** Chosen by the owner. They may edit the team, get a new token and remove ordinary members. */
    val coOwners: List<String> = emptyList(),
) {
    fun managedBy(crewId: String) = crewId == owner || crewId in coOwners

    fun toJson(): JSONObject =
        JSONObject().put("id", id).put("name", name).put("description", description).put("token", token)
            .put("owner", owner).put("coOwners", JSONArray(coOwners))

    companion object {
        fun parse(json: JSONObject) = Team(
            json.getString("id"), json.getString("name"), json.getString("description"), json.getString("token"),
            json.optString("owner"),
            json.optJSONArray("coOwners")?.let { ids -> List(ids.length(), ids::getString) }.orEmpty(),
        )
    }
}

class TeamLists(val team: Team, val crew: List<Member>, val groups: List<Group>)

/** The server refused the details entered, so retrying won't help. */
class RejectedException(message: String, val code: Int = 400) : Exception(message)

object Backend {
    private val http = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()
    private val quick = http.newBuilder().callTimeout(2, TimeUnit.SECONDS).build()

    /** Starts the chat's call, or joins it if there is one. */
    suspend fun callToken(server: String, login: Login, chat: String): VoiceToken =
        call(server, "POST", "/calls", JSONObject().put("chat", chat), login)
            .let { VoiceToken(it.getString("url"), it.getString("token")) }

    suspend fun isUp(server: String): Boolean = try {
        call(server, "GET", "/health", client = quick).optBoolean("ok")
    } catch (_: IOException) {
        false
    } catch (_: RejectedException) {
        false
    }

    /** The newest app that the server has, if any. */
    suspend fun release(server: String): Release? = call(server, "GET", "/app").optJSONObject("release")
        ?.let { Release(it.getInt("code"), it.getString("name"), it.getLong("size")) }

    suspend fun download(server: String, path: String, to: File, onProgress: (bytes: Long) -> Unit) =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url("http://$server$path").build()
            http.newBuilder().callTimeout(10, TimeUnit.MINUTES).build().newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Server error ${response.code}")
                to.outputStream().use { file ->
                    val from = response.body.byteStream()
                    val buffer = ByteArray(256 * 1024)
                    var done = 0L
                    while (true) {
                        val count = from.read(buffer)
                        if (count < 0) break
                        file.write(buffer, 0, count)
                        done += count
                        onProgress(done)
                    }
                }
            }
        }

    suspend fun signUp(server: String, name: String): Login =
        call(server, "POST", "/crew", JSONObject().put("name", name))
            .let { Login(it.getString("id"), it.getString("secret"), it.getString("name")) }

    suspend fun rename(server: String, login: Login, name: String): Login {
        call(server, "PATCH", "/me", JSONObject().put("name", name), login)
        return Login(login.id, login.secret, name)
    }

    suspend fun myTeam(server: String, login: Login): Team? =
        call(server, "GET", "/me", login = login).optJSONObject("team")?.let(Team::parse)

    suspend fun createTeam(server: String, login: Login, name: String, description: String): Team =
        Team.parse(call(server, "POST", "/teams", JSONObject().put("name", name).put("description", description), login))

    suspend fun joinTeam(server: String, login: Login, token: String): Team =
        Team.parse(call(server, "POST", "/teams/join", JSONObject().put("token", token), login))

    suspend fun team(server: String, login: Login): TeamLists = call(server, "GET", "/team/crew", login = login).let {
        TeamLists(
            Team.parse(it.getJSONObject("team")), Member.parseAll(it.getJSONArray("crew")), Group.parseAll(it.getJSONArray("groups")),
        )
    }

    suspend fun editTeam(server: String, login: Login, name: String, description: String) {
        call(server, "PATCH", "/team", JSONObject().put("name", name).put("description", description), login)
    }

    suspend fun newToken(server: String, login: Login) {
        call(server, "POST", "/team/token", JSONObject(), login)
    }

    suspend fun deleteTeam(server: String, login: Login) {
        call(server, "DELETE", "/team", login = login)
    }

    /** [role] is "owner", "co-owner" or "member". */
    suspend fun setRole(server: String, login: Login, crewId: String, role: String) {
        call(server, "PATCH", "/team/members/$crewId", JSONObject().put("role", role), login)
    }

    /** Leaves the team when [crewId] is this phone's own. */
    suspend fun removeFromTeam(server: String, login: Login, crewId: String) {
        call(server, "DELETE", "/team/members/$crewId", login = login)
    }

    suspend fun createGroup(server: String, login: Login, id: String, name: String, members: Set<String>) {
        call(server, "POST", "/groups", JSONObject().put("id", id).put("name", name).put("members", JSONArray(members)), login)
    }

    suspend fun renameGroup(server: String, login: Login, id: String, name: String) {
        call(server, "PATCH", "/groups/$id", JSONObject().put("name", name), login)
    }

    suspend fun deleteGroup(server: String, login: Login, id: String) {
        call(server, "DELETE", "/groups/$id", login = login)
    }

    suspend fun addToGroup(server: String, login: Login, id: String, members: Set<String>) {
        call(server, "POST", "/groups/$id/members", JSONObject().put("members", JSONArray(members)), login)
    }

    /** Leaves the group when [crewId] is this phone's own. */
    suspend fun removeFromGroup(server: String, login: Login, id: String, crewId: String) {
        call(server, "DELETE", "/groups/$id/members/$crewId", login = login)
    }

    private suspend fun call(
        server: String, method: String, path: String, body: JSONObject? = null, login: Login? = null,
        client: OkHttpClient = http,
    ): JSONObject = withContext(Dispatchers.IO) {
        val request = try {
            Request.Builder().url("http://$server$path").method(method, body?.toString()?.toRequestBody())
                .apply { if (login != null) header("Authorization", "Bearer ${login.id}.${login.secret}") }
                .build()
        } catch (_: IllegalArgumentException) {
            throw RejectedException("Invalid server address")
        }
        client.newCall(request).execute().use { response ->
            val json = runCatching { JSONObject(response.body.string()) }.getOrNull()
            if (response.code in 400..499) {
                throw RejectedException(json?.optString("error").orEmpty().ifEmpty { "Request refused" }, response.code)
            }
            if (!response.isSuccessful || json == null) throw IOException("Server error ${response.code}")
            json
        }
    }
}
