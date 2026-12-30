package app.intercomm

import org.junit.Assert.assertEquals
import org.junit.Test

class GroupRingsTest {
    private val sound = Call("group:s", startedAt = 100_000, startedBy = "asha", people = listOf("asha"))
    private val lights = Call("group:l", startedAt = 100_000, startedBy = "jo", people = listOf("jo"))

    private fun ShiftState.after(
        calls: List<Call>, known: Set<String>? = emptySet(), inCallWith: String? = null, privateRinging: Boolean = false,
        now: Long = 101_000,
    ) = withCalls(calls, known, "sam", inCallWith, privateRinging, now)

    private fun ShiftState.shows() = "rings ${ringing ?: "-"}, banner ${newCall ?: "-"}"

    @Test fun `rings when a call starts, and not when more people join`() {
        val ringing = ShiftState().after(listOf(sound))
        assertEquals("rings group:s, banner -", ringing.shows())
        val declined = ringing.copy(ringing = null)
        val joined = declined.after(listOf(sound.copy(people = listOf("asha", "ravi"))), known = setOf("group:s"))
        assertEquals("rings -, banner -", joined.shows())
        assertEquals("can still be joined", 1, joined.calls.size)
    }

    @Test fun `the banner takes over after ringing`() {
        assertEquals("rings -, banner group:s", ShiftState().after(listOf(sound)).stoppedRinging().shows())
        assertEquals("rings -, banner group:l", ShiftState(newCall = "group:l").stoppedRinging().shows())
    }

    @Test fun `shows the banner instead during another call`() {
        assertEquals("rings -, banner group:s", ShiftState().after(listOf(sound), inCallWith = "group:l").shows())
        assertEquals("rings -, banner group:s", ShiftState().after(listOf(sound), inCallWith = "crew:jo").shows())
        assertEquals("rings -, banner group:s", ShiftState().after(listOf(sound), privateRinging = true).shows())
        val both = ShiftState().after(listOf(sound)).after(listOf(sound, lights), known = setOf("group:s"))
        assertEquals("rings group:s, banner group:l", both.shows())
    }

    @Test fun `doesn't ring for old calls or this person's own`() {
        assertEquals("rings -, banner -", ShiftState().after(listOf(sound), known = null).shows())
        assertEquals("rings -, banner group:s", ShiftState().after(listOf(sound), now = 131_000).shows())
        assertEquals("rings -, banner -", ShiftState().after(listOf(sound.copy(startedBy = "sam"))).shows())
        assertEquals("rings -, banner -", ShiftState().after(listOf(sound), inCallWith = "group:s").shows())
    }

    @Test fun `tells the others what this person does about a call`() {
        fun ShiftState.says(inCallWith: String? = null) = reports("sam", inCallWith)["group:s"]
        val ringing = ShiftState().after(listOf(sound))
        assertEquals("ringing", ringing.says())
        assertEquals("missed", ringing.stoppedRinging().says())
        assertEquals("declined", ringing.declined().says())
        assertEquals("rings -, banner -", ringing.declined().shows())
        val accepted = ringing.copy(ringing = null)
        assertEquals("joining", accepted.says("group:s"))
        assertEquals("busy", ringing.declined().says("crew:jo"))
        assertEquals("came on shift later", "none", ShiftState().after(listOf(sound), known = null).says())
        val left = accepted.after(listOf(sound.copy(people = listOf("asha", "sam"))), known = setOf("group:s"))
        assertEquals("nothing to say while in it", null, left.says("group:s"))
        assertEquals("the server knows they left", "none", left.after(listOf(sound), known = setOf("group:s")).says())
        val again = ringing.declined().after(emptyList(), known = setOf("group:s")).after(listOf(sound))
        assertEquals("rings again for the next call", "ringing", again.says())
    }

    @Test fun `says why each person isn't in the call`() {
        val names = listOf("asha", "ben", "cy", "dee", "eli", "fay", "gus", "hal", "ida", "sam", "jo")
        val crew = names.map { Member(it, it, if (it == "ben") Status.Off else if (it == "cy") Status.Away else Status.On) }
        val group = Group("s", "Sound", 0, "sam", names - "jo")
        val statuses = mapOf(
            "ben" to "ringing", "cy" to "declined", "dee" to "declined", "eli" to "missed", "fay" to "busy", "gus" to "left",
            "hal" to "ringing",
        )
        val shift = ShiftState(crew = crew, calls = listOf(sound.copy(people = listOf("asha", "sam"), statuses = statuses)))
        fun shown(now: Long) = shift.absent(group, "sam", listOf("asha"), now).joinToString { "${it.id} ${it.why}" }
        val known = "ben OffShift, cy OutOfRange, dee Declined, eli NoAnswer, fay Busy, gus Left, hal Ringing"
        assertEquals("$known, ida Ringing", shown(now = 101_000))
        assertEquals("$known, ida NotJoined", shown(now = 110_000))
        val starting = shift.copy(calls = emptyList()).absent(group, "sam", emptyList(), 0)
        assertEquals(Absence.Ringing, starting.first { it.id == "asha" }.why)
    }

    @Test fun `stops when the call ends or this person joins`() {
        val ringing = ShiftState().after(listOf(sound))
        assertEquals("rings -, banner -", ringing.after(emptyList(), known = setOf("group:s")).shows())
        val joined = listOf(sound.copy(people = listOf("asha", "sam")))
        assertEquals("rings -, banner -", ringing.after(joined, known = setOf("group:s")).shows())
    }
}
