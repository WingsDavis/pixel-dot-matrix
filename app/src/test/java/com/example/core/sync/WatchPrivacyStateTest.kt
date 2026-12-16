package com.example.core.sync

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class WatchPrivacyStateTest {
    @Test fun noWatchOrMultipleWatchesNeverReceiveDestructiveRequests() = runTest {
        for (nodes in listOf(emptyList(), listOf("one", "two"))) {
            var requested = false
            val state = queryWatchPrivacy(WatchPrivacyReport.CLEAR_RECEIPTS, { nodes }) { _, _ ->
                requested = true
                byteArrayOf()
            }
            assertFalse(requested)
            assertEquals(nodes.size, state.connected)
            assertNull(state.report)
        }
    }

    @Test fun successfulActionRequiresValidWatchAcknowledgement() = runTest {
        val report = WatchPrivacyReport(SensorAccess.DENIED, SensorAccess.IDLE)
        val state = queryWatchPrivacy(WatchPrivacyReport.CLEAR_SAMPLE, { listOf("watch") }) { node, request ->
            assertEquals("watch", node)
            assertEquals(WatchPrivacyReport.CLEAR_SAMPLE, request.decodeToString())
            report.encode()
        }
        assertEquals(report, state.report)
        val invalid = queryWatchPrivacy(WatchPrivacyReport.CLEAR_SAMPLE, { listOf("watch") }) { _, _ ->
            "older version".toByteArray()
        }
        assertEquals(1, invalid.connected)
        assertNull(invalid.report)
    }
}
