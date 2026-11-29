package app.ioniqlock

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Settings screen. Built in code to keep the project small. */
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private lateinit var enabledSwitch: Switch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        requestRuntimePermissions()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 32, 40, 32)
        }
        fun add(v: View) = root.addView(v)
        fun header(t: String) = add(TextView(this).apply {
            text = t; textSize = 18f; setTypeface(typeface, Typeface.BOLD); setPadding(0, 32, 0, 8)
        })
        fun button(t: String, onClick: () -> Unit) = add(Button(this).apply {
            text = t; setOnClickListener { onClick() }
        })

        statusView = TextView(this).apply { textSize = 15f }
        add(statusView)

        enabledSwitch = Switch(this).apply {
            text = "Auto-lock when the car's Bluetooth disconnects"
            isChecked = prefs.enabled
            setPadding(0, 24, 0, 0)
            setOnCheckedChangeListener { _, on -> prefs.enabled = on; refresh() }
        }
        add(enabledSwitch)

        header("1. Hyundai Bluelink account")
        button("Sign in to Bluelink") {
            startActivityForResult(Intent(this, LoginActivity::class.java), REQ_LOGIN)
        }
        button("…or paste a refresh token") { pasteRefreshToken() }
        button("Set Bluelink PIN (only if lock fails without it)") { setPin() }

        header("2. Vehicle")
        button("Choose vehicle") { chooseVehicle() }

        header("3. Car Bluetooth")
        button("Choose the car's Bluetooth device") { chooseCarBluetooth() }

        header("4. Delay")
        button("Set delay before locking") { setDelay() }

        header("Test & reliability")
        button("Lock the car now (test)") {
            prefs.log("Manual test lock")
            LockScheduler.lockNow(this)
            Toast.makeText(this, "Lock command queued", Toast.LENGTH_SHORT).show()
        }
        button("Simulate disconnect (uses delay, cancel from notification)") {
            prefs.log("Simulated disconnect")
            LockScheduler.schedule(this, prefs.delaySeconds)
        }
        button("Allow running in background (battery)") { requestBatteryExemption() }

        header("Log")
        logView = TextView(this).apply { textSize = 12f; typeface = Typeface.MONOSPACE }
        add(logView)

        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_LOGIN && resultCode == RESULT_OK && prefs.vehicleId.isBlank()) chooseVehicle()
    }

    private fun refresh() {
        val pm = getSystemService(PowerManager::class.java)
        val unrestricted = pm.isIgnoringBatteryOptimizations(packageName)
        val ok = "✔"; val no = "✘"
        statusView.text = buildString {
            appendLine("${if (prefs.refreshToken.isNotBlank()) ok else no} Bluelink: " +
                if (prefs.refreshToken.isNotBlank()) "signed in" else "not signed in")
            appendLine("${if (prefs.vehicleId.isNotBlank()) ok else no} Vehicle: " +
                prefs.vehicleName.ifBlank { "not chosen" } + if (prefs.ccs2) " (CCS2)" else "")
            appendLine("${if (prefs.carAddress.isNotBlank()) ok else no} Car Bluetooth: " +
                prefs.carName.ifBlank { "not chosen" })
            appendLine("$ok Delay: ${prefs.delaySeconds}s")
            append("${if (unrestricted) ok else no} Background: " + if (unrestricted) "unrestricted" else "may be restricted")
        }
        enabledSwitch.isChecked = prefs.enabled
        logView.text = prefs.logText.ifBlank { "(empty)" }
    }

    private fun background(label: String, work: () -> Unit) {
        Toast.makeText(this, "$label…", Toast.LENGTH_SHORT).show()
        Thread {
            val r = runCatching(work)
            runOnUiThread {
                r.onFailure {
                    prefs.log("$label failed: ${it.message}")
                    AlertDialog.Builder(this).setTitle("$label failed").setMessage(it.message).show()
                }
                refresh()
            }
        }.start()
    }

    private fun pasteRefreshToken() {
        val input = EditText(this).apply { hint = "refresh token" }
        AlertDialog.Builder(this)
            .setTitle("Bluelink refresh token")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val t = input.text.toString()
                if (t.isNotBlank()) background("Validating token") {
                    BluelinkClient(prefs).useRefreshToken(t)
                    prefs.log("Refresh token saved")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setPin() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setText(prefs.pin)
        }
        AlertDialog.Builder(this)
            .setTitle("Bluelink PIN (leave empty to clear)")
            .setView(input)
            .setPositiveButton("Save") { _, _ -> prefs.pin = input.text.toString().trim(); refresh() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseVehicle() {
        Toast.makeText(this, "Loading vehicles…", Toast.LENGTH_SHORT).show()
        Thread {
            val r = runCatching { BluelinkClient(prefs).listVehicles() }
            runOnUiThread {
                r.onSuccess { vehicles ->
                    if (vehicles.isEmpty()) {
                        Toast.makeText(this, "No vehicles on this account", Toast.LENGTH_LONG).show()
                        return@onSuccess
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Choose vehicle")
                        .setItems(vehicles.map { it.name }.toTypedArray()) { _, i ->
                            val v = vehicles[i]
                            prefs.vehicleId = v.id
                            prefs.vehicleName = v.name
                            prefs.ccs2 = v.ccs2
                            prefs.log("Vehicle selected: ${v.name} (ccs2=${v.ccs2})")
                            refresh()
                        }
                        .show()
                }.onFailure {
                    prefs.log("Loading vehicles failed: ${it.message}")
                    AlertDialog.Builder(this).setTitle("Could not load vehicles").setMessage(it.message).show()
                    refresh()
                }
            }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun chooseCarBluetooth() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_PERMS)
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        val devices = adapter?.bondedDevices?.sortedBy { it.name ?: "" }.orEmpty()
        if (devices.isEmpty()) {
            Toast.makeText(this, "No paired Bluetooth devices", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Which one is your car?")
            .setItems(devices.map { "${it.name ?: "?"}\n${it.address}" }.toTypedArray()) { _, i ->
                prefs.carAddress = devices[i].address
                prefs.carName = devices[i].name ?: devices[i].address
                prefs.log("Car Bluetooth set to ${prefs.carName}")
                refresh()
            }
            .show()
    }

    private fun setDelay() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(prefs.delaySeconds.toString())
        }
        AlertDialog.Builder(this)
            .setTitle("Seconds to wait after disconnect")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                input.text.toString().toIntOrNull()?.let { prefs.delaySeconds = it.coerceIn(0, 3600) }
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        )
    }

    private fun requestRuntimePermissions() {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) requestPermissions(wanted.toTypedArray(), REQ_PERMS)
    }

    companion object {
        private const val REQ_LOGIN = 1
        private const val REQ_PERMS = 2
    }
}
