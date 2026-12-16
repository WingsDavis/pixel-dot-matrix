package com.example.service

import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress

internal class SocketProtectionException : IOException("The DNS upstream socket could not be protected from the VPN.")

internal class UdpDnsForwarder(
    private val upstream: InetSocketAddress,
    private val protectSocket: (DatagramSocket) -> Boolean,
    private val timeoutMillis: Int = 3000
) : Closeable {
    private val lock = Any()
    private val sockets = mutableSetOf<DatagramSocket>()
    private var closed = false

    init {
        require(upstream.address is Inet4Address && upstream.port in 1..65535)
        require(timeoutMillis in 1..3000)
    }

    fun forward(query: ByteArray): ByteArray? {
        if (DnsMessage.parseQuery(query) == null) return null
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        try {
            DatagramSocket().use { socket ->
                synchronized(lock) {
                    if (closed) return null
                    sockets += socket
                }
                try {
                    if (!protectSocket(socket)) throw SocketProtectionException()
                    // A connected UDP socket only accepts the configured upstream IP and port.
                    socket.connect(upstream)
                    socket.send(DatagramPacket(query, query.size))
                    val buffer = ByteArray(MAX_DNS_UDP_PAYLOAD)
                    while (!socket.isClosed) {
                        val remaining = deadline - System.nanoTime()
                        if (remaining <= 0) return null
                        socket.soTimeout = ((remaining + 999_999) / 1_000_000).toInt()
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        val response = buffer.copyOf(packet.length)
                        if (packet.socketAddress == upstream && DnsMessage.matchesResponse(query, response)) return response
                    }
                } finally {
                    synchronized(lock) { sockets -= socket }
                }
            }
        } catch (error: SocketProtectionException) {
            throw error
        } catch (_: IOException) {
            // A timeout or unreachable upstream is a query failure, not a fabricated answer.
        }
        return null
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            sockets.forEach { it.close() }
            sockets.clear()
        }
    }
}
