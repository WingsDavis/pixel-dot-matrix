package com.example.wear

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.health.connect.HealthPermissions
import android.os.Build
import com.example.core.sync.SensorAccess
import com.example.core.sync.WatchPrivacyReport

internal object WearSensorPrivacy {
    val heartPermission: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            HealthPermissions.READ_HEART_RATE
        } else Manifest.permission.BODY_SENSORS

    val stepPermission: String?
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Manifest.permission.ACTIVITY_RECOGNITION else null

    // Read by the sync service, written only by the resumed activity. Never retain the activity or samples.
    @Volatile private var heartRegistered = false
    @Volatile private var stepsRegistered = false

    fun report(context: Context): WatchPrivacyReport {
        val manager = context.getSystemService(SensorManager::class.java)
        fun access(type: Int, feature: String, granted: Boolean, registered: Boolean): SensorAccess {
            // Some watches hide a permission-protected sensor until the user grants access.
            if (manager?.getDefaultSensor(type) == null &&
                (granted || !context.packageManager.hasSystemFeature(feature))) return SensorAccess.UNAVAILABLE
            return when {
                !granted -> SensorAccess.DENIED
                registered -> SensorAccess.ACTIVE
                else -> SensorAccess.IDLE
            }
        }
        return WatchPrivacyReport(
            heart = access(Sensor.TYPE_HEART_RATE, PackageManager.FEATURE_SENSOR_HEART_RATE,
                checkHeartPermission(context), heartRegistered),
            steps = access(Sensor.TYPE_STEP_DETECTOR, PackageManager.FEATURE_SENSOR_STEP_DETECTOR,
                hasStepPermission(context), stepsRegistered)
        )
    }

    private fun hasStepPermission(context: Context): Boolean =
        stepPermission?.let { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } ?: true

    fun checkHeartPermission(context: Context): Boolean {
        if (context.checkSelfPermission(heartPermission) == PackageManager.PERMISSION_GRANTED) return true
        val prefs = context.getSharedPreferences("pomodoro_sync_prefs", Context.MODE_PRIVATE)
        if (prefs.contains("current_hr") || prefs.contains("current_hr_at")) {
            prefs.edit().remove("current_hr").remove("current_hr_at").apply()
            // Revocation must invalidate an already rendered value even inside the sample throttle.
            ComplicationUpdates.clearHeartRate(context)
        }
        return false
    }

    class Foreground(
        private val context: Context,
        private val inPanic: () -> Boolean,
        private val onHeartRate: (Int) -> Unit,
        private val onStep: () -> Unit,
        private val onAccessChanged: (WatchPrivacyReport) -> Unit
    ) {
        private val manager = context.getSystemService(SensorManager::class.java)
        private var resumed = false
        private var heart: SensorEventListener? = null
        private var steps: SensorEventListener? = null

        fun resume() {
            resumed = true
            refresh()
        }

        fun pause() {
            resumed = false
            heart?.let { manager?.unregisterListener(it) }
            steps?.let { manager?.unregisterListener(it) }
            heart = null
            steps = null
            heartRegistered = false
            stepsRegistered = false
        }

        fun refresh() {
            if (!resumed) return
            heart = listen(heart, Sensor.TYPE_HEART_RATE, SensorManager.SENSOR_DELAY_NORMAL, checkHeartPermission(context))
            steps = listen(steps, Sensor.TYPE_STEP_DETECTOR, SensorManager.SENSOR_DELAY_UI, inPanic() && hasStepPermission(context))
            heartRegistered = heart != null
            stepsRegistered = steps != null
            onAccessChanged(report(context))
        }

        private fun listen(current: SensorEventListener?, type: Int, delay: Int, enabled: Boolean): SensorEventListener? {
            if (!enabled) {
                current?.let { manager?.unregisterListener(it) }
                return null
            }
            if (current != null) return current
            val sensor = manager?.getDefaultSensor(type) ?: return null
            val listener = object : SensorEventListener {
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

                override fun onSensorChanged(event: SensorEvent) {
                    // A queued callback can outlive a pause or a previous panic session.
                    if (!resumed || event.sensor != sensor) return
                    when (this) {
                        heart -> {
                            if (!checkHeartPermission(context)) return refresh()
                            val bpm = event.values.firstOrNull() ?: return
                            if (bpm.isFinite() && bpm >= 1f) onHeartRate(bpm.toInt())
                        }
                        steps -> {
                            if (!inPanic() || !hasStepPermission(context)) return refresh()
                            if (event.values.firstOrNull() == 1f) onStep()
                        }
                    }
                }
            }
            return try {
                listener.takeIf { manager.registerListener(it, sensor, delay) }
            } catch (_: SecurityException) {
                // A permission can change between the check and registration.
                null
            }
        }
    }
}
