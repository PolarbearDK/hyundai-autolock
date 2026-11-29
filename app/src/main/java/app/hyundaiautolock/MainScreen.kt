package app.hyundaiautolock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Day-to-day screen: auto-lock switch and the last 24 hours of commands. List icon → log, cog → Setup. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(state: AppState, onOpenSetup: () -> Unit, onOpenLog: () -> Unit) {
    val prefs = state.prefs
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Auto-Lock for Hyundai", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = onOpenLog) {
                        Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Log")
                    }
                    IconButton(onClick = onOpenSetup) {
                        Icon(Icons.Filled.Settings, contentDescription = "Setup")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                // The whole row toggles. The M3 switch (52×32 dp) is scaled to 80 %, about the size of
                // the old Views switch; scaling keeps its layout size, so the end padding is 5 dp less.
                Row(
                    Modifier
                        .toggleable(prefs.enabled, role = Role.Switch) { prefs.enabled = it; state.refresh() }
                        .padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Auto-lock when the car's Bluetooth disconnects",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(16.dp))
                    Switch(checked = prefs.enabled, onCheckedChange = null, modifier = Modifier.scale(SWITCH_SCALE))
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                DelayRow(state)
            }

            if (!state.setupComplete) {
                Card(
                    onClick = onOpenSetup,
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Setup incomplete. Tap to finish it.", Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }

            Column {
                Text("Last 24 hours", style = MaterialTheme.typography.titleMedium)
                val commands = prefs.commands
                if (commands.isEmpty()) {
                    Text(
                        "No lock or unlock commands.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                commands.forEach { CommandRow(it) }
            }
        }
    }
}

/**
 * "Lock after   ‹ 2 minutes ›". Steps through [Prefs.DELAY_OPTIONS]; an arrow greys out at the end.
 * A stored value outside the list (from an older version) steps to its nearest neighbour.
 * Applies to the next disconnect, not to a countdown already running.
 */
@Composable
private fun DelayRow(state: AppState) {
    val prefs = state.prefs
    val current = prefs.delaySeconds
    val shorter = Prefs.DELAY_OPTIONS.lastOrNull { it < current }
    val longer = Prefs.DELAY_OPTIONS.firstOrNull { it > current }
    fun set(s: Int) { prefs.delaySeconds = s; state.refresh() }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Lock after", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        StepButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Shorter", shorter) { set(it) }
        Text(
            delayLabel(current),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 104.dp),
        )
        StepButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Longer", longer) { set(it) }
    }
}

private const val SWITCH_SCALE = 0.8f

/** Accent-filled pill, as tall as the scaled switch (32 dp × [SWITCH_SCALE] ≈ 26 dp). Greyed out when [target] is null. */
@Composable
private fun StepButton(icon: ImageVector, description: String, target: Int?, onClick: (Int) -> Unit) {
    FilledIconButton(
        onClick = { target?.let(onClick) },
        enabled = target != null,
        shape = RoundedCornerShape(50),
        modifier = Modifier.size(width = 42.dp, height = 26.dp),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp))
    }
}

/** A command still pending after this long lost its waiter (app killed mid-poll): show it as failed. */
private const val STALE_PENDING_MS = 3 * 60 * 1000L

@Composable
private fun CommandRow(c: Prefs.Command) {
    val stale = c.result == Prefs.PENDING && System.currentTimeMillis() - c.time > STALE_PENDING_MS
    val result = if (stale) Prefs.FAILED else c.result
    val reason = if (stale) "No answer from the car" else c.reason
    val what = when (result) {
        Prefs.SUCCESS -> if (c.unlock) "Unlocked" else "Locked"
        Prefs.PENDING -> if (c.unlock) "Unlocking…" else "Locking…"
        else -> if (c.unlock) "Unlock failed" else "Lock failed"
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box28 {
            when (result) {
                Prefs.SUCCESS -> Icon(Icons.Filled.Check, contentDescription = "Succeeded", tint = checkGreen())
                Prefs.PENDING -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else -> Icon(Icons.Filled.Close, contentDescription = "Failed", tint = MaterialTheme.colorScheme.error)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${TIME.format(Date(c.time))}   $what · ${if (c.manual) "manual" else "auto"}",
                style = MaterialTheme.typography.bodyLarge,
            )
            if (result == Prefs.FAILED && reason.isNotBlank()) {
                Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun Box28(content: @Composable () -> Unit) =
    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { content() }

private val TIME = SimpleDateFormat("HH:mm", Locale.getDefault())

/** The detailed event log, newest first. */
@Composable
fun LogPage(state: AppState, onBack: () -> Unit) {
    Page(title = "Log", onBack = onBack) {
        Text(
            state.prefs.logText.ifBlank { "(empty)" },
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
