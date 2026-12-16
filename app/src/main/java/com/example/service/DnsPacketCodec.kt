package com.example.service

import java.util.Locale

internal const val MAX_DNS_UDP_PAYLOAD = 65507

internal data class DnsQuestion(
    val domain: String,
    val type: Int,
    val dnsClass: Int,
    val endOffset: Int
)

internal object DnsMessage {
    fun parseQuery(message: ByteArray): DnsQuestion? = parse(message, response = false)

    fun matchesResponse(query: ByteArray, response: ByteArray): Boolean {
        val expected = parseQuery(query) ?: return false
        val actual = parse(response, response = true) ?: return false
        return query.u16(0) == response.u16(0) && expected.domain == actual.domain &&
            expected.type == actual.type && expected.dnsClass == actual.dnsClass
    }

    fun errorResponse(query: ByteArray, responseCode: Int): ByteArray? {
        require(responseCode in 1..15)
        val question = parseQuery(query) ?: return null
        return query.copyOf(question.endOffset).apply {
            // Echo RD/CD, advertise recursion, but never claim authenticated or authoritative data.
            put16(2, 0x8080 or (query.u16(2) and 0x0110) or responseCode)
            put16(6, 0)
            put16(8, 0)
            put16(10, 0)
        }
    }

    private fun parse(message: ByteArray, response: Boolean): DnsQuestion? {
        if (message.size !in 12..MAX_DNS_UDP_PAYLOAD) return null
        val flags = message.u16(2)
        if ((flags and 0x8000 != 0) != response || flags and 0x7840 != 0) return null
        if (message.u16(4) != 1) return null
        if (!response && (flags and 0xfecf != 0 || message.u16(6) != 0 || message.u16(8) != 0)) return null
        // The sole question has no preceding name to which it can legally compress.
        val name = readName(message, 12, question = true) ?: return null
        if (name.endOffset + 4 > message.size) return null
        val question = DnsQuestion(name.domain, message.u16(name.endOffset), message.u16(name.endOffset + 2), name.endOffset + 4)
        if (question.type == 0 || question.dnsClass == 0) return null

        var offset = question.endOffset
        val records = message.u16(6) + message.u16(8) + message.u16(10)
        if (records > (message.size - offset) / 11) return null
        repeat(records) {
            val owner = readName(message, offset, question = false) ?: return null
            offset = owner.endOffset
            if (offset + 10 > message.size) return null
            val dataLength = message.u16(offset + 8)
            offset += 10
            if (dataLength > message.size - offset) return null
            offset += dataLength
        }
        return question.takeIf { offset == message.size }
    }

    private data class Name(val domain: String, val endOffset: Int)

    private fun readName(message: ByteArray, start: Int, question: Boolean): Name? {
        var offset = start
        var end = -1
        var wireLength = 1
        val labels = mutableListOf<String>()
        // Bound compression traversal, including malicious pointer/label cycles.
        repeat(128) {
            if (offset >= message.size) return null
            val length = message[offset].toInt() and 0xff
            if (length and 0xc0 == 0xc0) {
                if (question || offset + 1 >= message.size) return null
                val target = ((length and 0x3f) shl 8) or (message[offset + 1].toInt() and 0xff)
                if (target < 12 || target >= offset) return null
                if (end < 0) end = offset + 2
                offset = target
            } else {
                if (length and 0xc0 != 0) return null
                offset++
                if (length == 0) return Name(labels.joinToString("."), if (end < 0) offset else end)
                wireLength += length + 1
                if (wireLength > 255 || length > message.size - offset) return null
                if (question) {
                    // IDNs must be ASCII A-labels (xn--...), not lossy decoded UTF-8.
                    // Underscores remain valid for service-discovery questions.
                    for (index in offset until offset + length) {
                        val char = message[index].toInt() and 0xff
                        if (char !in 65..90 && char !in 97..122 && char !in 48..57 && char != 45 && char != 95) return null
                    }
                    labels += String(message, offset, length, Charsets.US_ASCII).lowercase(Locale.ROOT)
                }
                offset += length
            }
        }
        return null
    }
}

internal data class Ipv4UdpDnsPacket(
    val sourceAddress: ByteArray,
    val destinationAddress: ByteArray,
    val sourcePort: Int,
    val payload: ByteArray
) {
    fun buildUdpResponse(dnsPayload: ByteArray): ByteArray {
        require(dnsPayload.size <= MAX_DNS_UDP_PAYLOAD)
        val udpLength = 8 + dnsPayload.size
        return ByteArray(20 + udpLength).apply {
            this[0] = 0x45
            put16(2, size)
            this[8] = 64
            this[9] = 17
            destinationAddress.copyInto(this, 12)
            sourceAddress.copyInto(this, 16)
            put16(10, internetChecksum(this, 0, 20))
            put16(20, 53)
            put16(22, sourcePort)
            put16(24, udpLength)
            dnsPayload.copyInto(this, 28)
            val checksum = internetChecksum(this, 20, udpLength, udpPseudoHeaderSum(this, udpLength))
            put16(26, if (checksum == 0) 0xffff else checksum)
        }
    }

    companion object {
        fun parse(packet: ByteArray, localDnsAddress: ByteArray): Ipv4UdpDnsPacket? {
            if (packet.size !in 40..65535 || localDnsAddress.size != 4) return null
            if ((packet[0].toInt() and 0xf0) != 0x40) return null
            val headerLength = (packet[0].toInt() and 0x0f) * 4
            if (headerLength < 20 || headerLength + 20 > packet.size || packet.u16(2) != packet.size) return null
            if (packet[9].toInt() and 0xff != 17 || packet[8] == 0.toByte()) return null
            // Reject reserved flags, MF, and nonzero fragment offsets; DF is allowed.
            if (packet.u16(6) and 0xbfff != 0 || internetChecksum(packet, 0, headerLength) != 0) return null
            if (!(12 until 16).all { packet[it + 4] == localDnsAddress[it - 12] }) return null
            val udpLength = packet.u16(headerLength + 4)
            if (udpLength < 20 || udpLength != packet.size - headerLength) return null
            if (packet.u16(headerLength) == 0 || packet.u16(headerLength + 2) != 53) return null
            if (packet.u16(headerLength + 6) != 0 &&
                internetChecksum(packet, headerLength, udpLength, udpPseudoHeaderSum(packet, udpLength)) != 0) return null
            val payload = packet.copyOfRange(headerLength + 8, packet.size)
            if (DnsMessage.parseQuery(payload) == null) return null
            return Ipv4UdpDnsPacket(packet.copyOfRange(12, 16), packet.copyOfRange(16, 20), packet.u16(headerLength), payload)
        }
    }
}

private fun udpPseudoHeaderSum(packet: ByteArray, udpLength: Int): Long =
    packet.u16(12).toLong() + packet.u16(14) + packet.u16(16) + packet.u16(18) + 17 + udpLength

private fun internetChecksum(data: ByteArray, offset: Int, length: Int, initial: Long = 0): Int {
    var sum = initial
    var index = offset
    while (index < offset + length) {
        val high = data[index].toInt() and 0xff
        val low = if (index + 1 < offset + length) data[index + 1].toInt() and 0xff else 0
        sum += (high shl 8) or low
        index += 2
    }
    while (sum ushr 16 != 0L) sum = (sum and 0xffff) + (sum ushr 16)
    return sum.inv().toInt() and 0xffff
}

internal fun ByteArray.u16(offset: Int): Int =
    ((this[offset].toInt() and 0xff) shl 8) or (this[offset + 1].toInt() and 0xff)

internal fun ByteArray.put16(offset: Int, value: Int) {
    this[offset] = (value ushr 8).toByte()
    this[offset + 1] = value.toByte()
}
