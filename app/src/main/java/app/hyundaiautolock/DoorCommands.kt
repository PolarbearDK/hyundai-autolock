package app.hyundaiautolock

import java.io.IOException

/** Lock/unlock with confirmation from the car, recorded in the command history (main screen list). */
object DoorCommands {
    class Outcome(val success: Boolean, val message: String)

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
            return fail(prefs, unlock, manual, "$verb FAILED (network)", "Network error: ${e.message}")
        } catch (e: Exception) {
            return fail(prefs, unlock, manual, "$verb FAILED", e.message ?: e.toString())
        }
        prefs.log("$verb command accepted by Bluelink (msgId=$msgId)")
        val id = prefs.addCommand(unlock, manual)

        val record = runCatching { client.awaitAction(msgId) }
            .onFailure { prefs.log("Could not get the car's answer: ${it.message}") }
            .getOrNull()
        val result = record?.takeUnless { it.isNull("result") }?.optString("result")
        prefs.log("$verb result: ${result ?: "no answer from the car"} ${record ?: ""}")
        return if (result == "success") {
            prefs.finishCommand(id, success = true)
            Outcome(true, record.optString("record").removePrefix("[Success]").trim())
        } else {
            val reason = when (result) {
                "fail" -> record.optString("record").ifBlank { "The car refused the command" }
                "non-response" -> "No answer from the car"
                else -> "No answer from the car within a minute"
            }
            prefs.finishCommand(id, success = false, reason = reason)
            Outcome(false, reason)
        }
    }

    private fun fail(prefs: Prefs, unlock: Boolean, manual: Boolean, logPrefix: String, reason: String): Outcome {
        prefs.log("$logPrefix: $reason")
        prefs.addCommand(unlock, manual, Prefs.FAILED, reason)
        return Outcome(false, reason)
    }
}
