package com.example.data.repository

import androidx.room.withTransaction
import com.example.core.sync.IncidentProtocol
import com.example.data.database.AppDatabase
import com.example.data.entity.IncidentStatus
import com.example.data.entity.PanicLogEntity
import com.example.data.entity.SyncOutboxEntity
import java.util.UUID

/** Phone owns the first committed terminal outcome. Notes and task names never enter the outbox. */
internal class IncidentRepository(private val database: AppDatabase) {
    private val rows = database.panicDao()
    private val outbox = database.syncOutboxDao()

    suspend fun capture(event: PanicLogEntity, alert: IncidentProtocol.Alert? = null) = database.withTransaction {
        require(IncidentProtocol.validId(event.incidentId) && event.timestamp > 0)
        require(alert == null || alert.incidentId == event.incidentId)
        val inserted = rows.insertIncidentIfAbsent(event) != -1L
        val saved = checkNotNull(rows.getByIncidentId(event.incidentId))
        require(saved.incidentType == event.incidentType) { "Incident identity belongs to another event" }
        if (inserted && alert != null) {
            val path = if (saved.incidentType == "PANIC") IncidentProtocol.TRIGGER else IncidentProtocol.FRUSTRATION
            queue(path, alert.encode(), "incident-alert-${saved.incidentId}")
        }
        queueStatus(saved)
        saved
    }

    suspend fun resolve(id: String, steps: Int, capturedAt: Long? = null): PanicLogEntity = database.withTransaction {
        // A watch recovery can arrive before its trigger. Persist the outcome so late delivery cannot reopen it.
        val previous = rows.getByIncidentId(id) ?: run {
            val time = requireNotNull(capturedAt) { "Unknown panic incident" }
            val event = PanicLogEntity(incidentId = id, sourceDevice = "WEAR", timestamp = time)
            rows.insertIncidentIfAbsent(event)
            checkNotNull(rows.getByIncidentId(id))
        }
        require(previous.incidentType == "PANIC")
        val saved = if (previous.incidentStatus == IncidentStatus.OPEN) previous.copy(
            stepsTaken = maxOf(previous.stepsTaken, steps), resolvedAt = maxOf(previous.timestamp, System.currentTimeMillis()),
            incidentStatus = IncidentStatus.PENDING_DETAIL
        ).also { rows.updatePanicLog(it) } else previous
        queueStatus(saved)
        saved
    }

    suspend fun finish(id: String, outcome: String, details: PanicLogEntity? = null, fromWatch: Boolean = false) =
        database.withTransaction {
            val current = checkNotNull(rows.getByIncidentId(id)) { "Incident no longer exists" }
            require(outcome in IncidentProtocol.terminal)
            if (fromWatch) require(current.incidentType == "FRUSTRATION") { "Unexpected watch outcome" }
            val canFinish = IncidentStatus.canTransition(current.incidentStatus, outcome)
            val saved = current.copy(
                incidentStatus = if (canFinish) outcome else current.incidentStatus,
                resolvedAt = current.resolvedAt ?: maxOf(current.timestamp, System.currentTimeMillis()),
                targetApp = if (details == null) current.targetApp else details.targetApp,
                triggerReason = if (details == null) current.triggerReason else details.triggerReason,
                forensicNotes = if (details == null) current.forensicNotes else details.forensicNotes
            )
            rows.updatePanicLog(saved)
            queueStatus(saved)
            saved
        }

    private suspend fun queueStatus(event: PanicLogEntity) {
        if (!IncidentProtocol.validId(event.incidentId)) return // Imported phone-only identifiers.
        if (event.incidentStatus != IncidentStatus.OPEN) {
            outbox.deletePendingByCoalesceKey("incident-alert-${event.incidentId}")
        }
        queue(IncidentProtocol.STATUS, IncidentProtocol.status(event.incidentId, event.incidentStatus).toByteArray(),
            "incident-status-${event.incidentId}")
    }

    private suspend fun queue(path: String, payload: ByteArray, key: String) {
        outbox.deletePendingByCoalesceKey(key)
        outbox.upsert(SyncOutboxEntity(UUID.randomUUID().toString(), path, payload, key))
    }
}
