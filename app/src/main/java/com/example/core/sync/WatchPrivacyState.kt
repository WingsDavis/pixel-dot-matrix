package com.example.core.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

data class WatchPrivacyState(val connected: Int? = null, val report: WatchPrivacyReport? = null)

internal suspend fun queryWatchPrivacy(
    action: String,
    nodes: suspend () -> List<String>,
    request: suspend (String, ByteArray) -> ByteArray
): WatchPrivacyState {
    val connected = try {
        withTimeoutOrNull(5_000) { nodes() }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        null
    } ?: return WatchPrivacyState()
    // Never apply a destructive action to an arbitrary peer in a multi-watch setup.
    val node = connected.singleOrNull() ?: return WatchPrivacyState(connected.size)
    val report = try {
        withTimeoutOrNull(5_000) { WatchPrivacyReport.decode(request(node, action.toByteArray())) }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        null
    }
    return WatchPrivacyState(1, report)
}
