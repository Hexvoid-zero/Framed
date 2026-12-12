package app.framed.camera.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

data class DeviceOrientationState(
    val rollDeg: Float = 0f,    // Horizon level: 0 = perfectly level upright portrait
    val pitchDeg: Float = 0f,   // Forward/backward tilt
    val yawDeg: Float = 0f,     // Continuous unwrapped horizontal heading for Panorama pan tracking
    val isLevel: Boolean = true,
)

/**
 * Strictly local sensor fusion using TYPE_ROTATION_VECTOR for horizon leveling,
 * Stage 1 alignment angle deltas, and smooth unwrapped yaw tracking for 4K Panorama.
 */
class DeviceOrientationTracker(context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private var smoothedRoll = 0f
    private var smoothedPitch = 0f
    private var lastRawYaw = 0f
    private var unwrappedYaw = 0f
    private var initialized = false

    private val _state = MutableStateFlow(DeviceOrientationState())
    val state: StateFlow<DeviceOrientationState> = _state.asStateFlow()

    fun start() {
        rotationSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        initialized = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR &&
            event.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR
        ) return

        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        SensorManager.remapCoordinateSystem(
            rotationMatrix,
            SensorManager.AXIS_X,
            SensorManager.AXIS_Z,
            remappedMatrix,
        )
        SensorManager.getOrientation(remappedMatrix, orientationAngles)

        val rawYaw = Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
        val rawPitch = Math.toDegrees(orientationAngles[1].toDouble()).toFloat()
        val rawRoll = Math.toDegrees(orientationAngles[2].toDouble()).toFloat()

        val alpha = 0.22f
        if (!initialized) {
            smoothedPitch = rawPitch
            smoothedRoll = rawRoll
            lastRawYaw = rawYaw
            unwrappedYaw = rawYaw
            initialized = true
        } else {
            smoothedPitch += alpha * (rawPitch - smoothedPitch)
            smoothedRoll += alpha * (rawRoll - smoothedRoll)
            var dYaw = rawYaw - lastRawYaw
            if (dYaw > 180f) dYaw -= 360f
            if (dYaw < -180f) dYaw += 360f
            unwrappedYaw += dYaw
            lastRawYaw = rawYaw
        }

        _state.value = DeviceOrientationState(
            rollDeg = smoothedRoll,
            pitchDeg = smoothedPitch,
            yawDeg = unwrappedYaw,
            isLevel = abs(smoothedRoll) < 1.8f,
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
