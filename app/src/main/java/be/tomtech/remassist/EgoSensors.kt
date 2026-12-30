package be.tomtech.remassist

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.SystemClock
import be.tomtech.remassist.core.EgoMotion
import kotlin.math.max
import kotlin.math.sqrt

/** Eigen snelheid, versnelling en bochtsnelheid uit gps en bewegingssensoren. */
class EgoSensors(context: Context) : SensorEventListener, LocationListener {
    data class State(val speed: Double?, val accel: Double, val yawRate: Double, val upZ: Double = 0.0)

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val location = context.getSystemService(LocationManager::class.java)
    private val ego = EgoMotion()
    private val up = floatArrayOf(0f, 1f, 0f)
    private var yaw = 0.0
    /** Helling van het toestel, traag gefilterd zodat optrekken en remmen niet meetellen. */
    private var upZ = Double.NaN

    @SuppressLint("MissingPermission") // MainActivity start dit pas na toestemming
    fun start() {
        for (type in intArrayOf(Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_GYROSCOPE, Sensor.TYPE_GRAVITY)) {
            sensors.getDefaultSensor(type)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        }
        location.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, this)
    }

    fun stop() {
        sensors.unregisterListener(this)
        location.removeUpdates(this)
    }

    @Synchronized
    fun state(): State {
        val ok = ego.valid(SystemClock.elapsedRealtimeNanos())
        return State(if (ok) ego.speed else null, ego.accel, yaw, if (upZ.isNaN()) 0.0 else upZ)
    }

    @Synchronized
    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_GRAVITY -> {
                val n = max(1f, sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]))
                for (i in 0..2) up[i] = e.values[i] / n
                if (upZ.isNaN()) upZ = up[2].toDouble() else upZ += 0.005 * (up[2] - upZ)
            }
            // De camera kijkt langs -Z, dus vooruit versnellen geeft een negatieve Z-waarde.
            Sensor.TYPE_LINEAR_ACCELERATION -> ego.onAccel(e.timestamp, -e.values[2].toDouble())
            Sensor.TYPE_GYROSCOPE -> {
                val w = e.values[0] * up[0] + e.values[1] * up[1] + e.values[2] * up[2]
                yaw += 0.1 * (w - yaw)
            }
        }
    }

    @Synchronized
    override fun onLocationChanged(l: Location) {
        if (l.hasSpeed()) ego.onGps(l.elapsedRealtimeNanos, l.speed.toDouble())
    }

    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit
}
