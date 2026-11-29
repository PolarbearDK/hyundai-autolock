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

    // Bluelink credentials (password is Keystore-encrypted, see SecretStore)
    var username: String get() = str("username"); set(v) { put("username", v) }
    var passwordEnc: String get() = str("passwordEnc"); set(v) { put("passwordEnc", v) }

    // CCI token set (OneApp login service)
    var cciAccessToken: String get() = str("cciAccessToken"); set(v) { put("cciAccessToken", v) }
    var cciRefreshToken: String get() = str("cciRefreshToken"); set(v) { put("cciRefreshToken", v) }
    var nonCcsToken: String get() = str("nonCcsToken"); set(v) { put("nonCcsToken", v) }
    var nonCcsRefreshToken: String get() = str("nonCcsRefreshToken"); set(v) { put("nonCcsRefreshToken", v) }
    var exchangeableToken: String get() = str("exchangeableToken"); set(v) { put("exchangeableToken", v) }
    var exchangeableRefreshToken: String get() = str("exchangeableRefreshToken"); set(v) { put("exchangeableRefreshToken", v) }
    var idToken: String get() = str("idToken"); set(v) { put("idToken", v) }

    // CCS bearer token for the vehicle API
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

    val signedIn: Boolean get() = username.isNotBlank() && passwordEnc.isNotBlank()

    fun clearSession() {
        val e = sp.edit()
        listOf(
            "cciAccessToken", "cciRefreshToken", "nonCcsToken", "nonCcsRefreshToken",
            "exchangeableToken", "exchangeableRefreshToken", "idToken", "accessToken",
            "accessTokenExpiry", "deviceId",
        ).forEach { e.remove(it) }
        e.commit()
    }

    val logText: String get() = str("log")

    fun log(msg: String) {
        Log.i("IoniqLock", msg)
        val ts = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date())
        val lines = (listOf("$ts  $msg") + logText.lines()).filter { it.isNotBlank() }.take(60)
        put("log", lines.joinToString("\n"))
    }
}
