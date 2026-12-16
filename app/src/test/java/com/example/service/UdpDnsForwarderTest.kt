package com.example.service

import org.junit.Assert.*
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class UdpDnsForwarderTest {
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    @Test(timeout = 5000)
    fun protectsBeforeConnectingAndPreservesResponsesLargerThan1500Bytes() {
        val query = dnsQuery()
        val expected = dnsResponse(query, 4096)
        var protectedSocket: DatagramSocket? = null
        withStub({ socket, request ->
            assertArrayEquals(query, request.data.copyOf(request.length))
            socket.send(DatagramPacket(expected, expected.size, request.socketAddress))
        }) { upstream ->
            UdpDnsForwarder(upstream, protectSocket = {
                assertFalse(it.isConnected)
                protectedSocket = it
                true
            }).use { forwarder ->
                assertArrayEquals(expected, forwarder.forward(query))
            }
        }
        assertTrue(protectedSocket!!.isClosed)
    }

    @Test(timeout = 5000)
    fun ignoresWrongSourceMismatchedQuestionIdQrAndTruncatedResponses() {
        val query = dnsQuery()
        val expected = dnsResponse(query, 2048)
        withStub({ socket, request ->
            DatagramSocket(0, loopback).use { attacker ->
                val forged = DnsMessage.errorResponse(query, 3)!!
                attacker.send(DatagramPacket(forged, forged.size, request.socketAddress))
            }
            val invalid = listOf(
                dnsResponse(dnsQuery(id = 9)), dnsResponse(dnsQuery("wrong.example")),
                dnsResponse(dnsQuery(type = 28)), query, expected.copyOf(100), ByteArray(5),
                dnsResponse(query).apply { put16(size - 2, 3) }
            )
            invalid.forEach { socket.send(DatagramPacket(it, it.size, request.socketAddress)) }
            Thread.sleep(30)
            socket.send(DatagramPacket(expected, expected.size, request.socketAddress))
        }) { upstream ->
            UdpDnsForwarder(upstream, { true }).use {
                assertArrayEquals(expected, it.forward(query))
            }
        }
    }

    @Test(timeout = 5000)
    fun invalidPacketFloodDoesNotResetTheSingleDeadline() {
        val query = dnsQuery()
        withStub({ socket, request ->
            val wrong = dnsResponse(dnsQuery(id = 99))
            repeat(40) {
                socket.send(DatagramPacket(wrong, wrong.size, request.socketAddress))
                Thread.sleep(10)
            }
            val valid = dnsResponse(query)
            socket.send(DatagramPacket(valid, valid.size, request.socketAddress))
        }) { upstream ->
            UdpDnsForwarder(upstream, { true }, timeoutMillis = 100).use {
                assertNull(it.forward(query))
            }
        }
    }

    @Test(timeout = 5000)
    fun silentUpstreamTimesOutAndSocketIsClosed() {
        var captured: DatagramSocket? = null
        withStub({ _, _ -> }) { upstream ->
            UdpDnsForwarder(upstream, { captured = it; true }, timeoutMillis = 100).use {
                val start = System.nanoTime()
                assertNull(it.forward(dnsQuery()))
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                assertTrue("timeout elapsed $elapsedMs ms", elapsedMs in 50..1500)
            }
        }
        assertTrue(captured!!.isClosed)
    }

    @Test(timeout = 5000)
    fun failedProtectionSendsNothingAndIsNotTreatedAsSuccessfulForwarding() {
        DatagramSocket(0, loopback).use { server ->
            server.soTimeout = 100
            var captured: DatagramSocket? = null
            UdpDnsForwarder(InetSocketAddress(loopback, server.localPort), { captured = it; false }).use {
                try {
                    it.forward(dnsQuery())
                    fail("protect=false must fail")
                } catch (_: SocketProtectionException) { }
            }
            assertTrue(captured!!.isClosed)
            try {
                server.receive(DatagramPacket(ByteArray(512), 512))
                fail("Unprotected DNS traffic was sent")
            } catch (_: SocketTimeoutException) { }
        }
    }

    @Test(timeout = 5000)
    fun closeInterruptsPendingReceiveAndPreventsLaterQueries() {
        val received = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            withStub({ _, _ -> received.countDown() }) { upstream ->
                val forwarder = UdpDnsForwarder(upstream, { true })
                try {
                    val pending = executor.submit<ByteArray?> { forwarder.forward(dnsQuery()) }
                    assertTrue(received.await(1, TimeUnit.SECONDS))
                    forwarder.close()
                    assertNull(pending.get(1, TimeUnit.SECONDS))
                    assertNull(forwarder.forward(dnsQuery()))
                } finally {
                    forwarder.close()
                }
            }
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(1, TimeUnit.SECONDS))
        }
    }

    @Test
    fun rejectsInvalidQueriesWithoutOpeningAProtectedSocketAndBoundsTimeoutConfiguration() {
        val upstream = InetSocketAddress(loopback, 53)
        UdpDnsForwarder(upstream, { fail("Invalid query opened socket"); false }).use {
            assertNull(it.forward(ByteArray(11)))
            assertNull(it.forward(dnsResponse(dnsQuery())))
        }
        for (timeout in listOf(0, 3001, Int.MAX_VALUE)) {
            try {
                UdpDnsForwarder(upstream, { true }, timeout)
                fail("Unbounded timeout accepted")
            } catch (_: IllegalArgumentException) { }
        }
    }

    private fun withStub(
        respond: (DatagramSocket, DatagramPacket) -> Unit,
        test: (InetSocketAddress) -> Unit
    ) {
        DatagramSocket(0, loopback).use { socket ->
            socket.soTimeout = 2000
            val executor = Executors.newSingleThreadExecutor()
            try {
                val worker = executor.submit {
                    val packet = DatagramPacket(ByteArray(MAX_DNS_UDP_PAYLOAD), MAX_DNS_UDP_PAYLOAD)
                    socket.receive(packet)
                    respond(socket, packet)
                }
                test(InetSocketAddress(loopback, socket.localPort))
                worker.get(2, TimeUnit.SECONDS)
            } finally {
                socket.close()
                executor.shutdownNow()
                assertTrue(executor.awaitTermination(1, TimeUnit.SECONDS))
            }
        }
    }
}
