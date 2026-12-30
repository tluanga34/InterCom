package app.intercomm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.delay

/** Plays the phone's own ringtone and vibrates, following its silent and vibrate modes, until cancelled. */
suspend fun ringPhone(context: Context): Nothing {
    val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    val tone = RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
    tone?.audioAttributes = attributes
    val mode = context.getSystemService(AudioManager::class.java).ringerMode
    @Suppress("DEPRECATION") // The replacements need Android 12 and 13.
    val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    try {
        @Suppress("DEPRECATION")
        if (mode != AudioManager.RINGER_MODE_SILENT) {
            vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 1000, 1000), 0), attributes)
        }
        while (true) {
            if (mode == AudioManager.RINGER_MODE_NORMAL && tone?.isPlaying == false) tone.play()
            delay(500)
        }
    } finally {
        tone?.stop()
        vibrator.cancel()
    }
}
