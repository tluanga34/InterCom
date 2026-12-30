package app.intercomm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

private const val ALERT_WAIT_MS = 5_000L

sealed interface Page {
    data object Home : Page
    data class Chat(val chat: String) : Page
    /** The id is chosen once, so trying again after a lost reply can't make two groups. */
    data class NewGroup(val id: String = UUID.randomUUID().toString()) : Page
    data class Members(val groupId: String) : Page
    data class AddCrew(val groupId: String) : Page
    data class EditGroup(val groupId: String) : Page
    data object TeamMembers : Page
    data object EditTeam : Page
    data object PhoneSetup : Page
    data object TestCall : Page
    /** The id is chosen once, so trying again can't alert everyone twice. */
    data class NewAlert(val id: String = UUID.randomUUID().toString()) : Page
    data class OneAlert(val id: String) : Page
}

data class TeamState(
    val pages: List<Page> = listOf(Page.Home), val busy: Boolean = false, val error: String? = null,
    /** The call screen is open, rather than minimised to the bar. */
    val callOpen: Boolean = false,
    /** A call to join as soon as the app is on screen. */
    val joining: String? = null,
) {
    val page get() = pages.last()
}

/** Everything after joining a team: the main screen, chats and groups. */
class TeamModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)
    private val messages = AppDatabase.get(app).messages()
    private val mutable = MutableStateFlow(TeamState())
    val state: StateFlow<TeamState> = mutable
    val me: String get() = settings.login?.id.orEmpty()

    init {
        ShiftService.loadMarks(settings)
    }

    fun open(page: Page) = mutable.update { it.copy(pages = it.pages + page, error = null) }
    fun back() = mutable.update { it.copy(pages = it.pages.dropLast(1).ifEmpty { listOf(Page.Home) }, error = null) }
    fun home() = mutable.update { it.copy(pages = listOf(Page.Home), error = null) }

    /** Opens the chat, minimising any call. */
    fun openChat(chat: String) =
        mutable.update { it.copy(pages = listOf(Page.Home, Page.Chat(chat)), error = null, callOpen = false) }

    fun join(chat: String) = mutable.update { it.copy(joining = chat) }
    fun joined() = mutable.update { it.copy(joining = null, callOpen = true) }
    fun notJoined() = mutable.update { it.copy(joining = null) }
    fun openCall() = mutable.update { it.copy(callOpen = true) }

    fun inChat(chat: String): Flow<List<Message>> = messages.inChat(chat)
    fun unread(): Flow<Map<String, Int>> = messages.unread(me).map { all -> all.associate { it.chat to it.count } }
    fun last(): Flow<Map<String, Message>> = messages.last().map { all -> all.associateBy { it.chat } }
    suspend fun markRead(chat: String) = messages.markRead(chat)

    /** Saved first, then sent by [ShiftService] as soon as it can. */
    fun send(chat: String, text: String) {
        viewModelScope.launch { messages.save(listOf(Message.new(chat, me, text))) }
    }

    /** Then shows who is on it. */
    fun sendAlert(id: String, text: String) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val asked = ShiftService.send(JSONObject().put("type", "alert").put("id", id).put("text", text))
            val sent = asked && withTimeoutOrNull(ALERT_WAIT_MS) {
                ShiftService.state.first { shift -> shift.alerts.any { it.id == id } }
            } != null
            mutable.update {
                if (sent) it.copy(busy = false, pages = listOf(Page.Home, Page.OneAlert(id)))
                else it.copy(busy = false, error = "Not sent. Check that you're in range, then try again.")
            }
        }
    }

    fun onAlert(id: String) {
        ShiftService.replyToAlert(id, Alert.ON_IT)
        mutable.update { it.copy(pages = listOf(Page.Home, Page.OneAlert(id)), callOpen = false) }
    }

    fun endAlert(id: String) {
        ShiftService.send(JSONObject().put("type", "alert-end").put("id", id))
    }

    fun createGroup(id: String, name: String, members: Set<String>) {
        if (name.isBlank()) return mutable.update { it.copy(error = "Enter a group name") }
        change(then = ::home) { server, login -> Backend.createGroup(server, login, id, name.trim(), members) }
    }

    fun rename(groupId: String, name: String) {
        if (name.isBlank()) return mutable.update { it.copy(error = "Enter a group name") }
        change(then = ::back) { server, login -> Backend.renameGroup(server, login, groupId, name.trim()) }
    }

    fun addCrew(groupId: String, members: Set<String>) =
        change(then = ::back) { server, login -> Backend.addToGroup(server, login, groupId, members) }

    fun remove(groupId: String, crewId: String) =
        change(then = {}) { server, login -> Backend.removeFromGroup(server, login, groupId, crewId) }

    fun leave(groupId: String) =
        change(then = ::home) { server, login -> Backend.removeFromGroup(server, login, groupId, login.id) }

    fun delete(groupId: String) = change(then = ::home) { server, login -> Backend.deleteGroup(server, login, groupId) }

    fun editTeam(name: String, description: String) {
        if (name.isBlank()) return mutable.update { it.copy(error = "Enter a team name") }
        change(then = ::back) { server, login -> Backend.editTeam(server, login, name.trim(), description.trim()) }
    }

    fun newToken(then: () -> Unit) = change(then) { server, login -> Backend.newToken(server, login) }

    fun setRole(crewId: String, role: String, then: () -> Unit) =
        change(then) { server, login -> Backend.setRole(server, login, crewId, role) }

    fun clearError() = mutable.update { it.copy(error = null) }

    fun removeFromTeam(crewId: String) =
        change(then = {}) { server, login -> Backend.removeFromTeam(server, login, crewId) }

    /** Always possible. If the server is out of reach, it's told later. */
    fun leaveTeam() = goodbye { server, login ->
        try {
            if (ShiftService.state.value.outOfRange) throw IOException("Already known to be out of range")
            Backend.removeFromTeam(server, login, login.id)
        } catch (_: IOException) {
            settings.leaving += Leave(server, login)
            settings.login = null // This login still belongs to the old team, so the next team gets a new one.
        } catch (e: RejectedException) {
            if (e.code != 401 && e.code != 403) throw e // Already gone, such as after a lost reply.
        }
    }

    fun deleteTeam() = goodbye { server, login -> Backend.deleteTeam(server, login) }

    /** The end of this team on this phone. On shift, the live connection may report it first. */
    private fun goodbye(request: suspend (server: String, login: Login) -> Unit) {
        val login = settings.login ?: return
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        ShiftService.leavingTeam = true
        viewModelScope.launch {
            try {
                request(settings.server, login)
                ShiftService.end(getApplication(), forNow = true)
                if (settings.team != null) ShiftService.reportLostTeam()
            } catch (e: RejectedException) {
                ShiftService.leavingTeam = false
                mutable.update { it.copy(error = e.message) }
            } catch (_: IOException) {
                ShiftService.leavingTeam = false
                mutable.update { it.copy(error = "Can't find the InterComm server") }
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }

    /** One change at a time. The new lists come from the server, over the live connection when on shift. */
    private fun change(then: () -> Unit, request: suspend (server: String, login: Login) -> Unit) {
        val login = settings.login ?: return
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                request(settings.server, login)
                val lists = Backend.team(settings.server, login)
                settings.groups = lists.groups
                ShiftService.showGroups(lists.groups)
                ShiftService.showTeam(lists.team)
                then()
            } catch (e: RejectedException) {
                mutable.update { it.copy(error = e.message) }
            } catch (_: IOException) {
                mutable.update { it.copy(error = "Can't find the InterComm server") }
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }
}
