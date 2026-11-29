package app.hyundaiautolock

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Runs after the delay, sends the lock command and waits for the car to confirm it. */
class LockWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = Prefs(applicationContext)
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        val lastAttempt = runAttemptCount >= MAX_RETRIES
        try {
            val o = DoorCommands.send(prefs, unlock = false, manual = manual, rethrowNetworkErrors = !lastAttempt)
            if (o.success) {
                LockScheduler.showResult(applicationContext, "Car locked",
                    o.message.ifBlank { "${prefs.vehicleName} confirmed the lock." })
            } else {
                LockScheduler.showResult(applicationContext, "Could not lock car", o.message)
            }
            Result.success()
        } catch (e: IOException) {
            // Network trouble before Bluelink got the command (e.g. walking out of Wi-Fi range): retry.
            prefs.log("Network error: ${e.message} (attempt ${runAttemptCount + 1})")
            Result.retry()
        }
    }

    companion object {
        const val KEY_MANUAL = "manual"
        private const val MAX_RETRIES = 4
    }
}
