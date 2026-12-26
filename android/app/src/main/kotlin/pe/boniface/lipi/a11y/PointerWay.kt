package pe.boniface.lipi.a11y

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager

/** What moves the computer's pointer from the touchpad (Settings > Devices > Mouse). A finger on the pad always does too. */
enum class PointerWay {
    TOUCHPAD,   // only the finger
    GYRO,       // turning the phone, held flat like a remote: the gyroscope doesn't know which way is up
    ACCEL,      // tilting it, like a joystick
    GYRO_ACCEL, // turning it, however it is held: the accelerometer tells which way is up
    CAMERA,     // turning it, seen by the back camera: for a phone without a gyroscope
    ;

    /** Whether this phone has what it takes. */
    fun works(context: Context): Boolean {
        val sensors = context.getSystemService(SensorManager::class.java)
        fun has(type: Int) = sensors?.getDefaultSensor(type) != null
        return when (this) {
            TOUCHPAD -> true
            GYRO -> has(Sensor.TYPE_GYROSCOPE)
            ACCEL -> has(Sensor.TYPE_ACCELEROMETER)
            GYRO_ACCEL -> has(Sensor.TYPE_GYROSCOPE) && has(Sensor.TYPE_ACCELEROMETER)
            CAMERA -> context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA)
        }
    }

    companion object {
        /** The stored [name] read back; none, or one this phone can't do, is the gyroscope where there is one, else the finger. */
        fun chosen(name: String?, context: Context): PointerWay =
            entries.firstOrNull { it.name == name && it.works(context) }
                ?: if (GYRO.works(context)) GYRO_ACCEL else TOUCHPAD
    }
}
