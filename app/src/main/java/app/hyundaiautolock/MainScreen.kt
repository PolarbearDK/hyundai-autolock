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

/** The detailed event log, newest first: one row per entry under day headers. Nothing is shortened. */
@Composable
fun LogPage(state: AppState, onBack: () -> Unit) {
    val entries = parseLog(state.prefs.logText)
    Page(title = "Log", onBack = onBack) {
        if (entries.isEmpty()) {
            Text("(empty)", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Page
        }
        Column {
            var day: String? = null
            for (entry in entries) {
                if (entry.day != null && entry.day != day) {
                    day = entry.day
                    Text(
                        day,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = if (entry === entries.first()) 0.dp else 16.dp, bottom = 4.dp),
                    )
                }
                LogRow(entry)
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry) {
    val color = when (entry.kind) {
        LogKind.Error -> MaterialTheme.colorScheme.error
        LogKind.Success -> checkGreen()
        LogKind.Technical -> MaterialTheme.colorScheme.onSurfaceVariant
        LogKind.Normal -> MaterialTheme.colorScheme.onSurface
    }
    // The time sits centred in the separator above the entry, so the text and tables get the full width.
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
        Text(
            entry.time,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
    }
    Column(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp)) {
        val (text, table) = splitTable(entry.message)
        if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodySmall, color = color)
        if (table != null) LogTable(table)
    }
}

/**
 * Key/value table. The key column is as wide as the longest key, but at most half the width
 * (longer keys wrap); the values take the rest.
 */
@Composable
private fun LogTable(rows: List<Pair<String, String>>) {
    val style = MaterialTheme.typography.bodySmall
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        val gap = 12.dp
        val longest = rows.maxOf { measurer.measure(it.first, style).size.width }
        val keyWidth = minOf(with(density) { longest.toDp() } + 1.dp, maxWidth / 2)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for ((key, value) in rows) {
                Row {
                    Text(
                        key,
                        style = style,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(keyWidth),
                    )
                    Spacer(Modifier.width(gap))
                    Text(value, style = style, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Splits a log message into its text and a key/value table, when it contains JSON (nested keys flattened
 * to "a.b" and "a[0]") or ends in a "key=value, key=value" list like the car status line.
 * Returns a null table when there's nothing to tabulate or the JSON doesn't parse.
 */
private fun splitTable(message: String): Pair<String, List<Pair<String, String>>?> {
    val start = message.indexOf('{')
    val end = message.lastIndexOf('}')
    if (start >= 0 && end > start) {
        val json = runCatching { org.json.JSONObject(message.substring(start, end + 1)) }.getOrNull()
        if (json != null) {
            val rows = mutableListOf<Pair<String, String>>()
            flattenJson("", json, rows)
            val text = (message.substring(0, start).trimEnd() + " " + message.substring(end + 1).trim()).trim()
            return text to rows
        }
    }
    val colon = message.lastIndexOf(": ")
    if (colon >= 0) {
        val parts = message.substring(colon + 2).split(", ")
        val pair = Regex("""^([\w.\[\]-]+)=(.*)$""")
        if (parts.size >= 2 && parts.all { pair.matches(it) }) {
            val rows = parts.map { pair.find(it)!!.destructured.let { (k, v) -> k to v } }
            return message.substring(0, colon + 1) to rows
        }
    }
    return message to null
}

private fun flattenJson(prefix: String, value: Any?, out: MutableList<Pair<String, String>>) {
    when (value) {
        is org.json.JSONObject ->
            if (value.length() == 0) out += prefix to "{}"
            else value.keys().forEach { flattenJson(if (prefix.isEmpty()) it else "$prefix.$it", value.opt(it), out) }
        is org.json.JSONArray ->
            if (value.length() == 0) out += prefix to "[]"
            else for (i in 0 until value.length()) flattenJson("$prefix[$i]", value.opt(i), out)
        else -> out += prefix to (if (value == null || value == org.json.JSONObject.NULL) "null" else value.toString())
    }
}

private enum class LogKind { Normal, Success, Error, Technical }

/** [day] is "Today", "Yesterday" or e.g. "Sat 12 Dec"; null when the line had no readable timestamp. */
private class LogEntry(val day: String?, val time: String, val message: String, val kind: LogKind)

/** Parses Prefs.log lines ("dd/MM HH:mm:ss  message"). The year isn't stored: a date after today is last year's. */
private fun parseLog(text: String): List<LogEntry> {
    val today = java.util.Calendar.getInstance()
    val yesterday = (today.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
    val dayFormat = SimpleDateFormat("EEE d MMM", Locale.getDefault())
    val pattern = Regex("""^(\d{2})/(\d{2}) (\d{2}:\d{2}:\d{2})\s+(.*)$""")
    return text.lines().filter { it.isNotBlank() }.map { line ->
        val m = pattern.find(line) ?: return@map LogEntry(null, "", line, logKind(line))
        val (dd, mm, time, message) = m.destructured
        val date = java.util.Calendar.getInstance().apply {
            clear()
            set(today.get(java.util.Calendar.YEAR), mm.toInt() - 1, dd.toInt())
            if (after(today)) add(java.util.Calendar.YEAR, -1)
        }
        fun sameDay(a: java.util.Calendar, b: java.util.Calendar) =
            a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) &&
                a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
        val day = when {
            sameDay(date, today) -> "Today"
            sameDay(date, yesterday) -> "Yesterday"
            else -> dayFormat.format(date.time)
        }
        LogEntry(day, time, message, logKind(message))
    }
}

/** Colour from keywords in the message, so failures and the car's confirmations stand out. */
private fun logKind(message: String): LogKind {
    val m = message.lowercase()
    return when {
        "result: success" in m -> LogKind.Success
        listOf("fail", "error", "refused", "rejected", "could not", "cannot", "no answer").any { it in m } -> LogKind.Error
        listOf("msgid=", "car status", "session expired", "token", "device id").any { it in m } -> LogKind.Technical
        else -> LogKind.Normal
    }
}
