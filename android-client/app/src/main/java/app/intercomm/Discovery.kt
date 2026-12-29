package app.intercomm

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Finds the server by asking everything on the Wi-Fi. The backend's discovery.ts answers. */
object Discovery {
    private const val PORT = 7883
    private const val TRIES = 3
    private const val WAIT_MS = 700

    suspend fun find(context: Context, network: Network): String? = withContext(Dispatchers.IO) {
        val question = "intercomm?".toByteArray()
        try {
            DatagramSocket().use { socket ->
                network.bindSocket(socket)
                socket.broadcast = true
                socket.soTimeout = WAIT_MS
                repeat(TRIES) {
                    for (address in broadcastAddresses(context, network)) {
                        try {
                            socket.send(DatagramPacket(question, question.size, address, PORT))
                        } catch (_: IOException) { // Some routers and phones allow only one of the addresses.
                        }
                    }
                    try {
                        val reply = DatagramPacket(ByteArray(512), 512)
                        socket.receive(reply)
                        parseAnswer(String(reply.data, 0, reply.length))?.let { return@withContext it }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            }
        } catch (_: IOException) { // The Wi-Fi went away.
        }
        null
    }

    fun parseAnswer(text: String): String? = runCatching { JSONObject(text) }.getOrNull()
        ?.takeIf { it.optString("app") == "intercomm" }?.optString("address")?.takeIf(::isServerAddress)

    private fun broadcastAddresses(context: Context, network: Network): List<InetAddress> {
        val links = context.getSystemService(ConnectivityManager::class.java).getLinkProperties(network)?.linkAddresses
        val subnets = links.orEmpty().filter { it.address is Inet4Address }
            .map { broadcastOf(it.address as Inet4Address, it.prefixLength) }
        return subnets + InetAddress.getByAddress(ByteArray(4) { -1 })
    }

    fun broadcastOf(address: Inet4Address, prefix: Int): InetAddress {
        val ip = address.address.fold(0L) { all, byte -> (all shl 8) or (byte.toLong() and 0xFF) }
        val all = ip or (0xFFFFFFFFL ushr prefix)
        return InetAddress.getByAddress(ByteArray(4) { (all shr (24 - 8 * it)).toByte() })
    }
}
