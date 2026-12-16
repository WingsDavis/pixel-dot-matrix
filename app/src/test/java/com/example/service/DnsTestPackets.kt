package com.example.service

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

internal val TEST_DNS_ADDRESS = byteArrayOf(10, 0, 0, 1)

internal fun dnsQuery(domain: String = "example.com", id: Int = 0x1234, type: Int = 1): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { out ->
        out.writeShort(id)
        out.writeShort(0x0110)
        out.writeShort(1)
        repeat(3) { out.writeShort(0) }
        if (domain.isNotEmpty()) domain.split('.').forEach { label ->
            val encoded = label.toByteArray(Charsets.US_ASCII)
            out.writeByte(encoded.size)
            out.write(encoded)
        }
        out.writeByte(0)
        out.writeShort(type)
        out.writeShort(1)
    }
    return bytes.toByteArray()
}

internal fun dnsResponse(query: ByteArray, size: Int = query.size): ByteArray {
    val response = query.copyOf(size)
    response.put16(2, 0x8190)
    response.put16(6, 0)
    response.put16(8, 0)
    response.put16(10, 0)
    if (size > query.size) {
        require(size >= query.size + 15)
        response.put16(10, 1)
        val offset = query.size
        response[offset] = 0 // OPT root owner, followed by a valid EDNS padding option.
        response.put16(offset + 1, 41)
        response.put16(offset + 3, 4096)
        response.put16(offset + 9, size - offset - 11)
        response.put16(offset + 11, 12)
        response.put16(offset + 13, size - offset - 15)
        for (index in offset + 15 until size) response[index] = 0
    }
    return response
}

internal fun ipv4Query(payload: ByteArray = dnsQuery(), optionBytes: Int = 0): ByteArray {
    require(optionBytes in 0..40 && optionBytes % 4 == 0)
    val headerLength = 20 + optionBytes
    val packet = ByteArray(headerLength + 8 + payload.size)
    packet[0] = (0x40 or (headerLength / 4)).toByte()
    packet.put16(2, packet.size)
    packet.put16(4, 0xbeef)
    packet.put16(6, 0x4000)
    packet[8] = 64
    packet[9] = 17
    byteArrayOf(10, 0, 0, 2).copyInto(packet, 12)
    TEST_DNS_ADDRESS.copyInto(packet, 16)
    for (offset in 20 until headerLength) packet[offset] = 1 // NOP IP options.
    packet.put16(headerLength, 42000)
    packet.put16(headerLength + 2, 53)
    packet.put16(headerLength + 4, payload.size + 8)
    payload.copyInto(packet, headerLength + 8)
    refreshPacketChecksums(packet)
    return packet
}

internal fun refreshPacketChecksums(packet: ByteArray) {
    val headerLength = (packet[0].toInt() and 15) * 4
    packet.put16(10, 0)
    packet.put16(10, testChecksum(packet.copyOfRange(0, headerLength)))
    packet.put16(headerLength + 6, 0)
    val checksum = testChecksum(udpChecksumBytes(packet))
    packet.put16(headerLength + 6, if (checksum == 0) 0xffff else checksum)
}

internal fun udpChecksumBytes(packet: ByteArray): ByteArray {
    val headerLength = (packet[0].toInt() and 15) * 4
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { out ->
        out.write(packet, 12, 8)
        out.writeByte(0)
        out.writeByte(17)
        out.writeShort(packet.size - headerLength)
        out.write(packet, headerLength, packet.size - headerLength)
    }
    return bytes.toByteArray()
}

// Independent per-word folding checks the production checksum implementation.
internal fun testChecksum(bytes: ByteArray): Int {
    var sum = 0
    for (index in bytes.indices step 2) {
        val word = ((bytes[index].toInt() and 255) shl 8) or
            (if (index + 1 < bytes.size) bytes[index + 1].toInt() and 255 else 0)
        sum += word
        sum = (sum and 65535) + (sum ushr 16)
    }
    sum = (sum and 65535) + (sum ushr 16)
    return sum xor 65535
}
