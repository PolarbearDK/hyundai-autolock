package app.ioniqlock

import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.UUID

class BluelinkException(message: String, val httpCode: Int = 0) : Exception(message)

/**
 * Minimal client for the Hyundai Bluelink **Europe** cloud API (the backend used by the
 * official "Bluelink Europe" app). Not an official/public API: endpoints and constants mirror
 * the open-source hyundai_kia_connect_api project (used by the Home Assistant integration).
 * If Hyundai changes something, this file is the only place that needs updating.
 */
object Bluelink {
    const val CLIENT_ID = "6d477c38-3ca4-4cf3-9557-2a1929a94654"          // ccsp-service-id
    const val CLIENT_SECRET = "KUy49XxPzLpLuoK0xhBC77W6VXhmtQR9iQhmIFjjoY4IpxsV"
    const val APP_ID = "014d2225-8495-4735-812d-2616334fd15d"             // ccsp-application-id
    const val CFB_B64 = "RFtoRq/vDXJmRndoZaZQyfOot7OrIqGVFj96iY2WL3yyH5Z/pUvlUhqmCxD2t+D65SQ="

    private const val API = "https://prd.eu-ccapi.hyundai.com:8080"
    const val USER_API = "$API/api/v1/user/"
    const val SPA_API = "$API/api/v1/spa/"
    const val SPA_API_V2 = "$API/api/v2/spa/"

    private const val IDP = "https://idpconnect-eu.hyundai.com/auth/api/v2/user/oauth2/"
    const val TOKEN_URL = "${IDP}token"
    const val REDIRECT_URI = "${USER_API}oauth2/token"

    /** Hyundai's own login page (handles captcha); redirects to REDIRECT_URI?code=... */
    val AUTHORIZE_URL: String =
        "${IDP}authorize?response_type=code&client_id=$CLIENT_ID" +
            "&redirect_uri=${URLEncoder.encode(REDIRECT_URI, "UTF-8")}&lang=en&state=ccsp"

    const val USER_AGENT = "okhttp/3.12.0"
}

class BluelinkClient(private val prefs: Prefs) {

    data class Vehicle(val id: String, val name: String, val ccs2: Boolean)

    // ---------- Authentication ----------

    /** Step 2 of the browser login: trade the one-time code for access + refresh token. */
    fun exchangeAuthCode(code: String) {
        val res = http(
            "POST", Bluelink.TOKEN_URL, formHeaders(),
            form(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to Bluelink.REDIRECT_URI,
                "client_id" to Bluelink.CLIENT_ID,
                "client_secret" to Bluelink.CLIENT_SECRET,
            )
        )
        storeToken(JSONObject(res))
        if (prefs.refreshToken.isBlank()) throw BluelinkException("Login response had no refresh_token")
    }

    /** Alternative to the in-app login: use a refresh token generated elsewhere. */
    fun useRefreshToken(token: String) {
        prefs.refreshToken = token.trim()
        prefs.accessToken = ""
        prefs.accessTokenExpiry = 0
        refreshAccessToken()
    }

    private fun refreshAccessToken() {
        val rt = prefs.refreshToken.ifBlank { throw BluelinkException("Not signed in to Bluelink") }
        val res = http(
            "POST", Bluelink.TOKEN_URL, formHeaders(),
            form(
                "grant_type" to "refresh_token",
                "refresh_token" to rt,
                "client_id" to Bluelink.CLIENT_ID,
                "client_secret" to Bluelink.CLIENT_SECRET,
            )
        )
        storeToken(JSONObject(res))
    }

    private fun storeToken(j: JSONObject) {
        val access = j.optString("access_token")
        if (access.isBlank()) throw BluelinkException("No access_token in response: ${j.toString().take(300)}")
        val type = j.optString("token_type").ifBlank { "Bearer" }
        prefs.accessToken = "$type $access"
        prefs.accessTokenExpiry = System.currentTimeMillis() + (j.optLong("expires_in", 3600) - 120) * 1000
        j.optString("refresh_token").takeIf { it.isNotBlank() }?.let { prefs.refreshToken = it }
    }

    private fun accessToken(): String {
        if (prefs.accessToken.isBlank() || System.currentTimeMillis() > prefs.accessTokenExpiry) {
            refreshAccessToken()
        }
        return prefs.accessToken
    }

    /** Each app install registers itself as a "device" with Bluelink; done once. */
    private fun deviceId(): String {
        prefs.deviceId.takeIf { it.isNotBlank() }?.let { return it }
        val body = JSONObject()
            .put("pushRegId", randomHex(32))
            .put("pushType", "GCM")
            .put("uuid", UUID.randomUUID().toString())
        val j = apiJson("POST", Bluelink.USER_API + "notifications/register", baseHeaders(), body)
        val id = j.getJSONObject("resMsg").getString("deviceId")
        prefs.deviceId = id
        return id
    }

    /** PIN -> short-lived control token (needed for remote commands on newer "CCS2" cars). */
    private fun controlToken(): String {
        val headers = mapOf(
            "Authorization" to accessToken(),
            "Content-Type" to "application/json",
            "User-Agent" to Bluelink.USER_AGENT,
        )
        val body = JSONObject().put("deviceId", deviceId()).put("pin", prefs.pin)
        val j = JSONObject(http("PUT", Bluelink.USER_API + "pin?token=", headers, body.toString()))
        return "Bearer " + j.getString("controlToken")
    }

    // ---------- Vehicle API ----------

    fun listVehicles(): List<Vehicle> = withAuthRetry {
        val j = apiJson("GET", Bluelink.SPA_API + "vehicles", authHeaders(false), null)
        val arr = j.getJSONObject("resMsg").getJSONArray("vehicles")
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Vehicle(
                id = o.getString("vehicleId"),
                name = o.optString("nickname").ifBlank { o.optString("vehicleName", "Vehicle ${i + 1}") },
                ccs2 = o.optInt("ccuCCS2ProtocolSupport", 0) == 1,
            )
        }
    }

    /** Sends the remote "lock doors" command. Returns the server's message id. */
    fun lockDoors(): String = withAuthRetry {
        val vid = prefs.vehicleId.ifBlank { throw BluelinkException("No vehicle selected") }
        val j = if (prefs.ccs2) {
            val headers = authHeaders(true)
            if (prefs.pin.isNotBlank()) headers["Authorization"] = controlToken()
            apiJson(
                "POST", Bluelink.SPA_API_V2 + "vehicles/$vid/ccs2/control/door",
                headers, JSONObject().put("command", "close")
            )
        } else {
            apiJson(
                "POST", Bluelink.SPA_API + "vehicles/$vid/control/door",
                authHeaders(false), JSONObject().put("action", "close").put("deviceId", deviceId())
            )
        }
        j.optString("msgId")
    }

    // ---------- Plumbing ----------

    /** On auth/device errors: drop the cached session (and device id) and try exactly once more. */
    private fun <T> withAuthRetry(block: () -> T): T = try {
        block()
    } catch (e: BluelinkException) {
        if (e.httpCode == 401 || e.httpCode == 403 || e.httpCode == 400) {
            prefs.log("Auth/device error (${e.message}); refreshing session and retrying")
            prefs.accessToken = ""
            if (e.httpCode == 400) prefs.deviceId = ""
            block()
        } else throw e
    }

    private fun baseHeaders(): MutableMap<String, String> = mutableMapOf(
        "ccsp-service-id" to Bluelink.CLIENT_ID,
        "ccsp-application-id" to Bluelink.APP_ID,
        "Stamp" to stamp(),
        "Content-Type" to "application/json;charset=UTF-8",
        "User-Agent" to Bluelink.USER_AGENT,
    )

    private fun authHeaders(ccs2: Boolean): MutableMap<String, String> {
        val device = deviceId()
        return baseHeaders().apply {
            put("Authorization", accessToken())
            put("ccsp-device-id", device)
            put("Ccuccs2protocolsupport", if (ccs2) "1" else "0")
        }
    }

    private fun formHeaders() = mapOf(
        "Content-Type" to "application/x-www-form-urlencoded",
        "User-Agent" to Bluelink.USER_AGENT,
    )

    /** "Stamp" header: base64( CFB xor "<appId>:<unix seconds>" ). */
    private fun stamp(): String {
        val raw = "${Bluelink.APP_ID}:${System.currentTimeMillis() / 1000}".toByteArray()
        val cfb = Base64.decode(Bluelink.CFB_B64, Base64.DEFAULT)
        val out = ByteArray(minOf(raw.size, cfb.size)) { i -> (raw[i].toInt() xor cfb[i].toInt()).toByte() }
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun apiJson(method: String, url: String, headers: Map<String, String>, body: JSONObject?): JSONObject {
        val j = JSONObject(http(method, url, headers, body?.toString()).ifBlank { "{}" })
        val resCode = j.optString("resCode")
        if (resCode.isNotBlank() && resCode != "0000") {
            throw BluelinkException("Bluelink error $resCode: ${j.optString("resMsg").take(300)}")
        }
        return j
    }

    private fun http(method: String, url: String, headers: Map<String, String>, body: String?): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw BluelinkException("HTTP $code from ${URL(url).path}: ${text.take(300)}", code)
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun form(vararg pairs: Pair<String, String>) =
        pairs.joinToString("&") { (k, v) -> "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}" }

    private fun randomHex(bytes: Int): String {
        val b = ByteArray(bytes).also { SecureRandom().nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }
    }
}
