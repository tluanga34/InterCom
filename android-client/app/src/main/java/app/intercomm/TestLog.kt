package app.intercomm

import android.content.Context
import android.os.BatteryManager
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * CSV of events and a heartbeat each minute. A gap in heartbeats means the app was killed or frozen.
 * Pull it with: adb pull /sdcard/Android/data/app.intercomm/files/voice-test.csv
 */
class TestLog(context: Context) {
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val file = File(context.getExternalFilesDir(null) ?: context.filesDir, "voice-test.csv")

    @Synchronized
    fun add(event: String, detail: String = "") {
        val time = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)
        val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        try {
            file.appendText("$time,$level,$event,${detail.replace(Regex("[,\\r\\n]"), " ")}\n")
        } catch (_: IOException) {
            // The log must never break a call.
        }
    }
}
