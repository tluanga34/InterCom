package app.intercomm

import android.app.Application
import android.net.Network
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class Screen { Phone, Name, Team, Scan, CreateTeam, Invite, GetApp, Home }

/** Each error is one line shown under the box or button it is about. */
data class SetupState(
    val screen: Screen = Screen.Name,
    val busy: Boolean = false,
    val name: String = "",
    val nameError: String? = null,
    val token: String = "",
    val tokenError: String? = null,
    val cameraError: String? = null,
    val serverMissing: Boolean = false,
    val address: String = "",
    val addressError: String? = null,
    val teamName: String = "",
    val teamNameError: String? = null,
    val description: String = "",
    val createError: String? = null,
    val team: Team? = null,
    val server: String = "",
)

/** Screens 0-4: phone setup, name, then join or create a team. */
class SetupModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)
    private val wifi = WifiBinder(app)
    private val mutable = MutableStateFlow(
        SetupState(
            screen = when {
                settings.team != null -> Screen.Home
                settings.phoneSetupDone -> Screen.Name
                else -> Screen.Phone
            },
            name = settings.name, team = settings.team, server = settings.server,
        ),
    )
    val state: StateFlow<SetupState> = mutable

    private var refreshing: Job? = null

    init {
        ShiftService.show(settings.crew, settings.groups, live = false)
        viewModelScope.launch { ShiftService.lostTeam.collect { if (it) rejoin() } }
        viewModelScope.launch {
            ShiftService.state.map { it.team }.distinctUntilChanged().collect { team ->
                if (team == null || team.id != settings.team?.id) return@collect
                settings.team = team
                mutable.update { it.copy(team = team) }
            }
        }
    }

    fun onVisible() {
        wifi.start()
        refreshing = viewModelScope.launch {
            launch {
                while (true) {
                    if (state.value.team != null && waitForWifi() != null) Updates.check(settings.server)
                    delay(60_000)
                }
            }
            launch {
                while (true) {
                    if (settings.leaving.isNotEmpty() && waitForWifi() != null) tellAboutLeaving(settings)
                    delay(5_000)
                }
            }
            while (true) {
                if (state.value.team != null && !ShiftService.state.value.on) refreshCrew()
                delay(5_000)
            }
        }
    }

    fun onHidden() {
        refreshing?.cancel()
        wifi.stop()
    }

    /** Off shift there is no live connection, so ask for the list while the app is open. */
    private suspend fun refreshCrew() {
        val login = settings.login ?: return ShiftService.reportLostTeam()
        waitForWifi() ?: return ShiftService.show(settings.crew, settings.groups, live = false)
        try {
            val lists = Backend.team(settings.server, login)
            settings.crew = lists.crew
            settings.groups = lists.groups
            ShiftService.show(lists.crew, lists.groups, live = true)
            ShiftService.showTeam(lists.team)
        } catch (e: RejectedException) {
            if (e.code == 401 || e.code == 403) ShiftService.reportLostTeam()
        } catch (_: IOException) {
            ShiftService.show(settings.crew, settings.groups, live = false)
        }
    }

    /** They left or were removed, the team was deleted, or the server lost its data. */
    private fun rejoin() {
        val name = settings.team?.name ?: "the team"
        val message = "You're no longer in $name. Ask for its token to join again.".takeIf { !ShiftService.leavingTeam }
        ShiftService.teamHandled()
        settings.team = null
        settings.crew = emptyList()
        settings.groups = emptyList()
        settings.marks = Marks()
        ShiftService.show(emptyList(), emptyList(), live = false)
        mutable.update {
            it.copy(screen = Screen.Team, team = null, token = "", tokenError = message)
        }
        work {
            // Also because a new server numbers its messages from the start again.
            withContext(Dispatchers.IO) { AppDatabase.get(getApplication()).clearAllTables() }
            findServer()
        }
    }

    fun setName(text: String) = mutable.update { it.copy(name = text.take(40), nameError = null) }
    fun setToken(text: String) = mutable.update { it.copy(token = text.take(20), tokenError = null) }
    fun setAddress(text: String) = mutable.update { it.copy(address = text.take(60), addressError = null) }
    fun setTeamName(text: String) = mutable.update { it.copy(teamName = text.take(40), teamNameError = null) }
    fun setDescription(text: String) = mutable.update { it.copy(description = text.take(200)) }

    /** After setting up the phone. The main screen reminds them of anything optional that's left. */
    fun openName() = mutable.update { it.copy(screen = Screen.Name) }

    fun proceed() {
        val name = state.value.name.trim()
        if (name.isEmpty()) return mutable.update { it.copy(nameError = "Enter your name") }
        settings.name = name
        mutable.update { it.copy(screen = Screen.Team, name = name) }
        work { findServer() }
    }

    fun back() = mutable.update {
        when (it.screen) {
            Screen.Team -> it.copy(screen = Screen.Name)
            Screen.Scan, Screen.CreateTeam -> it.copy(screen = Screen.Team, createError = null)
            Screen.Invite -> it.copy(screen = Screen.Home)
            Screen.GetApp -> it.copy(screen = Screen.Invite)
            Screen.Phone, Screen.Name, Screen.Home -> it
        }
    }

    fun openCamera(allowed: Boolean) = mutable.update {
        if (allowed) it.copy(screen = Screen.Scan, cameraError = null)
        else it.copy(cameraError = "Allow the camera in Android settings to scan")
    }

    fun openCreateTeam() = mutable.update { it.copy(screen = Screen.CreateTeam) }
    fun openInvite() = mutable.update { it.copy(screen = Screen.Invite, server = settings.server) }
    fun openGetApp() = mutable.update { it.copy(screen = Screen.GetApp) }
    fun done() = mutable.update { it.copy(screen = Screen.Home) }

    fun tryAgain() = work {
        val typed = state.value.address
        if (typed.isBlank()) {
            findServer()
            return@work
        }
        val address = typedServerAddress(typed)
        if (address != null && waitForWifi() != null && Backend.isUp(address)) useServer(address)
        else mutable.update { it.copy(addressError = "No InterComm server at that address") }
    }

    /** Called for each code the camera reads, so it can repeat before the camera closes. */
    fun scanned(code: JoinCode) {
        if (state.value.screen != Screen.Scan) return
        mutable.update { it.copy(screen = Screen.Team, token = code.token, tokenError = null) }
        work {
            waitForWifi()
            if (Backend.isUp(code.server)) {
                useServer(code.server)
                joinWith(code.token)
            } else if (findServer()) { // Its address may have changed since the QR code was shown.
                joinWith(code.token)
            }
        }
    }

    fun join() {
        val token = state.value.token.trim()
        if (token.isEmpty()) return mutable.update { it.copy(tokenError = "Enter the team token") }
        work { if (settings.server.isNotEmpty() || findServer()) joinWith(token) }
    }

    fun createTeam() {
        val name = state.value.teamName.trim()
        val description = state.value.description.trim()
        if (name.isEmpty()) return mutable.update { it.copy(teamNameError = "Enter a team name") }
        mutable.update { it.copy(createError = null) }
        work {
            try {
                val team = signedIn { server, login ->
                    try {
                        Backend.createTeam(server, login, name, description)
                    } catch (e: RejectedException) {
                        // Already created, if the reply to an earlier try was lost.
                        if (e.code != 409) throw e
                        Backend.myTeam(server, login)?.takeIf { it.name == name } ?: throw e
                    }
                }
                enter(team, Screen.Invite)
            } catch (e: RejectedException) {
                mutable.update { it.copy(createError = e.message) }
            } catch (_: IOException) {
                mutable.update { it.copy(createError = "Can't find the InterComm server") }
            }
        }
    }

    private suspend fun joinWith(token: String) {
        tellAboutLeaving(settings) // First, or someone who comes back is in the team twice.
        try {
            enter(signedIn { server, login -> Backend.joinTeam(server, login, token) }, Screen.Home)
        } catch (e: RejectedException) {
            mutable.update { it.copy(tokenError = e.message) }
        } catch (_: IOException) {
            mutable.update { it.copy(serverMissing = true) }
        }
    }

    private fun enter(team: Team, next: Screen) {
        settings.team = team
        mutable.update { it.copy(team = team, screen = next) }
    }

    /** Signs this phone up when needed, including when the server no longer knows it. */
    private suspend fun <T> signedIn(request: suspend (server: String, login: Login) -> T): T {
        val server = settings.server
        try {
            return request(server, login(server))
        } catch (e: RejectedException) {
            if (e.code != 401) throw e
        }
        settings.login = null
        return request(server, login(server))
    }

    private suspend fun login(server: String): Login {
        val saved = settings.login
        val name = settings.name
        if (saved?.name == name) return saved
        val login = if (saved == null) Backend.signUp(server, name) else Backend.rename(server, saved, name)
        settings.login = login
        return login
    }

    private suspend fun findServer(): Boolean {
        val network = waitForWifi()
        val saved = settings.server
        val found = when {
            network == null -> null
            saved.isNotEmpty() && Backend.isUp(saved) -> saved
            else -> Discovery.find(getApplication(), network)
        }
        if (found != null) useServer(found) else mutable.update { it.copy(serverMissing = true) }
        return found != null
    }

    private suspend fun waitForWifi(): Network? = withTimeoutOrNull(3_000) { wifi.network.first { it != null } }

    private fun useServer(address: String) {
        settings.server = address
        mutable.update { it.copy(server = address, serverMissing = false, addressError = null) }
    }

    /** One thing at a time: taps are ignored while busy. */
    private fun work(block: suspend () -> Unit) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                block()
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }
}
