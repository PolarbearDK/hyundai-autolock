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
import android.view.Gravity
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
    private lateinit var incompleteView: TextView
    private lateinit var logView: TextView
    private lateinit var enabledSwitch: Switch
    private lateinit var stepBluelink: Step
    private lateinit var stepVehicle: Step
    private lateinit var stepPin: Step
    private lateinit var stepBluetooth: Step
    private lateinit var stepDelay: Step
    private lateinit var stepBackground: Step

    /** A numbered setup step: header with a green check on the right, one button, value line below it. */
    private class Step(
        val title: String,
        val section: View,
        val titleView: TextView,
        private val check: TextView,
        private val value: TextView,
    ) {
        /** done = null means the step has no completion state (no check is ever shown). */
        fun show(done: Boolean?, valueText: String) {
            check.visibility = if (done == true) View.VISIBLE else View.INVISIBLE
            value.text = valueText
        }
    }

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

        enabledSwitch = Switch(this).apply {
            text = "Auto-lock when the car's Bluetooth disconnects"
            isChecked = prefs.enabled
            setOnCheckedChangeListener { _, on -> prefs.enabled = on; refresh() }
        }
        add(enabledSwitch)
        incompleteView = TextView(this).apply { textSize = 14f; alpha = 0.7f; setPadding(0, 8, 0, 0) }
        add(incompleteView)

        fun step(title: String, buttonText: String, onClick: () -> Unit): Step {
            val titleView = TextView(this).apply {
                textSize = 18f; setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val check = TextView(this).apply {
                text = "✓"; textSize = 22f; setTypeface(typeface, Typeface.BOLD)
                setTextColor(getColor(R.color.check_green))
                visibility = View.INVISIBLE
            }
            val value = TextView(this).apply { textSize = 14f; alpha = 0.7f; setPadding(0, 4, 0, 0) }
            val section = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 32, 0, 0)
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, 8)
                    addView(titleView)
                    addView(check)
                })
                addView(Button(this@MainActivity).apply { text = buttonText; setOnClickListener { onClick() } })
                addView(value)
            }
            add(section)
            return Step(title, section, titleView, check, value)
        }

        stepBluelink = step("Hyundai Bluelink account", "Sign in to Bluelink") { signIn() }
        stepVehicle = step("Vehicle", "Choose vehicle") { chooseVehicle() }
        stepPin = step("Bluelink PIN", "Set Bluelink PIN") { setPin() }
        stepBluetooth = step("Car Bluetooth", "Choose the car's Bluetooth device") { chooseCarBluetooth() }
        stepDelay = step("Delay", "Set delay before locking") { setDelay() }
        stepBackground = step("Background", "Allow running in background (battery)") { requestBatteryExemption() }

        header("Test")
        button("Lock the car now (test)") {
            prefs.log("Manual test lock")
            LockScheduler.lockNow(this)
            Toast.makeText(this, "Lock command queued", Toast.LENGTH_SHORT).show()
        }
        button("Simulate disconnect (uses delay, cancel from notification)") {
            prefs.log("Simulated disconnect")
            LockScheduler.schedule(this, prefs.delaySeconds)
        }

        header("Log")
        logView = TextView(this).apply { textSize = 12f; typeface = Typeface.MONOSPACE }
        add(logView)

        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val pm = getSystemService(PowerManager::class.java)
        val unrestricted = pm.isIgnoringBatteryOptimizations(packageName)
        val vehicleChosen = prefs.vehicleId.isNotBlank()
        stepBluelink.show(prefs.signedIn,
            if (prefs.signedIn) "Signed in as ${prefs.username}" else "Not signed in")
        stepVehicle.show(vehicleChosen,
            if (vehicleChosen) prefs.vehicleName + if (prefs.ccs2) " (CCS2)" else "" else "No vehicle chosen")
        stepPin.section.visibility = if (prefs.ccs2) View.VISIBLE else View.GONE
        stepPin.show(prefs.pin.isNotBlank(),
            if (prefs.pin.isNotBlank()) "PIN saved" else "Your car needs the Bluelink PIN to lock")
        stepBluetooth.show(prefs.carAddress.isNotBlank(), prefs.carName.ifBlank { "No device chosen" })
        stepDelay.show(null, "${prefs.delaySeconds} seconds")
        stepBackground.show(unrestricted, if (unrestricted) "Unrestricted" else "May be restricted by battery optimisation")

        // Number the visible steps, so hiding the PIN step doesn't leave a gap.
        var n = 0
        for (s in listOf(stepBluelink, stepVehicle, stepPin, stepBluetooth, stepDelay, stepBackground)) {
            if (s.section.visibility == View.VISIBLE) s.titleView.text = "${++n}. ${s.title}"
        }

        val complete = prefs.signedIn && vehicleChosen && (!prefs.ccs2 || prefs.pin.isNotBlank()) &&
            prefs.carAddress.isNotBlank() && unrestricted
        incompleteView.text = "Setup incomplete. Finish the steps without a ✓ below."
        incompleteView.visibility = if (complete) View.GONE else View.VISIBLE
        enabledSwitch.isChecked = prefs.enabled
        logView.text = prefs.logText.ifBlank { "(empty)" }
    }

    private fun signIn() {
        val email = EditText(this).apply {
            hint = "Email"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setText(prefs.username)
        }
        val password = EditText(this).apply {
            hint = "Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(email)
            addView(password)
        }
        AlertDialog.Builder(this)
            .setTitle("Hyundai account (Bluelink Europe)")
            .setView(form)
            .setPositiveButton("Sign in") { _, _ ->
                val user = email.text.toString().trim()
                val pw = password.text.toString()
                if (user.isEmpty() || pw.isEmpty()) return@setPositiveButton
                Toast.makeText(this, "Signing in…", Toast.LENGTH_SHORT).show()
                Thread {
                    val r = runCatching {
                        prefs.clearSession()
                        BluelinkClient(prefs).login(user, pw)
                        prefs.username = user
                        prefs.passwordEnc = SecretStore.encrypt(pw)
                    }
                    runOnUiThread {
                        r.onSuccess {
                            prefs.log("Signed in to Bluelink as $user")
                            refresh()
                            if (prefs.vehicleId.isBlank()) chooseVehicle()
                        }.onFailure {
                            prefs.log("Sign-in failed: ${it.message}")
                            AlertDialog.Builder(this).setTitle("Sign-in failed").setMessage(it.message).show()
                            refresh()
                        }
                    }
                }.start()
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
        private const val REQ_PERMS = 2
    }
}
