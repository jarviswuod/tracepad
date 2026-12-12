package com.tracepad.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.ThemeChoice
import com.tracepad.ui.TracepadIcons

const val SETTINGS_SCREEN_TAG = "settings-screen"
const val SETTINGS_THEME_TAG = "settings-theme"
const val THEME_DIALOG_TAG = "settings-theme-dialog"

fun themeOptionTag(choice: ThemeChoice) = "settings-theme-${choice.name.lowercase()}"
fun themeRadioTag(choice: ThemeChoice) = "${themeOptionTag(choice)}-radio"

/** The dialog's order, as in Keep. */
val THEME_OPTIONS = listOf(ThemeChoice.LIGHT, ThemeChoice.DARK, ThemeChoice.SYSTEM)

fun themeLabel(choice: ThemeChoice): String = when (choice) {
    ThemeChoice.SYSTEM -> "System default"
    ThemeChoice.LIGHT -> "Light"
    ThemeChoice.DARK -> "Dark"
}

/**
 * Keep's Settings page, with the one setting Tracepad has: Display, then Theme. Tapping Theme opens a dialog
 * with Light, Dark and System default. Picking one calls [onTheme] and closes it; Cancel changes nothing.
 */
@Composable
fun SettingsScreen(theme: ThemeChoice, onTheme: (ThemeChoice) -> Unit, onBack: () -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.surface)
            .windowInsetsPadding(WindowInsets.systemBars)
            .testTag(SETTINGS_SCREEN_TAG),
    ) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).padding(start = 4.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(TracepadIcons.Back, contentDescription = "Back", modifier = Modifier.size(24.dp), tint = colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Text("Settings", style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
        }
        Text(
            "Display",
            modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 8.dp),
            style = MaterialTheme.typography.titleSmall,
            color = colors.primary,
        )
        Column(
            Modifier
                .testTag(SETTINGS_THEME_TAG)
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .clickable { choosing = true }
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Theme", style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
            Text(themeLabel(theme), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
    if (choosing) {
        ThemeDialog(
            theme = theme,
            onPick = {
                choosing = false
                onTheme(it)
            },
            onDismiss = { choosing = false },
        )
    }
}

@Composable
private fun ThemeDialog(theme: ThemeChoice, onPick: (ThemeChoice) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(THEME_DIALOG_TAG),
        title = { Text("Theme", style = MaterialTheme.typography.headlineSmall) },
        // The dialog insets this slot 24dp, so each RadioButton sits 24dp from the dialog's start.
        text = {
            Column(Modifier.selectableGroup()) {
                THEME_OPTIONS.forEach { choice ->
                    Row(
                        Modifier
                            .testTag(themeOptionTag(choice))
                            .fillMaxWidth()
                            .height(56.dp)
                            .selectable(selected = choice == theme, role = Role.RadioButton) { onPick(choice) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice == theme, onClick = null, modifier = Modifier.testTag(themeRadioTag(choice)))
                        Spacer(Modifier.width(16.dp))
                        Text(
                            themeLabel(choice),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
