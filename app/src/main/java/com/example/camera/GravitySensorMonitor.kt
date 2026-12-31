package com.example.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.example.astronomy.Vec3
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.*

data class GravityLiveState(
    val hasGravitySensor: Boolean = true,
    val hasGyroscope: Boolean = true,
    val gravityDev: Vec3 = Vec3(0.0, 0.0, -9.81),
    val tiltFromZenithDeg: Double = 0.0,
    val levelOffsetX: Float = 0f,
    val levelOffsetY: Float = 0f,
    val yawDeltaDeg: Double = 0.0,
    val statusMessageArabic: String? = null
)

data class GravityBurstRecording(
    val meanGravityDev: Vec3,
    val jitterDeg: Double,
    val sampleCount: Int
)

class GravitySensorMonitor(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gravitySensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private val _liveState = MutableStateFlow(
        GravityLiveState(
            hasGravitySensor = gravitySensor != null,
            hasGyroscope = gyroSensor != null,
            statusMessageArabic = if (gravitySensor == null) {
                "حساس الجاذبية (TYPE_GRAVITY) غير متوفر على هذا الجهاز. لا يمكن حساب اتجاه السمت تلقائياً؛ يمكنك استخدام وضع الاختبار."
            } else null
        )
    )
    val liveState: StateFlow<GravityLiveState> = _liveState.asStateFlow()

    private val lock = Any()
    private var recording = false
    private val recordedSamples = ArrayList<Vec3>(256)

    private var trackingYaw = false
    private var accumulatedYawRad = 0.0
    private var lastGyroTimestampNs = 0L

    fun start() {
        gravitySensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        gyroSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    fun beginBurstRecording() {
        synchronized(lock) {
            recordedSamples.clear()
            recording = true
        }
    }

    fun finishBurstRecording(): GravityBurstRecording? {
        synchronized(lock) {
            recording = false
            if (recordedSamples.isEmpty()) {
                val cur = _liveState.value
                if (!cur.hasGravitySensor) return null
                return GravityBurstRecording(cur.gravityDev, 0.0, 0)
            }
            var sum = Vec3.ZERO
            for (v in recordedSamples) sum += v
            val mean = (sum * (1.0 / recordedSamples.size)).normalized()
            var maxDevDeg = 0.0
            for (v in recordedSamples) {
                val dev = Math.toDegrees(v.normalized().angleTo(mean))
                if (dev > maxDevDeg) maxDevDeg = dev
            }
            return GravityBurstRecording(
                meanGravityDev = mean,
                jitterDeg = maxDevDeg,
                sampleCount = recordedSamples.size
            )
        }
    }

    fun resetYawTracking() {
        synchronized(lock) {
            accumulatedYawRad = 0.0
            lastGyroTimestampNs = 0L
            trackingYaw = true
            _liveState.value = _liveState.value.copy(yawDeltaDeg = 0.0)
        }
    }

    fun stopYawTracking() {
        synchronized(lock) {
            trackingYaw = false
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GRAVITY -> {
                val gx = event.values[0].toDouble()
                val gy = event.values[1].toDouble()
                val gz = event.values[2].toDouble()
                val gVec = Vec3(gx, gy, gz)
                if (gVec.normSq() < 1.0) return

                synchronized(lock) {
                    if (recording) {
                        recordedSamples.add(gVec)
                    }
                }

                val gNorm = gVec.normalized()
                // Angle between optical rear axis (-Z) and zenith (gNorm)
                // If holding rear camera up to zenith, gNorm ~ (0, 0, -1), dot with (0,0,-1) is +1 -> tilt = 0
                val rearTiltDeg = Math.toDegrees(acos((-gNorm.z).coerceIn(-1.0, 1.0)))
                // Spirit level X, Y in device screen plane (-1 .. +1)
                val levelX = gNorm.x.toFloat().coerceIn(-1f, 1f)
                val levelY = gNorm.y.toFloat().coerceIn(-1f, 1f)

                _liveState.value = _liveState.value.copy(
                    gravityDev = gVec,
                    tiltFromZenithDeg = rearTiltDeg,
                    levelOffsetX = levelX,
                    levelOffsetY = levelY
                )
            }
            Sensor.TYPE_GYROSCOPE -> {
                if (!trackingYaw) return
                val ts = event.timestamp
                if (lastGyroTimestampNs != 0L) {
                    val dt = (ts - lastGyroTimestampNs) * 1e-9
                    if (dt in 0.0..0.2) {
                        // Project angular velocity onto the local vertical (gravity unit vector)
                        val gUnit = _liveState.value.gravityDev.let {
                            if (it.normSq() > 1.0) it.normalized() else Vec3.UNIT_Z
                        }
                        val omega = Vec3(
                            event.values[0].toDouble(),
                            event.values[1].toDouble(),
                            event.values[2].toDouble()
                        )
                        val verticalOmega = omega.dot(gUnit)
                        synchronized(lock) {
                            accumulatedYawRad += verticalOmega * dt
                            val yawDeg = Math.toDegrees(accumulatedYawRad)
                            _liveState.value = _liveState.value.copy(yawDeltaDeg = yawDeg)
                        }
                    }
                }
                lastGyroTimestampNs = ts
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
