package com.example.adblockdns

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * VPN local que SOLO captura el trafico DNS.
 * Las consultas se reenvian a AdGuard DNS, que responde vacio (0.0.0.0 / REFUSED)
 * para dominios de anuncios y rastreadores.
 */
class AdBlockVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.example.adblockdns.START"
        const val ACTION_STOP = "com.example.adblockdns.STOP"

        // IP "falsa" que usamos como servidor DNS dentro del tunel
        private const val FAKE_DNS = "10.0.0.1"
        private val FAKE_DNS_BYTES = byteArrayOf(10, 0, 0, 1)

        // Servidores de AdGuard DNS (modo por defecto: bloquea anuncios y rastreadores)
        private val UPSTREAMS = arrayOf("94.140.14.14", "94.140.15.15")

        private const val PREFS = "adblock"

        /** Recuerda si el usuario dejo la proteccion activada (para el arranque automatico). */
        fun setEnabled(c: Context, value: Boolean) {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean("enabled", value).apply()
        }

        fun isEnabled(c: Context): Boolean =
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false)

        @Volatile
        var running = false
        val totalQueries = AtomicLong(0)
        val blockedQueries = AtomicLong(0)
    }

    private var tun: ParcelFileDescriptor? = null
    private var pool: ExecutorService? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            stopSelf()
            return START_NOT_STICKY
        }
        startVpn()
        return START_STICKY
    }

    override fun onRevoke() {
        stopVpn()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpn()
        super.onDestroy()
    }

    @Synchronized
    private fun startVpn() {
        if (running) return
        val pfd = Builder()
            .setSession("AdBlock DNS")
            .setMtu(1500)
            .setBlocking(true)
            .addAddress("10.0.0.2", 32)
            .addDnsServer(FAKE_DNS)
            .addRoute(FAKE_DNS, 32) // solo el DNS pasa por el tunel
            .establish()

        if (pfd == null) {
            stopSelf()
            return
        }
        tun = pfd
        running = true
        totalQueries.set(0)
        blockedQueries.set(0)

        val executor = Executors.newCachedThreadPool()
        pool = executor
        Thread { runLoop(pfd, executor) }.start()
    }

    @Synchronized
    private fun stopVpn() {
        running = false
        try {
            pool?.shutdownNow()
        } catch (e: Exception) {
        }
        pool = null
        try {
            tun?.close()
        } catch (e: Exception) {
        }
        tun = null
    }

    @Synchronized
    private fun stopIfCurrent(pfd: ParcelFileDescriptor) {
        if (tun === pfd) stopVpn()
    }

    private fun runLoop(pfd: ParcelFileDescriptor, executor: ExecutorService) {
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buffer = ByteArray(32767)
        try {
            while (running) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0) {
                    Thread.sleep(10)
                    continue
                }
                val packet = buffer.copyOf(n)
                executor.execute { handlePacket(packet, output) }
            }
        } catch (e: Exception) {
            // el tunel se cerro
        } finally {
            stopIfCurrent(pfd)
        }
    }

    private fun handlePacket(packet: ByteArray, output: FileOutputStream) {
        try {
            if (packet.size < 28) return
            if ((packet[0].toInt() shr 4) != 4) return // solo IPv4
            val ihl = (packet[0].toInt() and 0x0F) * 4
            if (packet[9].toInt() != 17) return // solo UDP
            if (!packet.copyOfRange(16, 20).contentEquals(FAKE_DNS_BYTES)) return
            if (packet.size < ihl + 8) return
            if (u16(packet, ihl + 2) != 53) return

            val clientPort = u16(packet, ihl)
            val udpLen = u16(packet, ihl + 4)
            val start = ihl + 8
            val end = ihl + udpLen
            if (udpLen < 8 || end > packet.size) return
            val query = packet.copyOfRange(start, end)

            val response = forward(query) ?: return
            totalQueries.incrementAndGet()
            if (isBlocked(response)) blockedQueries.incrementAndGet()

            val clientIp = packet.copyOfRange(12, 16)
            val out = buildResponse(clientIp, clientPort, response)
            synchronized(output) { output.write(out) }
        } catch (e: Exception) {
            // ignorar paquetes raros
        }
    }

    /** Envia la consulta a AdGuard (con fallback al servidor secundario). */
    private fun forward(query: ByteArray): ByteArray? {
        for (host in UPSTREAMS) {
            try {
                DatagramSocket().use { socket ->
                    protect(socket) // evita que el paquete vuelva a entrar en la VPN
                    socket.soTimeout = 4000
                    val addr = InetAddress.getByName(host)
                    socket.send(DatagramPacket(query, query.size, addr, 53))
                    val buf = ByteArray(4096)
                    val reply = DatagramPacket(buf, buf.size)
                    socket.receive(reply)
                    return buf.copyOf(reply.length)
                }
            } catch (e: Exception) {
                // probar el siguiente servidor
            }
        }
        return null
    }

    /** Aproximado: REFUSED, o una respuesta A/AAAA con direccion en ceros. */
    private fun isBlocked(r: ByteArray): Boolean {
        if (r.size < 12) return false
        if ((r[3].toInt() and 0x0F) == 5) return true
        if (u16(r, 6) == 0) return false
        return endsWithZeros(r, 4) || endsWithZeros(r, 16)
    }

    private fun endsWithZeros(r: ByteArray, addrLen: Int): Boolean {
        val s = r.size - (addrLen + 2)
        if (s < 12) return false
        if (r[s].toInt() != 0 || r[s + 1].toInt() != addrLen) return false
        for (i in s + 2 until r.size) if (r[i].toInt() != 0) return false
        return true
    }

    /** Construye un paquete IPv4/UDP de respuesta (desde 10.0.0.1:53 hacia el cliente). */
    private fun buildResponse(clientIp: ByteArray, clientPort: Int, dns: ByteArray): ByteArray {
        val total = 20 + 8 + dns.size
        val o = ByteArray(total)
        o[0] = 0x45
        put16(o, 2, total)
        put16(o, 6, 0x4000)
        o[8] = 64
        o[9] = 17
        System.arraycopy(FAKE_DNS_BYTES, 0, o, 12, 4)
        System.arraycopy(clientIp, 0, o, 16, 4)
        put16(o, 10, checksum(o, 20))

        put16(o, 20, 53)
        put16(o, 22, clientPort)
        put16(o, 24, 8 + dns.size)
        put16(o, 26, 0) // checksum UDP opcional en IPv4
        System.arraycopy(dns, 0, o, 28, dns.size)
        return o
    }

    private fun u16(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun put16(b: ByteArray, o: Int, v: Int) {
        b[o] = (v shr 8).toByte()
        b[o + 1] = v.toByte()
    }

    private fun checksum(b: ByteArray, len: Int): Int {
        var sum = 0
        var i = 0
        while (i < len) {
            sum += u16(b, i)
            i += 2
        }
        while ((sum shr 16) != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        return sum.inv() and 0xFFFF
    }
}
