package app.hyundaiautolock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/** Schedules / cancels the delayed lock and shows the countdown notification. */
object LockScheduler {
    private const val WORK_NAME = "lock-car"
    private const val CHANNEL_PENDING = "pending"
    private const val CHANNEL_RESULT = "result"
    const val NOTIF_PENDING = 1
    const val NOTIF_RESULT = 2

    /** [manual] only labels the command in the history ("manual" vs "auto"). */
    fun schedule(context: Context, delaySeconds: Int, manual: Boolean = false) {
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request(delaySeconds, manual, 0))
        showPending(context, delaySeconds,
            if (delaySeconds > 0) "Car will lock" else "Locking car…", "Car Bluetooth disconnected")
    }

    /**
     * Called by the running [LockWorker] after the car refused. Appended to the same unique work (REPLACE
     * would cancel the caller), so a reconnect or a new disconnect cancels it like the first attempt.
     */
    fun scheduleRetry(context: Context, delaySeconds: Int, manual: Boolean, refusals: Int, reason: String) {
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request(delaySeconds, manual, refusals))
        showPending(context, delaySeconds, "Car refused to lock – trying again", reason)
    }

    private fun request(delaySeconds: Int, manual: Boolean, refusals: Int) =
        OneTimeWorkRequestBuilder<LockWorker>()
            .setInitialDelay(delaySeconds.toLong(), TimeUnit.SECONDS)
            .setInputData(workDataOf(LockWorker.KEY_MANUAL to manual, LockWorker.KEY_REFUSALS to refusals))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()

    fun lockNow(context: Context) = schedule(context, 0, manual = true)

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        nm(context).cancel(NOTIF_PENDING)
    }

    /** Like [cancel], but returns whether a lock was waiting or running. Blocking (reads WorkManager's database). */
    fun cancelIfPending(context: Context): Boolean {
        val pending = runCatching {
            WorkManager.getInstance(context).getWorkInfosForUniqueWork(WORK_NAME).get().any { !it.state.isFinished }
        }.getOrDefault(false)
        cancel(context)
        return pending
    }

    private fun showPending(context: Context, delaySeconds: Int, title: String, text: String) {
        ensureChannels(context)
        val n = Notification.Builder(context, CHANNEL_PENDING)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setWhen(System.currentTimeMillis() + delaySeconds * 1000L)
            .setShowWhen(true)
            .setUsesChronometer(delaySeconds > 0)
            .setChronometerCountDown(true)
            .setOngoing(true)
            .setContentIntent(activityIntent(context))
            .addAction(action(context, "Cancel", ActionReceiver.ACTION_CANCEL, 10))
            .addAction(action(context, "Lock now", ActionReceiver.ACTION_LOCK_NOW, 11))
            .build()
        notify(context, NOTIF_PENDING, n)
    }

    fun showResult(context: Context, title: String, text: String) {
        ensureChannels(context)
        nm(context).cancel(NOTIF_PENDING)
        val n = Notification.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(activityIntent(context))
            .build()
        notify(context, NOTIF_RESULT, n)
    }

    private fun notify(context: Context, id: Int, n: Notification) {
        try {
            nm(context).notify(id, n)
        } catch (_: SecurityException) {
            // Notification permission not granted; locking still works.
        }
    }

    private fun action(context: Context, label: String, act: String, req: Int): Notification.Action {
        val pi = PendingIntent.getBroadcast(
            context, req,
            Intent(context, ActionReceiver::class.java).setAction(act),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Action.Builder(null, label, pi).build()
    }

    private fun activityIntent(context: Context) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    private fun ensureChannels(context: Context) {
        nm(context).createNotificationChannel(
            NotificationChannel(CHANNEL_PENDING, "Pending lock", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { setSound(null, null) }
        )
        nm(context).createNotificationChannel(
            NotificationChannel(CHANNEL_RESULT, "Lock result", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun nm(context: Context) = context.getSystemService(NotificationManager::class.java)
}
