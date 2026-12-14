package app.hyundaiautolock

import org.json.JSONObject
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.spec.RSAPublicKeySpec
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * [body] is the server's response. The message (shown in the UI) has at most its first 200 characters,
 * or none when [showBody] is false; [logText] has all of it.
 */
class BluelinkException(
    summary: String, val httpCode: Int = 0, val resCode: String = "", val body: String = "", showBody: Boolean = true,
) : Exception(if (body.isBlank() || !showBody) summary else "$summary: ${body.take(200)}") {
    val fullText = if (body.isBlank()) summary else "$summary: $body"
}

/** An exception's text for the log: for a Bluelink error, with the server's whole response. */
val Throwable.logText: String get() = (this as? BluelinkException)?.fullText ?: message ?: toString()

/**
 * Client for the Hyundai Bluelink **Europe** cloud (region "Europe" / ccapi:8080), the backend
 * used by the Bluelink Europe app. There is no official API: this is a port of the open-source
 * hyundai_kia_connect_api (KiaUvoApiEU.py, cci_auth.py, cci_fingerprint.py, ApiImplType1.py,
 * master as of 2026-11). When Hyundai changes something, compare with those files.
 *
 * Login (since Hyundai blocked the old browser login with "abusing request"):
 *  1. GET  idpconnect-eu authorize with the OneApp client id (not WAF-blocked)
 *  2. GET  RSA public key, POST /auth/account/signin with the RSA-encrypted password -> auth code
 *  3. POST cci-api-eu /auth/v1/token?code=…              (X-Fingerprint signed) -> CCI tokens
 *  4. POST cci-api-eu /auth/v1/token-exchange?serviceType=CCS (signed)        -> CCS bearer token
 *  The CCS token is accepted by the classic ccapi:8080 vehicle endpoints.
 */
object Bluelink {
    // Classic Bluelink EU vehicle API
    const val CCSP_SERVICE_ID = "6d477c38-3ca4-4cf3-9557-2a1929a94654"
    const val APP_ID = "014d2225-8495-4735-812d-2616334fd15d"
    const val CFB_B64 = "RFtoRq/vDXJmRndoZaZQyfOot7OrIqGVFj96iY2WL3yyH5Z/pUvlUhqmCxD2t+D65SQ="
    const val API_HOST = "prd.eu-ccapi.hyundai.com:8080"
    const val USER_API = "https://$API_HOST/api/v1/user/"
    const val SPA_API = "https://$API_HOST/api/v1/spa/"
    const val SPA_API_V2 = "https://$API_HOST/api/v2/spa/"
    const val PUSH_TYPE = "GCM"
    const val UA_OKHTTP3 = "okhttp/3.12.0"

    // Login (IDP) + OneApp/CCI token service
    const val IDP_HOST = "https://idpconnect-eu.hyundai.com"
    const val ONEAPP_CLIENT_ID = "4f4953b5-02e1-4dbc-8599-87e983ee1be5"
    const val ONEAPP_REDIRECT_URI = "https://oneapp.hyundai.com/redirect"
    const val CCI_API = "https://cci-api-eu.hyundai.com"
    const val UA_MOBILE =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36_CCS_APP_AOS"

    // X-Fingerprint identity (OneApp Android 1.4.0) and Hyundai HMAC key pieces (cci_fingerprint.py)
    const val FP_PACKAGE_ID = "com.hyundai.oneapp.eu"
    const val FP_CLIENT_NAME = "HyundaiEU"
    const val FP_CLIENT_VERSION = "1.4.0"
    const val FP_OS_CODE = "android"
    const val FP_OS_VERSION = "14"
    const val FP_DEVICE_MODEL = "SM-S918B"
    const val FP_NOTIFICATION_PROVIDER = "FCM"
    const val FP_USER_AGENT = "okhttp/4.12.0"
    const val FP_KEY_PIECES = "OsZDfDuCyVX" + "yfqjCoA2JbX" + "2MrLpGwNBC"

    const val LANGUAGE = "en"
    val DATA_ZONE: ZoneId = ZoneId.of("Europe/Berlin")
}

class BluelinkClient(private val prefs: Prefs) {

    data class Vehicle(val id: String, val name: String, val ccs2: Boolean)

    private class HttpResult(val code: Int, val body: String, val headers: Map<String, List<String>>) {
        fun header(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

        fun allHeaders(name: String): List<String> =
            headers.entries.filter { it.key.equals(name, ignoreCase = true) }.flatMap { it.value }
    }

    // =====================================================================
    // Public API
    // =====================================================================

    /** Full username/password login. Stores the session; credentials are stored by the caller. */
    fun login(username: String, password: String) {
        val deviceId = try {
            registerDevice()
        } catch (e: Exception) {
            // Same fallback as the library: CCI login still works with a random identity.
            prefs.log("Device registration failed (${e.logText}); using random device id")
            UUID.randomUUID().toString()
        }
        prefs.deviceId = deviceId

        val code = signIn(username, password)
        val cci = JSONObject(signedPost("${Bluelink.CCI_API}/auth/v1/token?code=${enc(code)}", deviceId, "").body)
        storeCci(cci)
        exchangeCcsToken()
    }

    fun listVehicles(): List<Vehicle> = withSession {
        val j = apiJson("GET", Bluelink.SPA_API + "vehicles", authHeaders(0), null)
        val arr = j.getJSONObject("resMsg").getJSONArray("vehicles")
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Vehicle(
                id = o.getString("vehicleId"),
                name = o.optString("nickname").ifBlank { o.optString("vehicleName", "Vehicle ${i + 1}") },
                ccs2 = o.optInt("ccuCCS2ProtocolSupport", 0) != 0,
            )
        }
    }

    /** Sends the remote "lock doors" command. Returns the server's message id. */
    fun lockDoors(): String = doorCommand("close")

    /** Sends the remote "unlock doors" command. Returns the server's message id. */
    fun unlockDoors(): String = doorCommand("open")

    /** [action] is "close" (lock) or "open" (unlock), same values for both protocols. */
    private fun doorCommand(action: String): String = withSession {
        val vid = prefs.vehicleId.ifBlank { throw BluelinkException("No vehicle selected") }
        val j = if (!prefs.ccs2) {
            apiJson(
                "POST", Bluelink.SPA_API + "vehicles/$vid/control/door", authHeaders(0),
                JSONObject().put("action", action).put("deviceId", prefs.deviceId).toString()
            )
        } else {
            if (prefs.pin.isBlank()) {
                throw BluelinkException("This car uses the CCS2 protocol: set your Bluelink PIN in the app")
            }
            val control = controlToken()
            val headers = authHeaders(1).apply {
                put("Authorization", control)
                put("AuthorizationCCSP", control)
            }
            apiJson(
                "POST", Bluelink.SPA_API_V2 + "vehicles/$vid/ccs2/control/door", headers,
                JSONObject().put("command", action).toString()
            )
        }
        j.optString("msgId")
    }

    /**
     * The car's last reported status (upstream update_vehicle_with_cached_state: GET ccs2/carstatus/latest,
     * used for every car, not only CCS2). Doesn't wake the car. Returns resMsg; the state is in
     * resMsg.state.Vehicle, e.g. Cabin.Door.Row1.Driver.Open, Body.Trunk.Open, DrivingReady.
     */
    fun carStatus(): JSONObject = withSession {
        val vid = prefs.vehicleId.ifBlank { throw BluelinkException("No vehicle selected") }
        apiJson("GET", Bluelink.SPA_API + "vehicles/$vid/ccs2/carstatus/latest", authHeaders(if (prefs.ccs2) 1 else 0), null)
            .getJSONObject("resMsg")
    }

    /**
     * Polls GET notifications/{id}/records (upstream check_action_status) until the command with [msgId]
     * has a final result: "success", "fail" or "non-response". Returns the full record, or the last one
     * seen ("result" null = still pending) / null if it never showed up within [timeoutSec].
     */
    fun awaitAction(msgId: String, timeoutSec: Int = 60): JSONObject? {
        val vid = prefs.vehicleId
        val end = System.currentTimeMillis() + timeoutSec * 1000L
        var last: JSONObject? = null
        while (System.currentTimeMillis() < end) {
            val j = withSession {
                apiJson("GET", Bluelink.SPA_API + "notifications/$vid/records", authHeaders(if (prefs.ccs2) 1 else 0), null)
            }
            val arr = j.optJSONArray("resMsg")
            last = (0 until (arr?.length() ?: 0)).map { arr!!.getJSONObject(it) }
                .firstOrNull { it.optString("recordId") == msgId } ?: last
            if (last != null && !last.isNull("result")) return last
            Thread.sleep(5000)
        }
        return last
    }

    // =====================================================================
    // Session handling
    // =====================================================================

    /** Ensures a valid token, runs [block]; on auth/device errors repairs the session and retries once. */
    private fun <T> withSession(block: () -> T): T {
        ensureToken()
        return try {
            block()
        } catch (e: BluelinkException) {
            when {
                e.resCode == "4002" -> {
                    prefs.log("Device id rejected; registering a new one")
                    prefs.deviceId = registerDevice()
                }
                e.httpCode == 401 || e.resCode == "7501" || e.message.orEmpty().contains("expired", true) -> {
                    prefs.log("Session expired; renewing")
                    prefs.accessTokenExpiry = 0
                    ensureToken()
                }
                else -> throw e
            }
            block()
        }
    }

    private fun ensureToken() {
        if (prefs.accessToken.isNotBlank() && System.currentTimeMillis() < prefs.accessTokenExpiry) return
        if (prefs.cciRefreshToken.isNotBlank()) {
            try {
                refreshCci()
                return
            } catch (e: Exception) {
                prefs.log("Token refresh failed (${e.logText}); signing in again")
            }
        }
        val user = prefs.username
        val pw = SecretStore.decrypt(prefs.passwordEnc)
        if (user.isBlank() || pw.isNullOrEmpty()) throw BluelinkException("Not signed in to Bluelink")
        login(user, pw)
    }

    // =====================================================================
    // Login steps
    // =====================================================================

    /** Steps 1+2: authorize page (for cookies), RSA key, signin -> authorization code. */
    private fun signIn(username: String, password: String): String {
        val cookies = linkedMapOf<String, String>()
        val ua = mapOf("User-Agent" to Bluelink.UA_MOBILE)

        // 1. Authorize (follow redirects manually so cookies are kept)
        var url = "${Bluelink.IDP_HOST}/auth/api/v2/user/oauth2/authorize?response_type=code" +
            "&client_id=${Bluelink.ONEAPP_CLIENT_ID}&redirect_uri=${Bluelink.ONEAPP_REDIRECT_URI}" +
            "&lang=en&state=ccsp&country=de"
        for (i in 0 until 10) {
            val r = http("GET", url, ua + cookieHeader(cookies), null, followRedirects = false)
            collectCookies(r, cookies)
            val loc = r.header("Location")
            if (r.code in 300..399 && loc != null) {
                url = URL(URL(url), loc).toString()
                if (url.contains("/error?status=400") || url.contains("abusing", true)) {
                    throw BluelinkException("Hyundai blocked the login request (WAF 'abusing request'). Hyundai changed something; check hyundai_kia_connect_api for updates.")
                }
                continue
            }
            if (r.body.contains("abusing", ignoreCase = true)) {
                throw BluelinkException("Hyundai blocked the login request (WAF 'abusing request').")
            }
            break
        }

        // 2. RSA public key
        val certs = JSONObject(http("GET", "${Bluelink.IDP_HOST}/auth/api/v1/accounts/certs", ua + cookieHeader(cookies), null).body)
        val jwk = certs.getJSONObject("retValue")
        val n = BigInteger(1, Base64.getUrlDecoder().decode(jwk.getString("n")))
        val e = BigInteger(1, Base64.getUrlDecoder().decode(jwk.getString("e")))
        val key = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(n, e))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val encryptedPw = cipher.doFinal(password.toByteArray()).joinToString("") { "%02x".format(it) }

        // 3. Sign in
        val form = form(
            "client_id" to Bluelink.ONEAPP_CLIENT_ID,
            "encryptedPassword" to "true",
            "password" to encryptedPw,
            "redirect_uri" to Bluelink.ONEAPP_REDIRECT_URI,
            "scope" to "",
            "nonce" to "",
            "state" to "ccsp",
            "username" to username,
            "connector_session_key" to "",
            "kid" to jwk.optString("kid"),
            "_csrf" to "",
        )
        val r = http(
            "POST", "${Bluelink.IDP_HOST}/auth/account/signin",
            ua + cookieHeader(cookies) + ("Content-Type" to "application/x-www-form-urlencoded"),
            form, followRedirects = false, throwOnError = false
        )
        if (r.code != 302) throw BluelinkException("Sign-in failed: HTTP ${r.code}", r.code, body = r.body)
        val location = r.header("Location").orEmpty()
        val query = queryParams(location)
        query["code"]?.let { return it }
        val err = query["error_description"]
        throw BluelinkException(
            when {
                err != null && err.trim().equals("invalid credentials", true) -> "Wrong email or password"
                err != null -> "Sign-in rejected: $err"
                location.contains("/web/v1/user/authorization") ->
                    "Hyundai wants you to accept new terms: log in once in the Hyundai app/website, then retry"
                location.contains("authorize") ->
                    "Sign-in failed (back at login page). Check email/password" +
                        if (password.length > 20) " – Hyundai may only use the first 20 characters of your password" else ""
                else -> "Unexpected redirect after sign-in: ${location.take(200)}"
            }
        )
    }

    private fun storeCci(j: JSONObject) {
        prefs.cciAccessToken = j.optString("accessToken").removePrefix("Bearer ").trim()
        j.optString("refreshToken").takeIf { it.isNotBlank() }?.let { prefs.cciRefreshToken = it }
        j.optString("nonCcsToken").takeIf { it.isNotBlank() }?.let { prefs.nonCcsToken = it }
        j.optString("nonCcsRefreshToken").takeIf { it.isNotBlank() }?.let { prefs.nonCcsRefreshToken = it }
        j.optString("exchangeableAccessToken").takeIf { it.isNotBlank() }?.let { prefs.exchangeableToken = it }
        j.optString("exchangeableRefreshToken").takeIf { it.isNotBlank() }?.let { prefs.exchangeableRefreshToken = it }
        j.optString("idToken").takeIf { it.isNotBlank() }?.let { prefs.idToken = it }
        if (prefs.cciAccessToken.isBlank()) throw BluelinkException("Token response had no accessToken", body = j.toString())
    }

    /** CCI access token -> CCS bearer token usable on ccapi:8080. */
    private fun exchangeCcsToken() {
        val extra = linkedMapOf(
            "authorization" to "Bearer ${prefs.cciAccessToken}",
            "Authentication" to prefs.nonCcsToken,
        )
        if (prefs.exchangeableToken.isNotBlank()) {
            extra["exchangeable-token"] = prefs.exchangeableToken
            extra["non-ccs-token"] = prefs.nonCcsToken
        }
        val r = signedPost("${Bluelink.CCI_API}/auth/v1/token-exchange?serviceType=CCS", prefs.deviceId, "", extra)
        val j = JSONObject(r.body)
        val ccs = j.optString("accessToken").ifBlank { j.optString("ccsAccessToken") }
        if (ccs.isBlank()) throw BluelinkException("CCS token exchange returned no token", body = r.body)
        val ttl = maxOf(j.optLong("expiresTime", 3600) - 360, 300)
        prefs.accessToken = "Bearer $ccs"
        prefs.accessTokenExpiry = System.currentTimeMillis() + ttl * 1000
    }

    private fun refreshCci() {
        // Field order matches the library; body is signed exactly as sent.
        val body = "{" + listOf(
            "accessToken" to prefs.cciAccessToken,
            "refreshToken" to prefs.cciRefreshToken,
            "exchangeableAccessToken" to prefs.exchangeableToken,
            "exchangeableRefreshToken" to prefs.exchangeableRefreshToken,
            "nonCcsToken" to prefs.nonCcsToken,
            "nonCcsRefreshToken" to prefs.nonCcsRefreshToken,
            "idToken" to prefs.idToken,
        ).joinToString(",") { (k, v) -> "${JSONObject.quote(k)}:${JSONObject.quote(v)}" } + "}"
        val r = signedPost(
            "${Bluelink.CCI_API}/auth/v2/token-refresh", prefs.deviceId, body,
            mapOf("Content-Type" to "application/json")
        )
        storeCci(JSONObject(r.body).let { if (!it.has("accessToken")) it.put("accessToken", prefs.cciAccessToken) else it })
        // A Set-Cookie "t=" may carry an updated exchangeable token.
        r.allHeaders("Set-Cookie").firstNotNullOfOrNull { Regex("(?:^|;\\s*)t=([^;]+)").find(it)?.groupValues?.get(1) }
            ?.let { prefs.exchangeableToken = it }
        exchangeCcsToken()
    }

    /** POST to a fingerprint-gated CCI endpoint. */
    private fun signedPost(url: String, deviceId: String, body: String, extra: Map<String, String> = emptyMap()): HttpResult {
        val tz = Bluelink.DATA_ZONE.rules.getOffset(Instant.now()).id.let { if (it == "Z") "+00:00" else it }
        val headers = linkedMapOf(
            "client-id" to Bluelink.FP_PACKAGE_ID,
            "client-name" to Bluelink.FP_CLIENT_NAME,
            "client-version" to Bluelink.FP_CLIENT_VERSION,
            "client-os-code" to Bluelink.FP_OS_CODE,
            "client-os-version" to Bluelink.FP_OS_VERSION,
            "client-device-id" to deviceId,
            "client-device-model" to Bluelink.FP_DEVICE_MODEL,
            "client-notification-provider-type" to Bluelink.FP_NOTIFICATION_PROVIDER,
            "locale" to Bluelink.LANGUAGE.uppercase(),
            "timezone" to tz,
            "App-Request-Id" to UUID.randomUUID().toString().replace("-", "").take(24).uppercase() +
                "_" + deviceId.replace("-", "") + "_AOS",
            "X-Brand" to "Hyundai",
            "X-Region" to "eu",
            "User-Agent" to Bluelink.FP_USER_AGENT,
            "Accept" to "*/*",
            "Accept-Language" to Bluelink.LANGUAGE,
        )
        val ts = System.currentTimeMillis().toString()
        headers["X-Timestamp"] = ts
        headers["X-Fingerprint"] = fingerprint(headers, ts, body)
        headers.putAll(extra)
        val r = http("POST", url, headers, body, throwOnError = false)
        if (r.code != 200) {
            val gate = runCatching { JSONObject(r.body).optInt("code") }.getOrNull()
            val hint = if (gate in setOf(9035, 9036, 9037)) " (fingerprint rejected – Hyundai rotated the app keys; check cci_fingerprint.py in hyundai_kia_connect_api)" else ""
            throw BluelinkException("HTTP ${r.code} from ${URL(url).path}$hint", r.code, body = r.body)
        }
        return r
    }

    /** HMAC-SHA256: key = identity + key pieces; msg = identity + os-version + timestamp + body (no whitespace). */
    private fun fingerprint(h: Map<String, String>, ts: String, body: String): String {
        val identity = h["client-id"] + h["client-name"] + h["client-version"] + h["client-os-code"]
        val msg = identity + h["client-os-version"] + ts + body.replace(Regex("[ \\t\\n\\x0B\\f\\r]+"), "")
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec((identity + Bluelink.FP_KEY_PIECES).toByteArray(), "HmacSHA256"))
        return mac.doFinal(msg.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    // =====================================================================
    // Classic vehicle API (ccapi:8080)
    // =====================================================================

    /** Registers this install as a Bluelink "device" (needed for commands). */
    private fun registerDevice(): String {
        val body = JSONObject()
            .put("pushRegId", randomHex(32))
            .put("pushType", Bluelink.PUSH_TYPE)
            .put("uuid", UUID.randomUUID().toString())
        val headers = mutableMapOf(
            "ccsp-service-id" to Bluelink.CCSP_SERVICE_ID,
            "ccsp-application-id" to Bluelink.APP_ID,
            "Stamp" to stamp(),
            "Content-Type" to "application/json;charset=UTF-8",
            "User-Agent" to Bluelink.UA_OKHTTP3,
        )
        val j = apiJson("POST", Bluelink.SPA_API + "notifications/register", headers, body.toString())
        return j.getJSONObject("resMsg").getString("deviceId")
    }

    /** PIN -> control token, required for remote commands on CCS2 cars. */
    private fun controlToken(): String {
        val headers = mapOf(
            "Authorization" to prefs.accessToken,
            "Content-type" to "application/json",
            "User-Agent" to Bluelink.UA_OKHTTP3,
        )
        val body = JSONObject().put("deviceId", prefs.deviceId).put("pin", prefs.pin).toString()
        val j = JSONObject(http("PUT", Bluelink.USER_API + "pin?token=", headers, body, throwOnError = false).body)
        val t = j.optString("controlToken")
        if (t.isBlank()) throw BluelinkException("PIN verification failed – check the Bluelink PIN")
        return "Bearer $t"
    }

    private fun authHeaders(ccs2: Int): MutableMap<String, String> = mutableMapOf(
        "Authorization" to prefs.accessToken,
        "ccsp-service-id" to Bluelink.CCSP_SERVICE_ID,
        "ccsp-application-id" to Bluelink.APP_ID,
        "Stamp" to stamp(),
        "ccsp-device-id" to prefs.deviceId,
        "Ccuccs2protocolsupport" to ccs2.toString(),
        "Content-Type" to "application/json;charset=UTF-8",
        "User-Agent" to Bluelink.UA_OKHTTP3,
    )

    /** "Stamp" header: base64( CFB xor "<appId>:<unix seconds>" ). */
    private fun stamp(): String {
        val raw = "${Bluelink.APP_ID}:${System.currentTimeMillis() / 1000}".toByteArray()
        val cfb = Base64.getDecoder().decode(Bluelink.CFB_B64)
        val out = ByteArray(minOf(raw.size, cfb.size)) { i -> (raw[i].toInt() xor cfb[i].toInt()).toByte() }
        return Base64.getEncoder().encodeToString(out)
    }

    /** ccapi call + the library's error check (retCode "F" -> resCode/resMsg). */
    private fun apiJson(method: String, url: String, headers: Map<String, String>, body: String?): JSONObject {
        val r = http(method, url, headers, body, throwOnError = false)
        val j = runCatching { JSONObject(r.body) }.getOrNull()
            ?: throw BluelinkException("HTTP ${r.code} from ${URL(url).path}", r.code, body = r.body)
        if (j.optString("retCode") == "F" || r.code !in 200..299) {
            val resCode = j.optString("resCode")
            val msg = j.optString("resMsg").ifBlank { j.optString("error") }
            throw BluelinkException(
                "Bluelink error ${resCode.ifBlank { "HTTP ${r.code}" }}" + if (msg.isBlank()) "" else ": $msg",
                r.code, resCode, body = r.body, showBody = msg.isBlank(),
            )
        }
        return j
    }

    // =====================================================================
    // HTTP plumbing
    // =====================================================================

    private fun http(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        followRedirects: Boolean = true,
        throwOnError: Boolean = true,
    ): HttpResult {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.instanceFollowRedirects = followRedirects
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null || method == "POST" || method == "PUT") {
                val bytes = (body ?: "").toByteArray()
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = if (code < 400) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (throwOnError && code !in 200..399) {
                throw BluelinkException("HTTP $code from ${URL(url).path}", code, body = text)
            }
            return HttpResult(code, text, conn.headerFields.filterKeys { it != null })
        } finally {
            conn.disconnect()
        }
    }

    private fun collectCookies(r: HttpResult, jar: MutableMap<String, String>) {
        r.allHeaders("Set-Cookie").forEach { c ->
            val kv = c.substringBefore(';')
            val name = kv.substringBefore('=').trim()
            if (name.isNotEmpty()) jar[name] = kv.substringAfter('=', "")
        }
    }

    private fun cookieHeader(jar: Map<String, String>): Map<String, String> =
        if (jar.isEmpty()) emptyMap() else mapOf("Cookie" to jar.entries.joinToString("; ") { "${it.key}=${it.value}" })

    private fun queryParams(url: String): Map<String, String> =
        url.substringAfter('?', "").split('&').filter { '=' in it }.associate {
            java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to
                java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun form(vararg pairs: Pair<String, String>) =
        pairs.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }

    private fun randomHex(bytes: Int): String {
        val b = ByteArray(bytes).also { SecureRandom().nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }
    }
}
