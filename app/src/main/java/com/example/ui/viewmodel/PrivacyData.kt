package com.example.ui.viewmodel

import com.example.core.sync.WatchPrivacyReport

enum class PrivacyData(val title: String, val detail: String, val watchAction: String? = null) {
    SESSIONS("Delete session history", "Removes saved sessions and their task names from this phone. A running session can create new history."),
    INCIDENTS("Delete incident history", "Removes phone incidents, notes and queued incident messages. Watch receipts and unsynced watch actions are separate."),
    TASKS("Delete all tasks", "Removes this phone's queue and selection. Names saved in sessions and incidents stay in those histories."),
    TIMER("Reset timer and daily target", "Restores default durations, cadence, alerts and daily goal. Saved sessions are unchanged."),
    FACE("Reset face preferences", "Deletes phone presets, recent colors and custom text. Sends default complication settings to the watch. Keeps the logo and native watch colors."),
    LOGO("Remove custom logo", "Removes the phone's imported copy and transfer image. Requests a reset on the watch. The original photo is unchanged."),
    DOMAINS("Reset DNS profiles", "Restores default rules, stops filtering and removes automation and temporary overrides. Incident history is separate."),
    SYNC("Clear phone sync records", "Deletes phone alerts, outcomes and receipts from the sync queue. Unsent messages will be lost. Logo and face transfers are separate."),
    SAMPLE("Clear watch heart rate", "Removes the last sample stored by this app on the connected watch. New readings can be collected while access is allowed.", WatchPrivacyReport.CLEAR_SAMPLE),
    HAPTICS("Reset watch haptics", "Restores enabled feedback and default intensity, and clears the watch's feedback history.", WatchPrivacyReport.CLEAR_HAPTICS),
    RECEIPTS("Clear watch receipts", "Removes incident statuses, alert history and completed action receipts. Pending and failed actions are preserved.", WatchPrivacyReport.CLEAR_RECEIPTS)
}

data class DeletionState(val busy: Boolean = false, val message: String? = null, val failed: Boolean = false)
