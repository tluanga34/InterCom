package app.intercomm

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** An app version that the server offers. */
class Release(val code: Int, val name: String, val size: Long)

data class UpdateState(
    /** Newer than this app, or null. */
    val release: Release? = null,
    /** Percent downloaded, or null when not downloading. */
    val progress: Int? = null,
    val error: String? = null,
)

/** Gets new versions of the app from the crew's own server, as there is no internet or app store. */
object Updates {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mutable = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = mutable

    suspend fun check(server: String) {
        if (state.value.progress != null) return
        try {
            val release = Backend.release(server)?.takeIf { it.code > BuildConfig.VERSION_CODE }
            mutable.update { it.copy(release = release) }
        } catch (_: IOException) { // Asks again later.
        } catch (_: RejectedException) { // An older server.
        }
    }

    /** Downloads the update and opens Android's installer, which accepts it only if it has the same signature. */
    fun install(context: Context, server: String) {
        val release = state.value.release ?: return
        if (state.value.progress != null) return
        if (CallService.state.value.inCall) return mutable.update { it.copy(error = "Leave the call first") }
        mutable.update { it.copy(progress = 0, error = null) }
        scope.launch {
            try {
                val folder = File(context.cacheDir, "update")
                val apk = File(folder, "intercomm-${release.code}.apk")
                if (apk.length() != release.size) {
                    folder.deleteRecursively() // Older versions.
                    folder.mkdirs()
                    val part = File(folder, "part")
                    Backend.download(server, "/intercomm.apk", part) { done ->
                        mutable.update { it.copy(progress = (done * 100 / release.size).toInt().coerceIn(0, 100)) }
                    }
                    if (part.length() != release.size || !part.renameTo(apk)) throw IOException("Incomplete download")
                }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
                // Deprecated, but unlike ACTION_VIEW it doesn't also offer other apps that open such files.
                @Suppress("DEPRECATION")
                context.startActivity(
                    Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                mutable.update { it.copy(progress = null) }
            } catch (_: Exception) { // No Wi-Fi, no space, or no installer.
                mutable.update { it.copy(progress = null, error = "The download failed. Try again.") }
            }
        }
    }
}
