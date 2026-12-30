package app.intercomm

import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JoinCodeTest {
    private val code = JoinCode("192.168.0.181:8080", "K7M2-QX4D")

    /** Draws the QR code as the invite screen does, then reads it as the camera would. */
    @Test fun `the camera reads the invite code`() {
        val qr = qrCode(code.toString())
        val scale = 6
        val margin = 40 // A dark screen around the white card, whose own margin is 2 squares.
        val card = (qr.width + 4) * scale
        val width = card + 2 * margin
        val stride = width + 16 // Cameras often pad each row.
        val picture = ByteArray(stride * width) { 20 }
        for (y in 0 until card) for (x in 0 until card) {
            val qx = x / scale - 2
            val qy = y / scale - 2
            val dark = qx in 0 until qr.width && qy in 0 until qr.height && qr[qx, qy]
            picture[(y + margin) * stride + x + margin] = if (dark) 20 else 230.toByte()
        }
        assertEquals(code, readQr(picture, stride, width, width)?.let(JoinCode::parse))
    }

    @Test fun `ignores other codes`() {
        assertEquals(code, JoinCode.parse(code.toString()))
        assertNull(JoinCode.parse("https://example.com"))
        assertNull(JoinCode.parse("intercomm://join?server=a/b:80&token=K7M2-QX4D"))
        assertNull(readQr(ByteArray(100 * 100), 100, 100, 100))
    }

    @Test fun `understands typed addresses`() {
        assertEquals("192.168.0.181:8080", typedServerAddress(" 192.168.0.181 "))
        assertEquals("192.168.0.181:9000", typedServerAddress("http://192.168.0.181:9000/"))
        assertNull(typedServerAddress("not an address"))
    }

    @Test fun `asks the whole network`() {
        fun broadcast(ip: String, prefix: Int) =
            Discovery.broadcastOf(InetAddress.getByName(ip) as Inet4Address, prefix).hostAddress
        assertEquals("192.168.0.255", broadcast("192.168.0.151", 24))
        assertEquals("10.0.3.255", broadcast("10.0.1.7", 22))
    }
}
