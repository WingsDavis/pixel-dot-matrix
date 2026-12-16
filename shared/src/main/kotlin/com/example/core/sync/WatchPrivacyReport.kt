package com.example.core.sync

enum class SensorAccess { UNAVAILABLE, DENIED, IDLE, ACTIVE }

/** A live request, not a retained DataItem. No samples, hardware identifiers or history. */
data class WatchPrivacyReport(val heart: SensorAccess, val steps: SensorAccess) {
    fun encode() = "v1|${heart.name}|${steps.name}".toByteArray(Charsets.UTF_8)

    companion object {
        const val PATH = "/pomodoro/privacy/v1"
        const val READ = "status"
        const val CLEAR_SAMPLE = "clear_sample"
        const val CLEAR_HAPTICS = "reset_haptics"
        const val CLEAR_RECEIPTS = "clear_receipts"

        fun decode(bytes: ByteArray): WatchPrivacyReport? {
            if (bytes.size !in 1..64) return null
            val fields = bytes.decodeToString().split('|')
            if (fields.size != 3 || fields[0] != "v1") return null
            return runCatching { WatchPrivacyReport(SensorAccess.valueOf(fields[1]), SensorAccess.valueOf(fields[2])) }.getOrNull()
        }
    }
}
