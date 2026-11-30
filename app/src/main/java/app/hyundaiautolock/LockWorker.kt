package app.hyundaiautolock

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Runs after the delay, sends the lock command and waits for the car to confirm it.
 * If the car refuses (door or tailgate open, car on…), tries again after [REFUSAL_RETRY_DELAYS];
 * reconnecting to the car cancels those retries like any pending lock.
 */
class LockWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = Prefs(applicationContext)
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        val refusals = inputData.getInt(KEY_REFUSALS, 0)
        val lastAttempt = runAttemptCount >= MAX_RETRIES
        try {
            val o = DoorCommands.send(prefs, unlock = false, manual = manual, rethrowNetworkErrors = !lastAttempt)
            when {
                o.success -> LockScheduler.showResult(applicationContext, "Car locked",
                    o.message.ifBlank { "${prefs.vehicleName} confirmed the lock." })
                o.refused && refusals < REFUSAL_RETRY_DELAYS.size -> {
                    val delay = REFUSAL_RETRY_DELAYS[refusals]
                    prefs.log("Car refused the lock – trying again in ${delay}s (retry ${refusals + 1} of ${REFUSAL_RETRY_DELAYS.size})")
                    LockScheduler.scheduleRetry(applicationContext, delay, manual, refusals + 1, o.message)
                }
                else -> LockScheduler.showResult(applicationContext, "Could not lock car", o.message)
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
        const val KEY_REFUSALS = "refusals"
        private const val MAX_RETRIES = 4
        /** Seconds to wait before retrying after the car refused: 1 minute, then 2 more (3 minutes after the first). */
        private val REFUSAL_RETRY_DELAYS = listOf(60, 120)
    }
}
