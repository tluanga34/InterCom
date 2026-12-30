package app.intercomm

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var server: String
        get() = prefs.getString("server", "")!!
        set(value) = prefs.edit { putString("server", value) }
    var name: String
        get() = prefs.getString("name", "")!!
        set(value) = prefs.edit { putString("name", value) }

    /** This phone's login. The server sends the secret only once. */
    var login: Login?
        get() = prefs.getString("login", null)?.let { JSONObject(it) }
            ?.let { Login(it.getString("id"), it.getString("secret"), it.getString("name")) }
        set(value) = prefs.edit {
            putString("login", value?.run { JSONObject().put("id", id).put("secret", secret).put("name", name).toString() })
        }
    /** See [tellAboutLeaving]. */
    var leaving: List<Leave>
        get() = prefs.getString("leaving", null)?.let { JSONArray(it) }?.let { all ->
            List(all.length()) { i ->
                all.getJSONObject(i).run {
                    Leave(getString("server"), Login(getString("id"), getString("secret"), getString("name")))
                }
            }
        }.orEmpty()
        set(value) = prefs.edit {
            val all = value.map { (server, login) ->
                JSONObject().put("server", server).put("id", login.id).put("secret", login.secret).put("name", login.name)
            }
            putString("leaving", JSONArray(all).toString())
        }
    var team: Team?
        get() = prefs.getString("team", null)?.let { Team.parse(JSONObject(it)) }
        set(value) = prefs.edit { putString("team", value?.toJson()?.toString()) }

    /** Everyone is on shift unless they switch it off, which lasts until they switch it back on. */
    var wantsShift: Boolean
        get() = prefs.getBoolean("wantsShift", true)
        set(value) = prefs.edit { putBoolean("wantsShift", value) }
    var askedForBackground: Boolean
        get() = prefs.getBoolean("askedForBackground", false)
        set(value) = prefs.edit { putBoolean("askedForBackground", value) }

    /** They have seen the setup steps for this phone's brand. */
    var phoneSetupDone: Boolean
        get() = prefs.getBoolean("phoneSetupDone", false)
        set(value) = prefs.edit { putBoolean("phoneSetupDone", value) }

    /** The last known crew list, to show before the server answers. */
    var crew: List<Member>
        get() = prefs.getString("crew", null)?.let { Member.parseAll(JSONArray(it)) }.orEmpty()
        set(value) = prefs.edit { putString("crew", Member.toJson(value).toString()) }

    /** Who has got and read what, to show before the server answers. */
    var marks: Marks
        get() = prefs.getString("marks", null)?.let { Marks.parse(JSONObject(it)) } ?: Marks()
        set(value) = prefs.edit { putString("marks", value.toJson().toString()) }

    var testCall: TestCall?
        get() = prefs.getString("testCall", null)?.let { JSONObject(it) }?.run {
            TestCall(getString("id"), getLong("due"), getLong("rangAt"), getBoolean("locked"), getBoolean("worked"))
        }
        set(value) = prefs.edit {
            val json = value?.run {
                JSONObject().put("id", id).put("due", due).put("rangAt", rangAt).put("locked", locked).put("worked", worked)
            }
            putString("testCall", json?.toString())
        }

    var groups: List<Group>
        get() = prefs.getString("groups", null)?.let { Group.parseAll(JSONArray(it)) }.orEmpty()
        set(value) = prefs.edit { putString("groups", Group.toJson(value).toString()) }
}
