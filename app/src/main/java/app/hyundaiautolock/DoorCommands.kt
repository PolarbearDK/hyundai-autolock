package app.hyundaiautolock

import org.json.JSONObject
import java.io.IOException

/** Lock/unlock with confirmation from the car, recorded in the command history (main screen list). */
object DoorCommands {
    /** [refused]: Bluelink took the command but the car said no (door open, car on…); worth retrying. */
    class Outcome(val success: Boolean, val message: String, val refused: Boolean = false)

    /**
     * Sends the command, then waits up to a minute for the car's answer (Bluelink accepting the command
     * only means the server took it). Blocking; call off the main thread.
     *
     * A network error before Bluelink accepted the command is rethrown unrecorded when [rethrowNetworkErrors]
     * is set, so the lock worker can retry. Otherwise every attempt ends up in the history.
     */
    fun send(prefs: Prefs, unlock: Boolean, manual: Boolean, rethrowNetworkErrors: Boolean = false): Outcome {
        val verb = if (unlock) "Unlock" else "Lock"
        val client = BluelinkClient(prefs)
        val msgId = try {
            if (unlock) client.unlockDoors() else client.lockDoors()
        } catch (e: IOException) {
            if (rethrowNetworkErrors) throw e
            return fail(prefs, unlock, manual, "$verb FAILED (network)", "Network error: ${e.message}", "Network error: ${e.logText}")
        } catch (e: Exception) {
            return fail(prefs, unlock, manual, "$verb FAILED", e.message ?: e.toString(), e.logText)
        }
        prefs.log("$verb command accepted by Bluelink (msgId=$msgId)")
        val id = prefs.addCommand(unlock, manual)

        val record = runCatching { client.awaitAction(msgId) }
            .onFailure { prefs.log("Could not get the car's answer: ${it.logText}") }
            .getOrNull()
        val result = record?.takeUnless { it.isNull("result") }?.optString("result")
        prefs.log("$verb result: ${result ?: "no answer from the car"} ${record ?: ""}")
        return if (result == "success") {
            prefs.finishCommand(id, success = true)
            Outcome(true, record.optString("record").removePrefix("[Success]").trim())
        } else {
            val reason = when (result) {
                "fail" -> refusalReason(prefs, client, record.optString("record"))
                "non-response" -> "No answer from the car"
                else -> "No answer from the car within a minute"
            }
            prefs.finishCommand(id, success = false, reason = reason)
            Outcome(false, reason, refused = result == "fail")
        }
    }

    /**
     * The car's own message ("[Fail] Cannot lock doors. Please check your vehicle status.") doesn't say why.
     * Reads the car's last reported status and names what's open or on, e.g. "Tailgate open".
     */
    private fun refusalReason(prefs: Prefs, client: BluelinkClient, carMessage: String): String {
        val fallback = carMessage.ifBlank { "The car refused the command" }
        val status = runCatching { client.carStatus() }
            .onFailure { prefs.log("Could not read car status: ${it.logText}") }
            .getOrNull() ?: return fallback
        val state = status.optJSONObject("state")?.optJSONObject("Vehicle")
        if (state == null) {
            prefs.log("Car status without state: $status")
            return fallback
        }
        val checks = listOf(
            "Cabin.Door.Row1.Driver.Open" to "Driver's door open",
            "Cabin.Door.Row1.Passenger.Open" to "Passenger door open",
            "Cabin.Door.Row2.Left.Open" to "Rear left door open",
            "Cabin.Door.Row2.Right.Open" to "Rear right door open",
            "Body.Trunk.Open" to "Tailgate open",
            "Body.Hood.Open" to "Bonnet open",
            "DrivingReady" to "Car is on",
            "Electronics.PowerSupply.Accessory" to "Car is in accessory mode",
        )
        // Log the raw values, so a wrong guess about a field can be checked afterwards.
        prefs.log("Car status (${status.optString("lastUpdateTime", "?")}): " +
            checks.joinToString(", ") { (path, _) -> "${path.substringAfter('.')}=${value(state, path)}" })
        val causes = checks.filter { (path, _) -> isOn(value(state, path)) }.map { it.second }
        return if (causes.isEmpty()) fallback else "Car refused: ${causes.joinToString(", ")}"
    }

    private fun value(o: JSONObject, path: String): Any? =
        path.split('.').fold(o as Any?) { node, key -> (node as? JSONObject)?.opt(key) }

    private fun isOn(v: Any?): Boolean = when (v) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v == "1" || v.equals("true", ignoreCase = true)
        else -> false
    }

    /** [reason] goes to the command history (short); [logReason] to the log, with the server's whole response. */
    private fun fail(
        prefs: Prefs, unlock: Boolean, manual: Boolean, logPrefix: String, reason: String, logReason: String = reason,
    ): Outcome {
        prefs.log("$logPrefix: $logReason")
        prefs.addCommand(unlock, manual, Prefs.FAILED, reason)
        return Outcome(false, reason)
    }
}
