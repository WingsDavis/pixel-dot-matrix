package com.example.wear

import android.content.Context
import android.content.SharedPreferences
import com.example.core.sync.IncidentProtocol

/** Only IDs and phone-confirmed outcomes are mirrored, never the user's notes. */
internal class WearIncidentStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val timer = context.getSharedPreferences("pomodoro_sync_prefs", Context.MODE_PRIVATE)

    fun status(id: String): String? = prefs.getString(id, null)

    fun observe(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(listener)

    fun stopObserving(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    fun applyStatus(raw: String): String = synchronized(prefs) {
        val (id, next) = IncidentProtocol.parseStatus(raw)
        val old = status(id)
        if (old == next || old in IncidentProtocol.terminal || old == "PENDING_DETAIL" && next == "OPEN") {
            return@synchronized id
        }
        if (!prefs.edit().putString(id, next).commit()) {
            prefs.edit().putString(id, old).commit()
            error("Could not store incident outcome")
        }
        id
    }

    fun canAlert(alert: IncidentProtocol.Alert, panic: Boolean, now: Long = System.currentTimeMillis()): Boolean {
        if (status(alert.incidentId)?.let { it != "OPEN" } == true) return false
        if (now - alert.createdAt !in -60_000L..120_000L) return false
        if (panic && alert.incidentId != alert.sessionId) return false
        if (timer.getLong("timer_revision", -1) >= alert.revision) {
            if (timer.getString("session_id", null) != alert.sessionId) return false
            if (panic != (timer.getString("state", null) == "PANIC_MODE")) return false
        }
        return true
    }

    companion object {
        const val PREFS = "incident_status_v1"
        const val EXTRA_ALERT = "incident_alert"
    }
}
