package app.hyundaiautolock

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Prefs is plain SharedPreferences, so it is not observable. Every read goes through [prefs], which
 * reads [tick]; calling [refresh] after a change (or on resume) bumps it and recomposes the readers.
 */
class AppState(private val context: Context) {
    private val store = Prefs(context)
    private var tick by mutableIntStateOf(0)

    val prefs: Prefs get() { tick; return store }

    fun refresh() { tick++ }

    // Redraw when the lock worker or a receiver writes, e.g. a lock result arriving while the app is open.
    // Held in a field: SharedPreferences only keeps a weak reference to listeners.
    private val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }

    init { store.listen(listener) }

    val unrestricted: Boolean
        get() {
            tick
            return context.getSystemService(PowerManager::class.java)
                .isIgnoringBatteryOptimizations(context.packageName)
        }

    /** All required steps done. The PIN only counts for CCS2 cars. */
    val setupComplete: Boolean
        get() = prefs.signedIn && prefs.vehicleId.isNotBlank() && (!prefs.ccs2 || prefs.pin.isNotBlank()) &&
            prefs.carAddress.isNotBlank() && unrestricted
}

enum class Screen { Main, Log, Setup, SignIn, Vehicle, Pin, Bluetooth }

class MainActivity : ComponentActivity() {
    private lateinit var state: AppState

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        state = AppState(this)
        requestRuntimePermissions()
        setContent {
            AppTheme {
                // Setup opens on launch until it is complete; after that the cog opens it.
                var screen by rememberSaveable {
                    mutableStateOf(if (state.setupComplete) Screen.Main else Screen.Setup)
                }
                val go: (Screen) -> Unit = { screen = it }
                when (screen) {
                    Screen.Main -> MainScreen(state, onOpenSetup = { go(Screen.Setup) }, onOpenLog = { go(Screen.Log) })
                    Screen.Log -> LogPage(state, onBack = { go(Screen.Main) })
                    Screen.Setup -> SetupPage(state, go, onBack = { go(Screen.Main) })
                    Screen.SignIn -> SignInPage(state, go)
                    Screen.Vehicle -> VehiclePage(state, go)
                    Screen.Pin -> PinPage(state, go)
                    Screen.Bluetooth -> BluetoothPage(state, go)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Picks up log lines written by the receivers, the battery setting changed in system settings,
        // and permissions granted in the startup prompt (the prompt pauses the activity).
        state.refresh()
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
