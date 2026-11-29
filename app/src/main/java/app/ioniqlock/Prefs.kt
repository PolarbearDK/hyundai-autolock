package app.ioniqlock

import android.content.Context
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** All app state lives in private SharedPreferences (app sandbox, backups disabled). */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("ioniqlock", Context.MODE_PRIVATE)

    private fun str(key: String) = sp.getString(key, "") ?: ""
    private fun put(key: String, v: String) = sp.edit().putString(key, v).commit()

    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) { sp.edit().putBoolean("enabled", v).commit() }

    var delaySeconds: Int
        get() = sp.getInt("delaySeconds", 120)
        set(v) { sp.edit().putInt("delaySeconds", v).commit() }

    /** MAC address of the car's Bluetooth (head unit). */
    var carAddress: String get() = str("carAddress"); set(v) { put("carAddress", v) }
    var carName: String get() = str("carName"); set(v) { put("carName", v) }

    // Bluelink credentials / session
    var refreshToken: String get() = str("refreshToken"); set(v) { put("refreshToken", v) }
    var accessToken: String get() = str("accessToken"); set(v) { put("accessToken", v) }
    var accessTokenExpiry: Long
        get() = sp.getLong("accessTokenExpiry", 0)
        set(v) { sp.edit().putLong("accessTokenExpiry", v).commit() }
    var deviceId: String get() = str("deviceId"); set(v) { put("deviceId", v) }
    var pin: String get() = str("pin"); set(v) { put("pin", v) }

    // Selected vehicle
    var vehicleId: String get() = str("vehicleId"); set(v) { put("vehicleId", v) }
    var vehicleName: String get() = str("vehicleName"); set(v) { put("vehicleName", v) }
    var ccs2: Boolean
        get() = sp.getBoolean("ccs2", false)
        set(v) { sp.edit().putBoolean("ccs2", v).commit() }

    val logText: String get() = str("log")

    fun log(msg: String) {
        Log.i("IoniqLock", msg)
        val ts = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date())
        val lines = (listOf("$ts  $msg") + logText.lines()).filter { it.isNotBlank() }.take(60)
        put("log", lines.joinToString("\n"))
    }
}
