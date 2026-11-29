package app.hyundaiautolock

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Shared building blocks. Page, RoundIconButton, SaveButton and RadioRow are copied from the "tid" app
// (C:\Repo\tid, ui/Components.kt and ui/Pages.kt) so both apps look and behave the same.

object AppColors {
    /** Green: "done" checkmarks and the save button. */
    val Go = Color(0xFF2E7D32)
    val GoDark = Color(0xFF66BB6A)
}

/** Green for checkmarks; lighter in dark mode so it stays readable. */
@Composable
fun checkGreen(): Color = if (isSystemInDarkTheme()) AppColors.GoDark else AppColors.Go

// tid's neutral surfaces, with the app's purple as the accent.
private val Light = lightColorScheme(
    primary = Color(0xFF8C33CC),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF1E2FB),
    onPrimaryContainer = Color(0xFF3A0B5C),
    secondaryContainer = Color(0xFFEDE4F3),
    onSecondaryContainer = Color(0xFF2B2232),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF1A1A1A),
    surface = Color(0xFFFAFAFA),
    onSurface = Color(0xFF1A1A1A),
    surfaceVariant = Color(0xFFE8EAEC),
    onSurfaceVariant = Color(0xFF4A5157),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF4F5F6),
    surfaceContainer = Color(0xFFEFF1F2),
    surfaceContainerHigh = Color(0xFFEAECEE),
    surfaceContainerHighest = Color(0xFFE3E6E8),
    outline = Color(0xFFB0B6BB),
    outlineVariant = Color(0xFFD5D9DC),
    error = Color(0xFFC62828),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFD7A6FF),
    onPrimary = Color(0xFF3A0B5C),
    primaryContainer = Color(0xFF4A2266),
    onPrimaryContainer = Color(0xFFF1E2FB),
    secondaryContainer = Color(0xFF332B3A),
    onSecondaryContainer = Color(0xFFEDE4F3),
    background = Color(0xFF121212),
    onBackground = Color(0xFFE6E6E6),
    surface = Color(0xFF121212),
    onSurface = Color(0xFFE6E6E6),
    surfaceVariant = Color(0xFF2A2D30),
    onSurfaceVariant = Color(0xFFBFC5CA),
    surfaceContainerLowest = Color(0xFF0D0D0D),
    surfaceContainerLow = Color(0xFF1A1B1D),
    surfaceContainer = Color(0xFF1E2022),
    surfaceContainerHigh = Color(0xFF242628),
    surfaceContainerHighest = Color(0xFF2E3033),
    outline = Color(0xFF5F666B),
    outlineVariant = Color(0xFF3A3F43),
    error = Color(0xFFEF5350),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

/**
 * Full-screen page with a standard top bar (← back + title). The phone's back gesture does the same.
 * [action] is the big round confirm button, centered at the bottom (stays above the keyboard).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = actions,
            )
        },
        bottomBar = {
            if (action != null) {
                Box(
                    Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) { action() }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

/** Big round icon button. Icons only; [description] is read by screen readers. */
@Composable
fun RoundIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    container: Color,
    modifier: Modifier = Modifier,
    content: Color = Color.White,
    size: Dp = 72.dp,
    enabled: Boolean = true,
) {
    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        modifier = modifier.size(size),
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            disabledContentColor = MaterialTheme.colorScheme.outline,
        ),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(size * 0.55f))
    }
}

/** Green ✓ used as save/done. */
@Composable
fun SaveButton(onClick: () -> Unit, enabled: Boolean = true, description: String = "Save") =
    RoundIconButton(Icons.Filled.Check, description, onClick, AppColors.Go, enabled = enabled)

@Composable
fun RadioRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, onClick = onSelect).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Text(label)
    }
}

@Composable
fun ErrorText(text: String) =
    Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
