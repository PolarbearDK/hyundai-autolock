package app.hyundaiautolock

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** All app state lives in private SharedPreferences (app sandbox, backups disabled). */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("autolock", Context.MODE_PRIVATE)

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

    /**
     * Adds a log entry. Entries are one line each (server responses can span lines), JSON values of keys
     * naming a token, password or PIN are masked, and one entry is capped at [MAX_LOG_ENTRY] characters.
     */
    fun log(msg: String) {
        val clean = msg.replace(Regex("""\s*\R\s*"""), " ")
            .replace(Regex(""""([^"]*(?i:token|password|pin)[^"]*)"\s*:\s*"[^"]*""""), "\"$1\":\"***\"")
            .let { if (it.length > MAX_LOG_ENTRY) it.take(MAX_LOG_ENTRY) + " …(cut)" else it }
        Log.i("AutoLock", clean)
        val ts = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date())
        val lines = (listOf("$ts  $clean") + logText.lines()).filter { it.isNotBlank() }.take(60)
        put("log", lines.joinToString("\n"))
    }

    // ---------- Command history (the main screen's 24-hour list) ----------

    /** One lock/unlock command. [result] is [PENDING], [SUCCESS] or [FAILED]; [reason] explains a failure. */
    data class Command(
        val id: String,
        val time: Long,
        val unlock: Boolean,
        val manual: Boolean,
        val result: String,
        val reason: String,
    )

    /** Newest first, last 24 hours only. */
    val commands: List<Command>
        get() {
            val since = System.currentTimeMillis() - DAY_MS
            return readCommands().filter { it.time >= since }
        }

    /** Records a command as sent now and returns its id, for [finishCommand]. */
    fun addCommand(unlock: Boolean, manual: Boolean, result: String = PENDING, reason: String = ""): String =
        synchronized(LOCK) {
            val c = Command(UUID.randomUUID().toString(), System.currentTimeMillis(), unlock, manual, result, reason)
            writeCommands(listOf(c) + readCommands())
            c.id
        }

    fun finishCommand(id: String, success: Boolean, reason: String = "") = synchronized(LOCK) {
        writeCommands(readCommands().map {
            if (it.id == id) it.copy(result = if (success) SUCCESS else FAILED, reason = reason) else it
        })
    }

    private fun readCommands(): List<Command> {
        val arr = runCatching { JSONArray(str("commands")) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).map { i ->
            arr.getJSONObject(i).run {
                Command(
                    getString("id"), getLong("time"), optBoolean("unlock"), optBoolean("manual"),
                    optString("result", FAILED), optString("reason"),
                )
            }
        }
    }

    private fun writeCommands(list: List<Command>) {
        // Keep a little more than 24 hours, so the list never comes up short.
        val keep = list.filter { it.time >= System.currentTimeMillis() - 2 * DAY_MS }.take(100)
        val arr = JSONArray()
        keep.forEach {
            arr.put(JSONObject().put("id", it.id).put("time", it.time).put("unlock", it.unlock)
                .put("manual", it.manual).put("result", it.result).put("reason", it.reason))
        }
        put("commands", arr.toString())
    }

    /** Lets the screen redraw when a receiver or the lock worker writes something. */
    fun listen(l: SharedPreferences.OnSharedPreferenceChangeListener) = sp.registerOnSharedPreferenceChangeListener(l)

    companion object {
        /** Choices for the main screen's delay stepper: 30 s, then 1–10 minutes. */
        val DELAY_OPTIONS = listOf(30) + (1..10).map { it * 60 }

        const val PENDING = "pending"
        const val SUCCESS = "success"
        const val FAILED = "failed"
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val MAX_LOG_ENTRY = 2000
        private val LOCK = Any()
    }
}
