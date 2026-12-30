package app.intercomm

import java.io.IOException

/** Someone who left while the server was out of reach. The server doesn't know yet. */
data class Leave(val server: String, val login: Login)

/** Tells the server about people who left without it. What it can't be told now stays in [Settings.leaving]. */
suspend fun tellAboutLeaving(settings: Settings) {
    for (leave in settings.leaving) {
        // The server's address may have changed since.
        val told = setOf(leave.server, settings.server).any { it.isNotEmpty() && Backend.isUp(it) && tell(it, leave) }
        if (told) settings.leaving = settings.leaving.filter { it.login.id != leave.login.id }
    }
}

private suspend fun tell(server: String, leave: Leave): Boolean = try {
    Backend.removeFromTeam(server, leave.login, leave.login.id)
    true
} catch (e: RejectedException) {
    // No longer in the team anyway. Another server wouldn't know this login, which says nothing about the team.
    e.code == 403 || e.code == 404 || (e.code == 401 && server == leave.server)
} catch (_: IOException) {
    false
}
