package app.hyundaiautolock

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Setup overview ----------

/**
 * Numbered setup steps: header with a green ✓ on the right when done, one button, the current value
 * below it. The PIN step only shows for CCS2 cars; the numbers re-flow when it is hidden.
 * When everything is done, the green ✓ at the bottom returns to the main screen.
 */
@Composable
fun SetupPage(state: AppState, go: (Screen) -> Unit, onBack: () -> Unit) {
    val prefs = state.prefs
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmUnlock by remember { mutableStateOf(false) }
    var unlockProblem by remember { mutableStateOf<String?>(null) }
    var n = 0
    Page(
        title = "Setup",
        onBack = onBack,
        action = if (state.setupComplete) ({ SaveButton(onClick = onBack, description = "Done") }) else null,
    ) {
        Step(++n, "Hyundai Bluelink account", prefs.signedIn, "Sign in to Bluelink",
            if (prefs.signedIn) "Signed in as ${prefs.username}" else "Not signed in") { go(Screen.SignIn) }

        val vehicleChosen = prefs.vehicleId.isNotBlank()
        Step(++n, "Vehicle", vehicleChosen, "Choose vehicle",
            if (vehicleChosen) prefs.vehicleName + if (prefs.ccs2) " (CCS2)" else "" else "No vehicle chosen") {
            go(Screen.Vehicle)
        }

        if (prefs.ccs2) {
            Step(++n, "Bluelink PIN", prefs.pin.isNotBlank(), "Set Bluelink PIN",
                if (prefs.pin.isNotBlank()) "PIN saved" else "Your car needs the Bluelink PIN to lock") { go(Screen.Pin) }
        }

        Step(++n, "Car Bluetooth", prefs.carAddress.isNotBlank(), "Choose the car's Bluetooth device",
            prefs.carName.ifBlank { "No device chosen" }) { go(Screen.Bluetooth) }

        val unrestricted = state.unrestricted
        Step(++n, "Background", unrestricted, "Allow running in background (battery)",
            if (unrestricted) "Unrestricted" else "May be restricted by battery optimisation") {
            @SuppressLint("BatteryLife")
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            context.startActivity(intent)
        }

        HorizontalDivider(Modifier.padding(top = 8.dp))
        Text("Verify", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        FilledTonalButton(
            onClick = {
                prefs.log("Manual lock")
                LockScheduler.lockNow(context)
                Toast.makeText(context, "Locking… the result shows on the main screen", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Lock the car now") }
        FilledTonalButton(onClick = { confirmUnlock = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Unlock the car now")
        }
        OutlinedButton(
            onClick = {
                prefs.log("Simulated disconnect")
                LockScheduler.schedule(context, prefs.delaySeconds)
                Toast.makeText(context, "Locking in ${delayLabel(prefs.delaySeconds)}. Cancel from the notification.", Toast.LENGTH_LONG).show()
                state.refresh()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Simulate disconnect") }
        Text(
            "Starts the countdown as if the car's Bluetooth dropped. Cancel it from the notification.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // versionName comes from GitVersion in CI ("0.0.0-local" for local builds).
        val version = remember {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }
        Text(
            "Version $version",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
    }

    if (confirmUnlock) {
        AlertDialog(
            onDismissRequest = { confirmUnlock = false },
            title = { Text("Unlock ${prefs.vehicleName.ifBlank { "the car" }}?") },
            text = { Text("This also cancels a pending auto-lock.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnlock = false
                    LockScheduler.cancel(context)
                    prefs.log("Manual unlock")
                    Toast.makeText(context, "Unlocking… waiting for the car (up to a minute)", Toast.LENGTH_LONG).show()
                    scope.launch {
                        val o = withContext(Dispatchers.IO) { DoorCommands.send(prefs, unlock = true, manual = true) }
                        if (o.success) {
                            Toast.makeText(context, o.message.ifBlank { "Car unlocked" }, Toast.LENGTH_LONG).show()
                        } else {
                            unlockProblem = o.message
                        }
                    }
                }) { Text("Unlock") }
            },
            dismissButton = { TextButton(onClick = { confirmUnlock = false }) { Text("Cancel") } },
        )
    }
    unlockProblem?.let { msg ->
        AlertDialog(
            onDismissRequest = { unlockProblem = null },
            title = { Text("Could not unlock") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { unlockProblem = null }) { Text("OK") } },
        )
    }
}

/** done = null: the step has no completion state, so no check is ever shown. */
@Composable
private fun Step(number: Int, title: String, done: Boolean?, buttonText: String, value: String, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$number. $title",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (done == true) {
                Icon(Icons.Filled.Check, contentDescription = "Done", tint = checkGreen(), modifier = Modifier.size(28.dp))
            }
        }
        FilledTonalButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(buttonText) }
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

fun delayLabel(seconds: Int): String = when {
    seconds % 60 == 0 -> (seconds / 60).let { if (it == 1) "1 minute" else "$it minutes" }
    else -> "$seconds seconds"
}

// ---------- Step pages ----------

@Composable
fun SignInPage(state: AppState, go: (Screen) -> Unit) {
    val prefs = state.prefs
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf(prefs.username) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun signIn() {
        val user = email.trim()
        busy = true; error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    prefs.clearSession()
                    BluelinkClient(prefs).login(user, password)
                    prefs.username = user
                    prefs.passwordEnc = SecretStore.encrypt(password)
                }
            }
            busy = false
            r.onSuccess {
                prefs.log("Signed in to Bluelink as $user")
                state.refresh()
                // First sign-in: continue straight to choosing the car.
                go(if (prefs.vehicleId.isBlank()) Screen.Vehicle else Screen.Setup)
            }.onFailure {
                prefs.log("Sign-in failed: ${it.message}")
                error = it.message ?: it.toString()
                state.refresh()
            }
        }
    }

    Page(
        title = "Bluelink account",
        onBack = { go(Screen.Setup) },
        action = {
            if (busy) CircularProgressIndicator()
            else SaveButton(onClick = ::signIn, enabled = email.isNotBlank() && password.isNotEmpty(), description = "Sign in")
        },
    ) {
        Text(
            "Your Hyundai account (Bluelink Europe). The password is stored encrypted on this phone, " +
                "so the app can sign in again when the session expires.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            email, { email = it; error = null }, label = { Text("Email") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            password, { password = it; error = null }, label = { Text("Password") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let { ErrorText("Sign-in failed: $it") }
    }
}

@Composable
fun VehiclePage(state: AppState, go: (Screen) -> Unit) {
    val prefs = state.prefs
    var vehicles by remember { mutableStateOf<List<BluelinkClient.Vehicle>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt) {
        error = null
        withContext(Dispatchers.IO) { runCatching { BluelinkClient(prefs).listVehicles() } }
            .onSuccess { vehicles = it }
            .onFailure {
                prefs.log("Loading vehicles failed: ${it.message}")
                error = it.message ?: it.toString()
            }
    }

    Page(title = "Vehicle", onBack = { go(Screen.Setup) }) {
        val list = vehicles
        when {
            error != null -> {
                ErrorText("Could not load vehicles: $error")
                Button(onClick = { attempt++ }) { Text("Try again") }
            }
            list == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text("  Loading vehicles…")
            }
            list.isEmpty() -> Text("No vehicles on this account.")
            else -> Column {
                list.forEach { v ->
                    ChoiceRow(v.name, if (v.ccs2) "CCS2" else null, selected = v.id == prefs.vehicleId) {
                        prefs.vehicleId = v.id
                        prefs.vehicleName = v.name
                        prefs.ccs2 = v.ccs2
                        prefs.log("Vehicle selected: ${v.name} (ccs2=${v.ccs2})")
                        state.refresh()
                        // A CCS2 car can't be locked without the PIN, so ask for it next.
                        go(if (v.ccs2 && prefs.pin.isBlank()) Screen.Pin else Screen.Setup)
                    }
                }
            }
        }
    }
}

@Composable
fun PinPage(state: AppState, go: (Screen) -> Unit) {
    val prefs = state.prefs
    var pin by remember { mutableStateOf(prefs.pin) }
    Page(
        title = "Bluelink PIN",
        onBack = { go(Screen.Setup) },
        action = {
            SaveButton(onClick = {
                prefs.pin = pin.trim()
                state.refresh()
                go(Screen.Setup)
            })
        },
    ) {
        Text(
            "The 4-digit PIN you use in the Bluelink app. Your car uses the CCS2 protocol, which needs it " +
                "to lock and unlock. Leave empty to clear it.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            pin, { pin = it.filter(Char::isDigit) }, label = { Text("PIN") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@SuppressLint("MissingPermission")
@Composable
fun BluetoothPage(state: AppState, go: (Screen) -> Unit) {
    val prefs = state.prefs
    val context = LocalContext.current
    fun granted() = Build.VERSION.SDK_INT < 31 ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    var hasPermission by remember { mutableStateOf(granted()) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPermission = it }

    Page(title = "Car Bluetooth", onBack = { go(Screen.Setup) }) {
        Text(
            "Pick your car among the phone's paired devices. When the phone disconnects from it, the countdown starts.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!hasPermission) {
            ErrorText("The app needs permission to see your paired Bluetooth devices.")
            Button(onClick = { request.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text("Allow Bluetooth access") }
            return@Page
        }
        val devices = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?.bondedDevices?.sortedBy { it.name ?: "" }.orEmpty()
        if (devices.isEmpty()) {
            Text("No paired Bluetooth devices. Pair the phone with the car first.")
        } else Column {
            devices.forEach { d ->
                ChoiceRow(d.name ?: "?", d.address, selected = d.address == prefs.carAddress) {
                    prefs.carAddress = d.address
                    prefs.carName = d.name ?: d.address
                    prefs.log("Car Bluetooth set to ${prefs.carName}")
                    state.refresh()
                    go(Screen.Setup)
                }
            }
        }
    }
}

/** List row (title, optional subtitle, ✓ when selected), like tid's customer list. */
@Composable
private fun ChoiceRow(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (selected) Icon(Icons.Filled.Check, contentDescription = "Selected", tint = checkGreen())
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}
