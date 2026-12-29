package app.intercomm

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class VoiceToken(val url: String, val token: String)

/** [name] is the name the server knows, which can be behind the one typed on this phone. */
class Login(val id: String, val secret: String, val name: String)

data class Team(val id: String, val name: String, val description: String, val token: String) {
    fun toJson(): JSONObject =
        JSONObject().put("id", id).put("name", name).put("description", description).put("token", token)

    companion object {
        fun parse(json: JSONObject) = Team(
            json.getString("id"), json.getString("name"), json.getString("description"), json.getString("token"),
        )
    }
}

/** The server refused the details entered, so retrying won't help. */
class RejectedException(message: String, val code: Int = 400) : Exception(message)

object Backend {
    private val http = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()
    private val quick = http.newBuilder().callTimeout(2, TimeUnit.SECONDS).build()

    suspend fun fetchToken(settings: Settings): VoiceToken {
        val body = JSONObject()
            .put("deviceId", settings.deviceId)
            .put("name", settings.name)
            .put("joinSecret", settings.joinCode)
        return call(settings.server, "POST", "/token", body).let { VoiceToken(it.getString("url"), it.getString("token")) }
    }

    suspend fun isUp(server: String): Boolean = try {
        call(server, "GET", "/health", client = quick).optBoolean("ok")
    } catch (_: IOException) {
        false
    } catch (_: RejectedException) {
        false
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

    suspend fun crew(server: String, login: Login): List<Member> =
        Member.parseAll(call(server, "GET", "/team/crew", login = login).getJSONArray("crew"))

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
