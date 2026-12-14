package app.hyundaiautolock

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlin.concurrent.thread

/** Fires on any Bluetooth connect/disconnect; only reacts to the configured car. */
class BluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        if (!prefs.enabled || prefs.carAddress.isBlank()) return

        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
        if (!device?.address.equals(prefs.carAddress, ignoreCase = true)) return

        when (intent.action) {
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                prefs.log("Car disconnected – locking in ${prefs.delaySeconds}s unless it reconnects")
                LockScheduler.schedule(context, prefs.delaySeconds)
            }
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                // cancelIfPending() reads WorkManager's database, so do it off the main thread.
                val done = goAsync()
                thread {
                    try {
                        val cancelled = LockScheduler.cancelIfPending(context)
                        prefs.log(if (cancelled) "Car connected – pending lock cancelled" else "Car connected")
                    } finally {
                        done.finish()
                    }
                }
            }
        }
    }
}

/** Buttons on the countdown notification. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        when (intent.action) {
            ACTION_CANCEL -> {
                prefs.log("Pending lock cancelled from notification")
                LockScheduler.cancel(context)
            }
            ACTION_LOCK_NOW -> {
                prefs.log("Lock now pressed")
                LockScheduler.lockNow(context)
            }
        }
    }

    companion object {
        const val ACTION_CANCEL = "app.hyundaiautolock.CANCEL"
        const val ACTION_LOCK_NOW = "app.hyundaiautolock.LOCK_NOW"
    }
}
