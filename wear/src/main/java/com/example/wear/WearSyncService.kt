package com.example.wear

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.example.core.sync.WearCommandProtocol
import com.example.core.sync.IncidentProtocol
import com.example.core.sync.WatchPrivacyReport
import com.google.android.gms.tasks.Task
import com.example.core.sync.SyncAppliedAck
import com.example.core.sync.WatchFaceLogoProtocol
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataMap
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

class WearSyncService : WearableListenerService() {
    private val incidents by lazy { WearIncidentStore(this) }

    override fun onRequest(nodeId: String, path: String, request: ByteArray): Task<ByteArray>? {
        if (path != WatchPrivacyReport.PATH || request.size !in 1..32) return null
        return try {
            when (request.decodeToString()) {
                WatchPrivacyReport.READ -> Unit
                WatchPrivacyReport.CLEAR_SAMPLE -> {
                    val timer = getSharedPreferences("pomodoro_sync_prefs", MODE_PRIVATE)
                    check(timer.edit().remove("current_hr").remove("current_hr_at").commit())
                    ComplicationUpdates.clearHeartRate(this)
                }
                WatchPrivacyReport.CLEAR_HAPTICS -> WearHaptics(this).resetPreferences()
                WatchPrivacyReport.CLEAR_RECEIPTS -> {
                    val timer = getSharedPreferences("pomodoro_sync_prefs", MODE_PRIVATE)
                    check(timer.getString("state", null) != "PANIC_MODE") { "Finish recovery first" }
                    check(getSharedPreferences(WearIncidentStore.PREFS, MODE_PRIVATE).edit().clear().commit())
                    check(getSharedPreferences("wear_alert_dispatch", MODE_PRIVATE).edit().clear().commit())
                    WearCommandOutbox(this, Wearable.getNodeClient(this), Wearable.getMessageClient(this)).clearAppliedReceipts()
                }
                else -> return null
            }
            Tasks.forResult(WearSensorPrivacy.report(this).encode())
        } catch (error: Exception) {
            Tasks.forException(error)
        }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        super.onDataChanged(dataEvents)
        for (event in dataEvents) {
            if (event.type == DataEvent.TYPE_CHANGED) {
                val item = event.dataItem
                if (item.uri.path?.startsWith(WearCommandProtocol.ACK_PREFIX) == true) {
                    val data = DataMapItem.fromDataItem(item).dataMap
                    val id = item.uri.path!!.removePrefix(WearCommandProtocol.ACK_PREFIX)
                    val payload = data.getByteArray("payload")
                    if (data.getInt("schema_version", 0) == WearCommandProtocol.SCHEMA_VERSION &&
                        data.getString("command_id") == id && payload?.let(SyncAppliedAck::decode)?.id == id
                    ) payload?.let(::acknowledgeCommand)
                } else if (item.uri.path == "/pomodoro/watchface_style") {
                    val dataMap = DataMapItem.fromDataItem(item).dataMap
                    val styleId = dataMap.getString("style_id")
                    if (styleId != null) {
                        Log.d(TAG, "Received new watch face style: $styleId")
                        val prefs = getSharedPreferences("watchface_prefs", MODE_PRIVATE)
                        prefs.edit().putString("style_id", styleId).apply()
                    }
                } else if (item.uri.path == "/pomodoro/state") {
                    applyTimerState(DataMapItem.fromDataItem(item).dataMap)
                } else if (item.uri.path == WearDailyFocusGoal.PATH) {
                    if (WearDailyFocusGoal.save(this, DataMapItem.fromDataItem(item).dataMap)) {
                        ComplicationUpdates.goal(this)
                    }
                } else if (item.uri.path == "/pomodoro/tasks") {
                    val dataMap = DataMapItem.fromDataItem(item).dataMap
                    getSharedPreferences("pomodoro_sync_prefs", MODE_PRIVATE).edit()
                        .putString("current_task", dataMap.getString("current_task").orEmpty().take(40))
                        .putString("next_task", dataMap.getString("next_task").orEmpty().take(40))
                        .apply()
                } else if (
                    item.uri.path == PATH_WATCHFACE_CONFIG_LEGACY ||
                    item.uri.path == PATH_WATCHFACE_CONFIG_V2
                ) {
                    applyWatchFaceConfig(DataMapItem.fromDataItem(item).dataMap)
                } else if (item.uri.path == PATH_WATCHFACE_LOGO_V1) {
                    applyWatchFaceLogo(DataMapItem.fromDataItem(item).dataMap)
                }
            }
        }
    }

    internal fun applyTimerState(data: com.google.android.gms.wearable.DataMap): Boolean {
        val state = data.getString("state") ?: "FOCUS"
        if (state !in setOf("FOCUS", "SHORT_BREAK", "LONG_BREAK", "PANIC_MODE")) return false
        if (state == "PANIC_MODE" && data.getString("session_id")?.let(incidents::status)?.let { it != "OPEN" } == true) return false
        val prefs = getSharedPreferences("pomodoro_sync_prefs", MODE_PRIVATE)
        synchronized(prefs) {
            val revision = data.getLong("timer_revision", -1L)
            if (revision < prefs.getLong("timer_revision", -1L)) return false
            val source = data.getString("source_device") ?: "phone"
            prefs.edit()
                .putString("state", state)
                .putInt("seconds_remaining", data.getInt("seconds_remaining").coerceIn(0, 86_400))
                .putBoolean("is_running", data.getBoolean("is_running"))
                .putLong("timer_revision", revision)
                .putString("session_id", data.getString("session_id"))
                .putLong("timer_updated_at", data.getLong("timestamp", System.currentTimeMillis()).coerceAtLeast(0L))
                .putLong("wear_lease_expires_at", data.getLong("lease_expires_at", 0L))
                .putBoolean("wear_authority", source == "wear" && data.getString("authority") == "WEAR")
                .putInt("focus_duration", data.getInt("focus_duration", prefs.getInt("focus_duration", 1500)))
                .putInt("short_break_duration", data.getInt("short_break_duration", prefs.getInt("short_break_duration", 300)))
                .putInt("long_break_duration", data.getInt("long_break_duration", prefs.getInt("long_break_duration", 900)))
                .putInt("long_break_cadence", data.getInt("long_break_cadence", prefs.getInt("long_break_cadence", 4)))
                .putInt("completed_focus_sessions", data.getInt("completed_focus_sessions", prefs.getInt("completed_focus_sessions", 0)))
                .putBoolean("auto_start_breaks", data.getBoolean("auto_start_breaks", prefs.getBoolean("auto_start_breaks", false)))
                .putBoolean("auto_start_focus", data.getBoolean("auto_start_focus", prefs.getBoolean("auto_start_focus", false)))
                .apply()
        }
        ComplicationUpdates.timer(this)
        return true
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)
        Log.d(TAG, "Watch background listener received message path: ${messageEvent.path}")
        if (messageEvent.path == PATH_TIMER_COMMAND_ACK) {
            acknowledgeCommand(messageEvent.data)
            return
        }
        val envelope = decodeSyncEnvelope(messageEvent.data)
        val payload = envelope?.payload ?: messageEvent.data
        if (envelope != null && wasEnvelopeApplied(envelope.id)) {
            acknowledge(envelope, messageEvent.sourceNodeId, true, null)
            return
        }
        val result = runCatching {
            when (messageEvent.path) {
                IncidentProtocol.STATUS -> {
                    val incidentId = incidents.applyStatus(payload.toString(Charsets.UTF_8))
                    val timer = getSharedPreferences("pomodoro_sync_prefs", MODE_PRIVATE)
                    if (timer.getString("session_id", null) == incidentId && incidents.status(incidentId) != "OPEN") {
                        ComplicationUpdates.timer(this)
                    }
                    // Older phone versions use the status as the distraction command's receipt.
                    val outbox = WearCommandOutbox(this, Wearable.getNodeClient(this), Wearable.getMessageClient(this))
                    if (outbox.records.value.any { it.id == incidentId && it.path == IncidentProtocol.MARK }) {
                        outbox.acknowledge(incidentId)
                    }
                }
                "/pomodoro/custom_text" -> {
                    val customText = String(payload)
                    getSharedPreferences("pomodoro_sync_prefs", MODE_PRIVATE)
                        .edit()
                        .putString("custom_text", customText)
                        .commit()
                    ComplicationUpdates.text(this)
                }
                IncidentProtocol.TRIGGER, IncidentProtocol.FRUSTRATION -> {
                    val panic = messageEvent.path == IncidentProtocol.TRIGGER
                    val raw = payload.toString(Charsets.UTF_8)
                    // Old alerts have no incident, time or session. Let the timer snapshot drive legacy panic UI.
                    if (raw == "TRIGGER_PANIC" || raw == "TRIGGER_FRUSTRATION") return@runCatching
                    val alert = IncidentProtocol.alert(raw)
                    if (!incidents.canAlert(alert, panic)) return@runCatching
                    dispatchAlert(if (panic) "panic" else "frustration", alert.incidentId) { token ->
                        startActivity(Intent(this, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            putExtra(if (panic) "FORCE_PANIC_UI" else "TRIGGER_FRUSTRATION", true)
                            putExtra(WearIncidentStore.EXTRA_ALERT, raw)
                            putExtra(WearAlertAcceptance.EXTRA_TOKEN, token)
                        })
                    }
                }
                else -> if (envelope != null) error("Unsupported sync path ${messageEvent.path}")
            }
        }
        if (result.isSuccess && envelope != null) rememberAppliedEnvelope(envelope.id)
        // A blocked Activity launch is transient; no applied/terminal receipt means the phone retries.
        envelope?.takeUnless { result.isFailure && messageEvent.path in setOf("/panic/trigger", "/panic/frustration") }?.let {
            acknowledge(it, messageEvent.sourceNodeId, result.isSuccess, result.exceptionOrNull()?.message)
        }
        result.exceptionOrNull()?.let { Log.e(TAG, "Failed to apply ${messageEvent.path}", it) }
    }

    private fun acknowledgeCommand(payload: ByteArray) {
        runCatching {
            WearCommandOutbox(this, Wearable.getNodeClient(this), Wearable.getMessageClient(this)).acknowledge(payload)
        }.onFailure { Log.e(TAG, "Could not save command acknowledgement", it) }
    }

    private fun decodeSyncEnvelope(bytes: ByteArray): SyncEnvelope? {
        val raw = bytes.toString(Charsets.UTF_8)
        if (!raw.startsWith("sync1|")) return null
        val body = raw.removePrefix("sync1|")
        val split = body.indexOf('|')
        if (split <= 0) return null
        return runCatching {
            SyncEnvelope(
                body.substring(0, split),
                android.util.Base64.decode(body.substring(split + 1), android.util.Base64.DEFAULT)
            )
        }.getOrNull()
    }

    private fun acknowledge(envelope: SyncEnvelope, sourceNodeId: String, applied: Boolean, reason: String?) {
        val encodedReason = android.util.Base64.encodeToString(reason.orEmpty().toByteArray(), android.util.Base64.NO_WRAP)
        val payload = "${envelope.id}|${if (applied) "APPLIED" else "FAILED"}|$encodedReason".toByteArray()
        Wearable.getMessageClient(this)
            .sendMessage(sourceNodeId, "/pomodoro/sync_ack", payload)
            .addOnFailureListener { error -> Log.e(TAG, "Failed to acknowledge sync item", error) }
    }

    private fun wasEnvelopeApplied(id: String): Boolean =
        getSharedPreferences(APPLIED_ENVELOPES_PREFS, MODE_PRIVATE)
            .getStringSet(KEY_APPLIED_ENVELOPES, emptySet())
            .orEmpty()
            .contains(id)

    private fun rememberAppliedEnvelope(id: String) {
        val preferences = getSharedPreferences(APPLIED_ENVELOPES_PREFS, MODE_PRIVATE)
        val ids = preferences.getStringSet(KEY_APPLIED_ENVELOPES, emptySet()).orEmpty().toMutableSet()
        if (ids.size >= MAX_APPLIED_ENVELOPES) ids.clear()
        ids += id
        preferences.edit().putStringSet(KEY_APPLIED_ENVELOPES, ids).commit()
    }

    private data class SyncEnvelope(val id: String, val payload: ByteArray)

    private fun requestOwnedComplicationUpdates() {
        ComplicationUpdates.config(this)
    }

    internal fun applyWatchFaceLogo(
        data: DataMap,
        readAsset: (Asset) -> ByteArray = ::readLogoAsset,
        acknowledge: (DataMap) -> Unit = ::publishLogoAcknowledgement
    ): Boolean {
        val revision = runCatching { data.getString(KEY_REVISION) }.getOrNull().orEmpty()
        val reset = runCatching { data.getBoolean(KEY_RESET_LOGO, false) }.getOrDefault(false)
        var digest = runCatching { data.getString("sha256") }.getOrNull().orEmpty()
        val result = runCatching {
            require(data.getInt(KEY_SCHEMA_VERSION, 1) == WatchFaceLogoProtocol.SCHEMA_VERSION) { "Unsupported logo schema" }
            require(WatchFaceLogoProtocol.validRevision(revision)) { "Invalid logo revision" }
            val timestamp = data.getLong(KEY_TIMESTAMP, 0L)
            var bytes = if (reset) null else readAsset(requireNotNull(data.getAsset(KEY_LOGO_ASSET)) { "Logo image is missing" })
            if (data.containsKey(KEY_SCHEMA_VERSION)) {
                require(data.containsKey("sha256")) { "Logo checksum is missing" }
                require(digest == bytes?.let(WatchFaceLogoProtocol::sha256).orEmpty()) { "Logo checksum did not match" }
            } else if (bytes != null) bytes = normalizeLegacyLogo(bytes)
            digest = bytes?.let(WatchFaceLogoProtocol::sha256).orEmpty()
            WearLogoStore(this).apply(bytes, revision, timestamp, reset)
            ComplicationUpdates.logo(this)
        }
        val receipt = DataMap().apply {
            putInt(KEY_SCHEMA_VERSION, WatchFaceLogoProtocol.SCHEMA_VERSION)
            putString(KEY_REVISION, revision)
            putBoolean(KEY_RESET_LOGO, reset)
            putString("sha256", digest)
            putBoolean(KEY_SUCCESS, result.isSuccess)
            putString(KEY_STATUS_MESSAGE, if (result.isSuccess) "Logo stored" else logoErrorMessage(result.exceptionOrNull()))
            putLong(KEY_APPLIED_AT, System.currentTimeMillis())
        }
        acknowledge(receipt)
        result.exceptionOrNull()?.let { Log.e(TAG, "Could not apply logo revision=$revision", it) }
        return result.isSuccess
    }

    private fun logoErrorMessage(error: Throwable?): String =
        if (generateSequence(error) { it.cause }.take(8).any { it is org.json.JSONException })
            "Stored logo data is damaged. Reset the logo."
        else error?.message?.lineSequence()?.firstOrNull()?.take(240) ?: "Logo could not be stored"

    private fun publishLogoAcknowledgement(receipt: DataMap) {
        val request = PutDataMapRequest.create(WatchFaceLogoProtocol.STATUS_PATH).apply { dataMap.putAll(receipt) }
            .asPutDataRequest().setUrgent()
        Wearable.getDataClient(this).putDataItem(request).addOnFailureListener { Log.e(TAG, "Could not acknowledge logo", it) }
    }

    private fun readLogoAsset(asset: Asset): ByteArray {
        val task = Wearable.getDataClient(this).getFdForAsset(asset)
        val response = try { Tasks.await(task, 10, TimeUnit.SECONDS) } catch (error: Exception) {
            task.addOnSuccessListener { it.release() }
            throw error
        }
        try {
            return response.inputStream.use { input ->
                requireNotNull(input) { "Logo asset could not be opened" }
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 512 * 1024) { "Logo asset exceeds the supported size" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally { response.release() }
    }

    private fun normalizeLegacyLogo(bytes: ByteArray): ByteArray {
        require(bytes.size <= 512 * 1024) { "Legacy logo is too large" }
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            require(info.mimeType == "image/png" && width in 1..256 && height in 1..256) { "Unsupported legacy logo" }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setOnPartialImageListener { false }
            val longest = maxOf(width, height)
            if (longest > WatchFaceLogoProtocol.IMAGE_SIZE) {
                decoder.setTargetSize(
                    maxOf(1, width * WatchFaceLogoProtocol.IMAGE_SIZE / longest),
                    maxOf(1, height * WatchFaceLogoProtocol.IMAGE_SIZE / longest)
                )
            }
        }
        try {
            return ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Legacy logo could not be converted" }
                output.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    private fun applyWatchFaceConfig(dataMap: com.google.android.gms.wearable.DataMap) {
        val schemaVersion = runCatching { dataMap.getInt(KEY_SCHEMA_VERSION, 1) }.getOrDefault(-1)
        val revision = runCatching { dataMap.getString(KEY_REVISION) }.getOrNull()
            ?: "legacy-${runCatching { dataMap.getLong(KEY_TIMESTAMP, 0L) }.getOrDefault(0)}"

        try {
            if (persistWatchFaceConfig(dataMap)) requestOwnedComplicationUpdates()
            publishConfigAcknowledgement(revision, schemaVersion, true, "Complications synced")
            Log.d(
                TAG,
                "Applied watch face config revision=$revision schema=$schemaVersion preset=${dataMap.getString("theme_preset")}"
            )
        } catch (e: Exception) {
            publishConfigAcknowledgement(
                revision,
                schemaVersion,
                false,
                e.message ?: "Unable to apply configuration"
            )
            Log.e(TAG, "Failed to apply watch face config revision=$revision", e)
        }
    }

    internal fun persistWatchFaceConfig(
        data: com.google.android.gms.wearable.DataMap,
        preferences: android.content.SharedPreferences = getSharedPreferences("watchface_config_prefs", MODE_PRIVATE)
    ): Boolean = synchronized(preferences) {
        val schema = data.getInt(KEY_SCHEMA_VERSION, 1)
        require(schema in 1..2) { "Unsupported watch-face schema" }
        if (schema == 2) {
            require(listOf(KEY_REVISION, KEY_TIMESTAMP, "timer_color", "seconds_color", "idle_time_color",
                "custom_text", "left_slot_mode", "bottom_right_slot_mode", "show_panic_logo", "ambient_style", "theme_preset")
                .all(data::containsKey)) { "Incomplete watch-face configuration" }
        }
        val timestamp = data.getLong(KEY_TIMESTAMP, 0L)
        val revision = data.getString(KEY_REVISION) ?: "legacy-$timestamp"
        require(revision.isNotBlank() && revision.length <= 256 && revision.none(Char::isISOControl)) { "Invalid configuration revision" }
        require(timestamp >= 0L && (schema == 1 || timestamp > 0L)) { "Invalid configuration timestamp" }
        check(schema >= preferences.getInt(KEY_SCHEMA_VERSION, 1)) { "Legacy configuration cannot replace a newer schema" }
        if (revision == preferences.getString(KEY_REVISION, null)) return@synchronized false
        check(timestamp >= preferences.getLong(KEY_TIMESTAMP, 0L)) { "A newer configuration is already saved" }
        fun color(key: String, fallback: String): String = (data.getString(key) ?: fallback).also {
            require(it.matches(Regex("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?"))) { "Invalid configuration color" }
        }.lowercase()
        val left = data.getString("left_slot_mode") ?: "custom_text"
        val bottom = data.getString("bottom_right_slot_mode") ?: "date"
        val ambient = data.getString("ambient_style") ?: "dim"
        require(left in setOf("custom_text", "phase", "heart_rate", "next_break", "streak", "daily_target", "hidden")) { "Invalid left slot mode" }
        require(bottom in setOf("date", "phase", "timer", "battery", "daily_target", "hidden")) { "Invalid bottom slot mode" }
        require(ambient in setOf("dim", "minimal")) { "Invalid ambient preference" }
        val next = mapOf<String, Any>(KEY_SCHEMA_VERSION to schema, KEY_REVISION to revision, KEY_TIMESTAMP to timestamp,
            "timer_color" to color("timer_color", "#ffff9800"), "seconds_color" to color("seconds_color", "#ffff9800"),
            "idle_time_color" to color("idle_time_color", "#ffffffff"), "custom_text" to data.getString("custom_text").orEmpty(),
            "left_slot_mode" to left, "bottom_right_slot_mode" to bottom, "ambient_style" to ambient,
            "show_panic_logo" to data.getBoolean("show_panic_logo", true), "theme_preset" to data.getString("theme_preset").orEmpty())
        val previous = preferences.all.toMap()
        try {
            check(writeFacePreferences(preferences, next)) { "Wear settings could not be persisted" }
        } catch (error: Exception) {
            runCatching { writeFacePreferences(preferences, previous) }
            throw error
        }
        true
    }

    private fun writeFacePreferences(preferences: android.content.SharedPreferences, values: Map<String, *>): Boolean {
        val editor = preferences.edit().clear()
        values.forEach { (key, value) -> when (value) {
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Long -> editor.putLong(key, value)
            is Int -> editor.putInt(key, value)
            is Float -> editor.putFloat(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
        } }
        return editor.commit()
    }

    private fun publishConfigAcknowledgement(
        revision: String,
        schemaVersion: Int,
        success: Boolean,
        message: String
    ) {
        val request = PutDataMapRequest.create(PATH_WATCHFACE_STATUS_V2).apply {
            dataMap.putInt(KEY_SCHEMA_VERSION, schemaVersion)
            dataMap.putString(KEY_REVISION, revision)
            dataMap.putBoolean(KEY_SUCCESS, success)
            dataMap.putString(KEY_STATUS_MESSAGE, message)
            dataMap.putLong(KEY_APPLIED_AT, System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()

        Wearable.getDataClient(this).putDataItem(request)
            .addOnFailureListener { error ->
                Log.e(TAG, "Failed to publish config acknowledgement revision=$revision", error)
            }
    }

    internal fun dispatchAlert(
        kind: String,
        eventId: String?,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        bootCount: Int = runCatching { Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0) }.getOrDefault(0),
        acknowledgementTimeoutMs: Long = 5_000L,
        launch: (String) -> Unit
    ): Boolean {
        require(kind in setOf("panic", "frustration"))
        val preferences = getSharedPreferences("wear_alert_dispatch", MODE_PRIVATE)
        synchronized(preferences) {
            val last = preferences.getLong("${kind}_elapsed", -1)
            val duplicate = if (eventId != null) preferences.getString("${kind}_id", null) == eventId else {
                preferences.getInt("${kind}_boot", -1) == bootCount && last >= 0 &&
                    nowElapsedMs >= last && nowElapsedMs - last < LAUNCH_DEBOUNCE_MS
            }
            if (duplicate) return false
            val token = WearAlertAcceptance.prepare(acknowledgementTimeoutMs)
            try {
                launch(token)
                check(WearAlertAcceptance.await(token, acknowledgementTimeoutMs)) { "Watch app did not accept the alert" }
            } finally { WearAlertAcceptance.release(token) }
            check(preferences.edit().putString("${kind}_id", eventId)
                .putLong("${kind}_elapsed", nowElapsedMs).putInt("${kind}_boot", bootCount).commit()) {
                "Could not remember alert delivery"
            }
            return true
        }
    }

    companion object {
        private const val TAG = "WearSyncService"
        private const val LAUNCH_DEBOUNCE_MS = 1_500L
        private const val PATH_WATCHFACE_CONFIG_LEGACY = "/pomodoro/watchface_config"
        private const val PATH_WATCHFACE_CONFIG_V2 = "/pomodoro/watchface/config/v2"
        private const val PATH_WATCHFACE_STATUS_V2 = "/pomodoro/watchface/status/v2"
        private const val PATH_WATCHFACE_LOGO_V1 = "/pomodoro/watchface/logo/v1"
        private const val PATH_TIMER_COMMAND_ACK = "/pomodoro/control_ack"
        private const val APPLIED_ENVELOPES_PREFS = "applied_sync_envelopes"
        private const val KEY_APPLIED_ENVELOPES = "ids"
        private const val MAX_APPLIED_ENVELOPES = 256
        private const val KEY_LOGO_ASSET = "logo_asset"
        private const val KEY_RESET_LOGO = "reset_logo"
        const val LOGO_FILENAME = "watchface_logo.png"
        private const val KEY_SCHEMA_VERSION = "schema_version"
        private const val KEY_REVISION = "revision"
        private const val KEY_SUCCESS = "success"
        private const val KEY_STATUS_MESSAGE = "status_message"
        private const val KEY_APPLIED_AT = "applied_at"
        private const val KEY_TIMESTAMP = "timestamp"
    }
}
