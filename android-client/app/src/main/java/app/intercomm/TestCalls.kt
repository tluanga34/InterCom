package app.intercomm

import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/** A call from the server that checks whether this phone rings while it's locked. Times are times of day. */
data class TestCall(
    val id: String, val due: Long, val rangAt: Long = 0, val locked: Boolean = false, val worked: Boolean = false,
)

enum class TestResult { Waiting, Ringing, Worked, NotAnswered, DidNotRing }

const val TEST_RING_MS = 30_000L
/** How late the ringing may be. */
private const val LATE_MS = 15_000L

fun TestCall.result(now: Long) = when {
    worked -> TestResult.Worked
    rangAt != 0L -> if (now - rangAt < TEST_RING_MS) TestResult.Ringing else TestResult.NotAnswered
    now < due + LATE_MS -> TestResult.Waiting
    else -> TestResult.DidNotRing
}

/** The last test, which is kept in case the phone closes the app meanwhile. */
object TestCalls {
    private val mutable = MutableStateFlow<TestCall?>(null)
    val last: StateFlow<TestCall?> = mutable
    private val mutableRinging = MutableStateFlow(false)
    val ringing: StateFlow<Boolean> = mutableRinging

    fun load(settings: Settings) {
        if (mutable.value == null) mutable.value = settings.testCall
    }

    private fun save(settings: Settings, test: TestCall?) {
        settings.testCall = test
        mutable.value = test
    }

    /** Returns false without a connection. */
    fun start(settings: Settings, seconds: Int): Boolean {
        val test = TestCall(UUID.randomUUID().toString(), System.currentTimeMillis() + seconds * 1000)
        val asked = ShiftService.send(JSONObject().put("type", "test-call").put("id", test.id).put("seconds", seconds))
        if (asked) save(settings, test)
        return asked
    }

    fun cancel(settings: Settings) {
        ShiftService.send(JSONObject().put("type", "test-cancel"))
        save(settings, null)
    }

    /** The server's call has arrived. Ignores one that was cancelled. */
    fun rang(settings: Settings, id: String, locked: Boolean) {
        load(settings)
        val test = mutable.value?.takeIf { it.id == id && it.rangAt == 0L } ?: return
        save(settings, test.copy(rangAt = System.currentTimeMillis(), locked = locked))
        mutableRinging.value = true
    }

    fun worked(settings: Settings) {
        mutable.value?.let { save(settings, it.copy(worked = true)) }
        stopRinging()
    }

    fun stopRinging() {
        mutableRinging.value = false
    }
}
