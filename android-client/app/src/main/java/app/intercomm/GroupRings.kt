package app.intercomm

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color

/** How long a new group call rings. After that it's shown like any other call that is going on. */
const val GROUP_RING_MS = 30_000L

/**
 * The server's latest list of calls. A call that has just started rings, unless this phone is already in or
 * getting another call. Then the banner of screen 5b announces it instead.
 * [known] is the calls when this phone last heard, or null if this is the first list.
 */
fun ShiftState.withCalls(
    calls: List<Call>, known: Set<String>?, me: String, inCallWith: String?, privateRinging: Boolean, now: Long,
): ShiftState {
    fun canJoin(chat: String?) = chat.takeIf { calls.any { it.chat == chat && me !in it.people } }
    val started = calls.lastOrNull {
        known?.contains(it.chat) == false && me !in it.people && it.startedBy != me && it.chat != inCallWith
    }
    val ringing = canJoin(ringing)
    val rings = started != null && ringing == null && inCallWith == null && !privateRinging &&
        now - started.startedAt < GROUP_RING_MS
    val joinable = calls.filter { me !in it.people }.map { it.chat }
    return copy(
        calls = calls,
        answers = answers.filterKeys { it in joinable } + listOfNotNull(started).associate { it.chat to "missed" },
        ringing = if (rings) started.chat else ringing,
        newCall = if (started != null && !rings) started.chat else canJoin(newCall),
    )
}

/** It isn't answered or declined, so the banner takes over. */
fun ShiftState.stoppedRinging() = if (ringing == null) this else copy(ringing = null, newCall = ringing)

/** Declining only stops the ringing here. The call can still be joined later. */
fun ShiftState.declined() =
    if (ringing == null) this else copy(ringing = null, newCall = null, answers = answers + (ringing to "declined"))

/** What the others should see about this person, for each call they aren't in. */
fun ShiftState.reports(me: String, inCallWith: String?): Map<String, String> =
    calls.filter { me !in it.people }.associate { call ->
        call.chat to when {
            inCallWith == call.chat -> "joining"
            ringing == call.chat -> "ringing"
            inCallWith != null -> "busy"
            else -> answers[call.chat] ?: "none"
        }
    }

/** Why someone in the group isn't in its call. */
enum class Absence(val label: String, @DrawableRes val icon: Int?, val colour: Color = Ink.Dim) {
    Ringing("Ringing", R.drawable.ic_phone, Ink.Text),
    Joining("Joining", R.drawable.ic_phone, Ink.Text),
    Declined("Declined", R.drawable.ic_hang_up, Ink.Warning),
    NoAnswer("No answer", R.drawable.ic_hang_up),
    Busy("In another call", R.drawable.ic_phone),
    Left("Left", R.drawable.ic_hang_up),
    OutOfRange("Out of range", R.drawable.ic_out_of_range, Ink.Warning),
    OffShift("Off shift", R.drawable.ic_off_shift),

    /** Such as someone who came on shift after the ringing. */
    NotJoined("Not in the call", null),
}

data class Absent(val id: String, val name: String, val why: Absence)

/** Everyone in the group who isn't in its call. [inCall] are the people this phone is connected to. */
fun ShiftState.absent(group: Group, me: String, inCall: List<String>, now: Long): List<Absent> {
    val call = calls.find { it.chat == group.chat }
    // The phones need a moment to say that they are ringing.
    val justStarted = call == null || now - call.startedAt < 5_000
    return crew.filter { it.id in group.members && it.id != me && it.id !in inCall }.map { member ->
        val why = when (member.status) {
            Status.Off -> Absence.OffShift
            Status.Away -> Absence.OutOfRange
            Status.On -> when (call?.statuses?.get(member.id)) {
                "ringing" -> Absence.Ringing
                "joining" -> Absence.Joining
                "declined" -> Absence.Declined
                "missed" -> Absence.NoAnswer
                "busy" -> Absence.Busy
                "left" -> Absence.Left
                else -> when {
                    call != null && member.id in call.people -> Absence.Joining // Not connected to this phone yet.
                    justStarted -> Absence.Ringing
                    else -> Absence.NotJoined
                }
            }
        }
        Absent(member.id, member.name, why)
    }
}
