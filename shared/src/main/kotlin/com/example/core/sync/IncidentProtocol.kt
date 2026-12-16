package com.example.core.sync

/** Keep the v2 command envelope. Retries identify a delivery, not the incident it affects. */
object IncidentProtocol {
    const val OUTCOME = "/incident/outcome"
    const val STATUS = "/incident/status"
    const val TRIGGER = "/panic/trigger"
    const val RESOLVE = "/panic/resolve"
    const val FRUSTRATION = "/panic/frustration"
    const val MARK = "/incident/mark"
    val terminal = setOf("DISMISSED", "CLOSED")
    val statuses = terminal + setOf("OPEN", "PENDING_DETAIL")

    fun validId(id: String) = WearCommandProtocol.validId(id) ||
        (id.startsWith("legacy-incident-v1:") && WearCommandProtocol.validId(id.substringAfter(':')))

    data class Panic(val id: String?, val capturedAt: Long?)

    fun panicAction(trigger: Boolean, id: String, capturedAt: Long): String {
        require(validId(id) && capturedAt > 0)
        return (if (trigger) "TRIGGER_PANIC" else "RESOLVE_PANIC") + "|$id|$capturedAt"
    }

    fun panic(command: TimerCommand, trigger: Boolean, createdAt: Long? = null): Panic {
        val parts = command.action.split('|')
        require(if (trigger) parts.first() in setOf("PANIC", "TRIGGER_PANIC") else parts.first() == "RESOLVE_PANIC")
        if (parts.size == 1) return Panic(command.id.takeIf { trigger }, createdAt?.takeIf { it > 0 })
        require(parts.size == 3 && validId(parts[1])) { "Invalid incident identity" }
        val time = requireNotNull(parts[2].toLongOrNull()?.takeIf { it > 0 }) { "Invalid incident time" }
        return Panic(parts[1], time)
    }

    fun status(id: String, value: String): String {
        require(validId(id) && value in statuses) { "Invalid incident status" }
        return "$id|$value"
    }

    fun parseStatus(raw: String): Pair<String, String> {
        val id = raw.substringBefore('|')
        val value = raw.substringAfter('|', "")
        status(id, value)
        return id to value
    }

    data class Alert(val incidentId: String, val sessionId: String, val revision: Long, val createdAt: Long) {
        fun encode() = "v1|$incidentId|$sessionId|$revision|$createdAt".toByteArray(Charsets.UTF_8)
    }

    fun alert(raw: String): Alert {
        val parts = raw.split('|')
        require(parts.size == 5 && parts[0] == "v1" && validId(parts[1]) && WearCommandProtocol.validId(parts[2]))
        return Alert(parts[1], parts[2], parts[3].toLong(), parts[4].toLong()).also {
            require(it.revision >= 0 && it.createdAt > 0)
        }
    }
}
