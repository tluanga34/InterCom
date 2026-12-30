package app.intercomm

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CrewToolsTest {
    private val crew = listOf("Asha", "Ravi", "Sam").map { Member(it, it, Status.On) }
    private val fire = Alert("1", "Asha", "Fire", 0)

    @Test fun `an alert shows until it is answered, but never to its sender`() {
        val shift = ShiftState(alerts = listOf(fire.copy(id = "2"), fire))
        assertNull(shift.alerting("Asha"))
        assertEquals("2", shift.alerting("Sam")?.id)
        val closed = shift.copy(alertReplies = mapOf("2" to Alert.SEEN))
        assertEquals("1", closed.alerting("Sam")?.id)
        assertNull(shift.copy(alerts = listOf(fire.copy(replies = mapOf("Sam" to Alert.SEEN)))).alerting("Sam"))
    }

    @Test fun `an answer is sent again until the server has it`() {
        val answered = ShiftState(alerts = listOf(fire), alertReplies = mapOf("1" to Alert.ON_IT))
        assertEquals(mapOf("1" to Alert.ON_IT), answered.unsentReplies("Sam"))
        fun known(reply: String) = answered.copy(alerts = listOf(fire.copy(replies = mapOf("Sam" to reply))))
        assertEquals(mapOf("1" to Alert.ON_IT), known(Alert.SEEN).unsentReplies("Sam"))
        assertEquals(emptyMap<String, String>(), known(Alert.ON_IT).unsentReplies("Sam"))
        assertEquals(emptyMap<String, String>(), known(Alert.ON_IT).copy(alertReplies = mapOf("1" to Alert.SEEN)).unsentReplies("Sam"))
    }

    @Test fun `says who is on it`() {
        fun line(vararg people: String) = fire.copy(replies = people.associateWith { Alert.ON_IT }).whoIsOnIt("Sam", crew)
        assertNull(line())
        assertEquals("Ravi is on it", line("Ravi"))
        assertEquals("You're on it", line("Sam"))
        assertEquals("You and Ravi are on it", line("Ravi", "Sam"))
    }

    @Test fun `a message is sent, delivered and then seen`() {
        val group = Group("s", "Sound", 0, "Sam", listOf("Sam", "Asha", "Ravi"))
        val message = Message("m", 5, "group:s", "Sam", "Hi", 0)
        fun status(marks: Marks) = marks.status(message, "Sam", group)
        assertEquals("Sent", status(Marks(got = mapOf("Asha" to 4L))))
        assertEquals("Delivered to 1 of 2", status(Marks(got = mapOf("Asha" to 5L))))
        assertEquals("Delivered", status(Marks(got = mapOf("Asha" to 5L, "Ravi" to 9L))))
        val read = Marks(reads = mapOf("group:s" to mapOf("Asha" to 6L)))
        assertEquals("Seen by 1 of 2", status(read))
        assertEquals("Ravi was added later", "Seen by everyone", status(read.copy(joined = mapOf("group:s" to mapOf("Ravi" to 5L)))))
        assertEquals("Seen", Marks(reads = mapOf("crew:Asha" to mapOf("Asha" to 5L))).status(message.copy(chat = "crew:Asha"), "Sam", null))
        assertEquals("Sent", read.status(message.copy(chat = "crew:Asha"), "Sam", null))
    }

    @Test fun `marks survive being saved, and take in changes`() {
        val marks = Marks(mapOf("Asha" to 4L), mapOf("group:s" to mapOf("Asha" to 3L)), mapOf("group:s" to mapOf("Ravi" to 2L)))
        assertEquals(marks, Marks.parse(JSONObject(marks.toJson().toString())))
        val later = marks.withGot(JSONObject("""{"crew":"Asha","seq":6}""")).withRead(JSONObject("""{"chat":"crew:Asha","crew":"Asha","seq":6}"""))
        assertEquals(6L, later.got["Asha"])
        assertEquals(setOf("group:s", "crew:Asha"), later.reads.keys)
    }

    @Test fun `a test call that never came has failed`() {
        val test = TestCall("t", due = 100_000)
        assertEquals(TestResult.Waiting, test.result(110_000))
        assertEquals(TestResult.DidNotRing, test.result(120_000))
        assertEquals(TestResult.Ringing, test.copy(rangAt = 100_500).result(120_000))
        assertEquals(TestResult.NotAnswered, test.copy(rangAt = 100_500).result(140_000))
        assertEquals(TestResult.Worked, test.copy(rangAt = 100_500, worked = true).result(9_000_000))
    }
}
