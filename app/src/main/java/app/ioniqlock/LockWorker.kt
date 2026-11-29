package app.ioniqlock

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Runs after the delay and sends the lock command to Bluelink. */
class LockWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = Prefs(applicationContext)
        try {
            val msgId = BluelinkClient(prefs).lockDoors()
            prefs.log("Lock command accepted by Bluelink (msgId=$msgId)")
            LockScheduler.showResult(applicationContext, "Car locked", "Lock command sent to ${prefs.vehicleName}.")
            Result.success()
        } catch (e: IOException) {
            // Network trouble (e.g. walking out of Wi-Fi range): retry a few times.
            prefs.log("Network error: ${e.message} (attempt ${runAttemptCount + 1})")
            if (runAttemptCount < 4) {
                Result.retry()
            } else {
                LockScheduler.showResult(applicationContext, "Could not lock car", "Network error: ${e.message}")
                Result.failure()
            }
        } catch (e: Exception) {
            prefs.log("Lock FAILED: ${e.message}")
            LockScheduler.showResult(applicationContext, "Could not lock car", e.message ?: e.toString())
            Result.failure()
        }
    }
}
