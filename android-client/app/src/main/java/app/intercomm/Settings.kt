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

    var groups: List<Group>
        get() = prefs.getString("groups", null)?.let { Group.parseAll(JSONArray(it)) }.orEmpty()
        set(value) = prefs.edit { putString("groups", Group.toJson(value).toString()) }
}
