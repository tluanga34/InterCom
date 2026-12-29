package app.intercomm

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter

private val ADDRESS = Regex("""[A-Za-z0-9.-]+:\d{1,5}""")

fun isServerAddress(text: String) = ADDRESS.matches(text)

/** Accepts an address as people type it. The port is optional. */
fun typedServerAddress(text: String): String? {
    val host = text.trim().removePrefix("http://").trimEnd('/')
    return (if (':' in host) host else "$host:8080").takeIf(::isServerAddress)
}

/** What a team's QR code holds: the server's address too, so joining works when the phone can't find it. */
data class JoinCode(val server: String, val token: String) {
    override fun toString() = "intercomm://join?server=$server&token=$token"

    /** One bit per square, without a margin. */
    fun toQr(): BitMatrix =
        QRCodeWriter().encode(toString(), BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))

    companion object {
        private val FORMAT = Regex("""intercomm://join\?server=([^&]+)&token=([A-Z0-9-]{4,20})""")

        /** Null for any other QR code. */
        fun parse(text: String): JoinCode? =
            FORMAT.matchEntire(text)?.destructured?.let { (server, token) -> JoinCode(server, token) }
                ?.takeIf { isServerAddress(it.server) }
    }
}
