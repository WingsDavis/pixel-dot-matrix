package com.example.service

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class DnsPacketCodecTest {
    @Test
    fun readsAsciiIdnAndServiceLabelsWithoutLossyUnicodeDecoding() {
        val question = DnsMessage.parseQuery(dnsQuery("XN--BCHER-KVA.Example", type = 28))!!
        assertEquals("xn--bcher-kva.example", question.domain)
        assertEquals(28, question.type)
        assertEquals(1, question.dnsClass)
        assertEquals("_https._tcp.example", DnsMessage.parseQuery(dnsQuery("_https._tcp.example"))!!.domain)
        assertEquals("", DnsMessage.parseQuery(dnsQuery(""))!!.domain)
        val nonAscii = dnsQuery().apply { this[13] = 0xc3.toByte() }
        assertNull(DnsMessage.parseQuery(nonAscii))
        assertNull(DnsMessage.parseQuery(dnsQuery().apply { this[13] = '.'.code.toByte() }))
    }

    @Test
    fun rejectsMalformedOrUnsupportedQuestionsAndAllTruncatedPrefixes() {
        val query = dnsQuery()
        for (length in 0 until query.size) assertNull("prefix $length", DnsMessage.parseQuery(query.copyOf(length)))
        val mutations: List<(ByteArray) -> Unit> = listOf(
            { it.put16(2, 0x8110) }, { it.put16(2, 0x0910) }, { it.put16(2, 0x0310) },
            { it.put16(2, 0x0150) }, { it.put16(2, 0x0113) }, { it.put16(4, 0) },
            { it.put16(4, 2) }, { it.put16(6, 1) }, { it.put16(8, 1) }, { it.put16(10, 1) },
            { it[12] = 64 }, { it[12] = 0xc0.toByte(); it[13] = 12 },
            { it.put16(it.size - 4, 0) }, { it.put16(it.size - 2, 0) }
        )
        mutations.forEachIndexed { index, change ->
            assertNull("mutation $index", DnsMessage.parseQuery(query.copyOf().apply(change)))
        }
        assertNull(DnsMessage.parseQuery(query + byteArrayOf(0)))
        assertNull(DnsMessage.parseQuery(dnsQuery(List(4) { "a".repeat(63) }.joinToString("."))))
    }

    @Test
    fun validatesResponsesTransactionQuestionQrAndRecordFraming() {
        val query = dnsQuery()
        assertTrue(DnsMessage.matchesResponse(query, dnsResponse(query)))
        assertTrue(DnsMessage.matchesResponse(query, dnsResponse(dnsQuery("EXAMPLE.COM"))))
        assertTrue(DnsMessage.matchesResponse(query, dnsResponse(query, 4096)))
        assertFalse(DnsMessage.matchesResponse(query, dnsResponse(dnsQuery(id = 8))))
        assertFalse(DnsMessage.matchesResponse(query, dnsResponse(dnsQuery("different.com"))))
        assertFalse(DnsMessage.matchesResponse(query, dnsResponse(dnsQuery(type = 28))))
        assertFalse(DnsMessage.matchesResponse(query, dnsResponse(query).apply { put16(size - 2, 3) }))
        assertFalse(DnsMessage.matchesResponse(query, query))
        assertFalse(DnsMessage.matchesResponse(query, dnsResponse(query, 4096).copyOf(4095)))
        assertFalse(DnsMessage.matchesResponse(query, dnsResponse(query).apply { put16(6, 1) }))
        // A complete TC response can be relayed, but no TCP fallback is implemented.
        assertTrue(DnsMessage.matchesResponse(query, dnsResponse(query).apply { put16(2, 0x8390) }))
    }

    @Test
    fun validatesCompressedResourceOwnersAndRejectsCyclesOrBadPointers() {
        val query = dnsQuery()
        val answer = dnsResponse(query).copyOf(query.size + 16).apply {
            put16(6, 1)
            put16(query.size, 0xc00c)
            put16(query.size + 2, 1)
            put16(query.size + 4, 1)
            put16(query.size + 10, 4)
            byteArrayOf(1, 2, 3, 4).copyInto(this, query.size + 12)
        }
        assertTrue(DnsMessage.matchesResponse(query, answer))
        assertFalse(DnsMessage.matchesResponse(query, answer.copyOf().apply { put16(query.size, 0xc000) }))
        assertFalse(DnsMessage.matchesResponse(query, answer.copyOf().apply { put16(query.size, 0xc000 or query.size) }))
        assertFalse(DnsMessage.matchesResponse(query, answer.copyOf().apply { put16(query.size + 10, 5) }))
    }

    @Test
    fun nxdomainAndServfailEchoQuestionAndDropAdditionalRecords() {
        val base = dnsQuery()
        val query = dnsResponse(base, 100).apply { put16(2, 0x0130) }
        for (code in listOf(2, 3)) {
            val response = DnsMessage.errorResponse(query, code)!!
            assertEquals(base.size, response.size)
            assertEquals(base.u16(0), response.u16(0))
            assertEquals(0x8190 or code, response.u16(2))
            assertEquals(1, response.u16(4))
            assertEquals(0, response.u16(6) + response.u16(8) + response.u16(10))
            assertArrayEquals(base.copyOfRange(12, base.size), response.copyOfRange(12, response.size))
            assertTrue(DnsMessage.matchesResponse(query, response))
        }
    }

    @Test
    fun parsesIpv4OptionsAndOptionalIpv4UdpChecksum() {
        for (options in listOf(0, 4, 40)) {
            val packet = ipv4Query(optionBytes = options)
            val parsed = Ipv4UdpDnsPacket.parse(packet, TEST_DNS_ADDRESS)!!
            assertEquals(42000, parsed.sourcePort)
            assertArrayEquals(dnsQuery(), parsed.payload)
            packet.put16(20 + options + 6, 0)
            assertNotNull(Ipv4UdpDnsPacket.parse(packet, TEST_DNS_ADDRESS))
        }
    }

    @Test
    fun rejectsInvalidIpUdpHeadersFragmentsLengthsChecksumsAndNonDns() {
        val packet = ipv4Query()
        for (length in 0 until packet.size) assertNull(Ipv4UdpDnsPacket.parse(packet.copyOf(length), TEST_DNS_ADDRESS))
        val mutations: List<(ByteArray) -> Unit> = listOf(
            { it[0] = 0x65 }, { it[0] = 0x44 }, { it[0] = 0x4f },
            { it.put16(2, it.size - 1) }, { it.put16(2, it.size + 1) },
            { it.put16(6, 0x2000); refreshPacketChecksums(it) },
            { it.put16(6, 1); refreshPacketChecksums(it) },
            { it.put16(6, 0x8000); refreshPacketChecksums(it) },
            { it[9] = 6; refreshPacketChecksums(it) }, { it[8] = 0; refreshPacketChecksums(it) },
            { it[16] = 8; refreshPacketChecksums(it) }, { it.put16(20, 0); refreshPacketChecksums(it) },
            { it.put16(22, 5353); refreshPacketChecksums(it) },
            { it.put16(24, 8); refreshPacketChecksums(it) },
            { it.put16(24, it.u16(24) + 1); refreshPacketChecksums(it) },
            { it[10] = (it[10].toInt() xor 1).toByte() },
            { it[26] = (it[26].toInt() xor 1).toByte() },
            { it[29] = (it[29].toInt() xor 1).toByte() }
        )
        mutations.forEachIndexed { index, change ->
            assertNull("mutation $index", Ipv4UdpDnsPacket.parse(packet.copyOf().apply(change), TEST_DNS_ADDRESS))
        }
        assertNull(Ipv4UdpDnsPacket.parse(packet + byteArrayOf(0), TEST_DNS_ADDRESS))
        assertNull(Ipv4UdpDnsPacket.parse(ipv4Query(dnsResponse(dnsQuery())), TEST_DNS_ADDRESS))
    }

    @Test
    fun buildsSwappedResponseWithValidOddLengthIpAndUdpChecksums() {
        val parsed = Ipv4UdpDnsPacket.parse(ipv4Query(), TEST_DNS_ADDRESS)!!
        val payload = DnsMessage.errorResponse(parsed.payload, 3)!!
        val response = parsed.buildUdpResponse(payload)
        assertEquals(1, payload.size % 2)
        assertEquals(20 + 8 + payload.size, response.size)
        assertEquals(response.size, response.u16(2))
        assertArrayEquals(TEST_DNS_ADDRESS, response.copyOfRange(12, 16))
        assertArrayEquals(parsed.sourceAddress, response.copyOfRange(16, 20))
        assertEquals(53, response.u16(20))
        assertEquals(42000, response.u16(22))
        assertEquals(response.size - 20, response.u16(24))
        assertEquals(0, testChecksum(response.copyOfRange(0, 20)))
        assertEquals(0, testChecksum(udpChecksumBytes(response)))
        assertArrayEquals(payload, response.copyOfRange(28, response.size))
    }

    @Test
    fun supportsFullIpv4UdpPayloadAndEncodesComputedZeroChecksumAsFFFF() {
        val parsed = Ipv4UdpDnsPacket.parse(ipv4Query(), TEST_DNS_ADDRESS)!!
        val payload = dnsResponse(dnsQuery(), MAX_DNS_UDP_PAYLOAD)
        assertTrue(DnsMessage.matchesResponse(parsed.payload, payload))
        val response = parsed.buildUdpResponse(payload)
        assertEquals(65535, response.size)
        assertEquals(0, testChecksum(udpChecksumBytes(response)))
        val zero = dnsResponse(dnsQuery(id = 0))
        zero.put16(0, parsed.buildUdpResponse(zero).u16(26))
        assertEquals(0xffff, parsed.buildUdpResponse(zero).u16(26))
        try {
            parsed.buildUdpResponse(ByteArray(MAX_DNS_UDP_PAYLOAD + 1))
            fail("Oversized response accepted")
        } catch (_: IllegalArgumentException) { }
    }

    @Test(timeout = 3000)
    fun randomAndTruncatedInputsDoNotThrow() {
        val random = Random(18)
        repeat(2000) {
            val bytes = ByteArray(random.nextInt(300)).also { random.nextBytes(it) }
            DnsMessage.parseQuery(bytes)
            DnsMessage.matchesResponse(dnsQuery(), bytes)
            Ipv4UdpDnsPacket.parse(bytes, TEST_DNS_ADDRESS)
        }
    }
}
