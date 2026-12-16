package com.example.wear

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.sync.IncidentProtocol
import com.example.core.sync.TimerCommand
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WearIncidentStoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val timer get() = context.getSharedPreferences("pomodoro_sync_prefs", Context.MODE_PRIVATE)

    @Before fun reset() {
        context.getSharedPreferences(WearIncidentStore.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        timer.edit().clear().commit()
    }

    @Test fun watchRemembersCanonicalStatusesAndRejectsMalformedOrRegressiveDeliveries() {
        val first = WearIncidentStore(context)
        first.applyStatus("abc|PENDING_DETAIL")
        first.applyStatus("abc|OPEN")
        assertEquals("PENDING_DETAIL", first.status("abc"))
        first.applyStatus("abc|DISMISSED")
        first.applyStatus("def|CLOSED")
        val next = WearIncidentStore(context)
        next.applyStatus("abc|CLOSED")
        next.applyStatus("def|OPEN")
        assertEquals("DISMISSED", next.status("abc"))
        assertEquals("CLOSED", next.status("def"))
        for (value in listOf("abc", "abc|BAD", "|OPEN", "x|CLOSED|OPEN", "bad/id|OPEN")) {
            assertThrows(IllegalArgumentException::class.java) { next.applyStatus(value) }
        }
    }

    @Test fun alertsAreBoundToTheirSessionAndExpiryAndNeverResurrectFinishedEvents() {
        val store = WearIncidentStore(context)
        val alert = IncidentProtocol.Alert("a", "a", 12, 1000)
        assertEquals(alert, IncidentProtocol.alert(alert.encode().decodeToString()))
        assertTrue(store.canAlert(alert, panic = true, now = 1200))
        assertFalse(store.canAlert(alert, panic = true, now = 140000))
        timer.edit().putLong("timer_revision", 13).putString("session_id", "b").putString("state", "FOCUS").commit()
        assertFalse(store.canAlert(alert, panic = true, now = 1200))
        val warning = alert.copy(incidentId = "f", sessionId = "b")
        assertTrue(store.canAlert(warning, panic = false, now = 1200))
        store.applyStatus("f|CLOSED")
        assertFalse(store.canAlert(warning, panic = false, now = 1200))
        store.applyStatus("a|PENDING_DETAIL")
        assertFalse(store.canAlert(alert.copy(revision = 15), panic = true, now = 1200))
    }

    @Test fun newAndLegacyCommandsKeepTheirCaptureIdentityAcrossRetries() {
        val action = IncidentProtocol.panicAction(true, "event", 123)
        val command = TimerCommand("delivery", action, 11)
        val event = IncidentProtocol.panic(TimerCommand.decode(command.encode())!!, true)
        assertEquals("event", event.id)
        assertEquals(123L, event.capturedAt)
        assertEquals(event, IncidentProtocol.panic(command.copy(id = "retry"), true))
        assertEquals("delivery", IncidentProtocol.panic(command.copy(action = "TRIGGER_PANIC"), true, 100).id)
        assertThrows(IllegalArgumentException::class.java) { IncidentProtocol.panic(command, false) }
    }

    @Test fun lateSnapshotDoesNotReopenThePanicComplication() {
        timer.edit().putString("state", "PANIC_MODE").putString("session_id", "p").commit()
        assertEquals("PANIC_MODE", WearComplicationState.read(context).state)
        WearIncidentStore(context).applyStatus("p|PENDING_DETAIL")
        assertEquals("FOCUS", WearComplicationState.read(context).state)
        assertFalse(WearComplicationState.read(context).isRunning)
    }
}
