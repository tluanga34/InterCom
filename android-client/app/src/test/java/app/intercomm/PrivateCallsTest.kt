package app.intercomm

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrivateCallsTest {
    private val sent = mutableListOf<JSONObject>()
    private val asha = "crew:asha"

    init {
        PrivateCalls.endShift()
        PrivateCalls.send = { sent.add(it) }
    }

    @After fun clear() = PrivateCalls.endShift()

    private fun server(json: String, inCallWith: String? = null) =
        PrivateCalls.received(JSONObject(json), inCallWith) { "Asha" }

    private fun call(id: String, incoming: Boolean, answered: Boolean) =
        """{"call":{"id":"$id","chat":"$asha","incoming":$incoming,"answered":$answered}}"""

    private fun ended(id: String, reason: String) = """{"call":null,"ended":{"id":"$id","reason":"$reason"}}"""

    @Test fun `calls, is answered, and the other person hangs up`() {
        PrivateCalls.callOrAnswer(asha)
        val id = sent.single().getString("id")
        assertEquals("call", sent.single().getString("type"))
        server(call(id, incoming = false, answered = false), asha)
        assertFalse(PrivateCalls.ring.value!!.answered)
        server(call(id, incoming = false, answered = true), asha)
        assertTrue(PrivateCalls.ring.value!!.answered)
        server(ended(id, "ended"), asha)
        assertNull(PrivateCalls.ring.value)
        assertEquals("Call ended", PrivateCalls.endedBecause)
    }

    @Test fun `says why a call failed`() {
        for ((reason, text) in mapOf("declined" to "Asha declined", "busy" to "Asha is on another private call")) {
            PrivateCalls.callOrAnswer(asha)
            server(ended(sent.last().getString("id"), reason), asha)
            assertEquals(text, PrivateCalls.endedBecause)
        }
    }

    @Test fun `rings, is answered here, and reports a missed call`() {
        assertNull(server(call("1", incoming = true, answered = false)))
        assertTrue(PrivateCalls.ring.value!!.isIncoming)
        PrivateCalls.callOrAnswer(asha)
        assertEquals("answer 1", sent.single().run { getString("type") + " " + getString("id") })
        assertEquals(asha, server(ended("1", "cancelled")))
        server(call("2", incoming = true, answered = false))
        assertNull("declined here", server(ended("2", "declined")))
    }

    @Test fun `a late ending doesn't touch the next call`() {
        server(call("2", incoming = true, answered = false))
        server(ended("1", "ended"))
        assertEquals("2", PrivateCalls.ring.value?.id)
    }

    @Test fun `ends again if the server missed it`() {
        server(call("1", incoming = true, answered = false))
        PrivateCalls.send = { false }
        PrivateCalls.end()
        assertNull(PrivateCalls.ring.value)
        PrivateCalls.send = { sent.add(it) }
        server(call("1", incoming = true, answered = false))
        assertNull(PrivateCalls.ring.value)
        assertEquals("end", sent.single().getString("type"))
    }

    @Test fun `ends an answered call that this app no longer knows`() {
        server(call("1", incoming = true, answered = true), inCallWith = null)
        assertNull(PrivateCalls.ring.value)
        assertEquals("end", sent.single().getString("type"))
    }

    @Test fun `out of range stops ringing but keeps an answered call`() {
        server(call("1", incoming = true, answered = false))
        PrivateCalls.lostConnection()
        assertNull(PrivateCalls.ring.value)
        server(call("1", incoming = true, answered = false)) // Back in time: it rings again.
        assertTrue(PrivateCalls.ring.value!!.isIncoming)
        server(call("1", incoming = true, answered = true), asha)
        PrivateCalls.lostConnection()
        assertTrue(PrivateCalls.ring.value!!.answered)
        server("""{"call":null}""", asha)
        assertNull(PrivateCalls.ring.value)
    }
}
