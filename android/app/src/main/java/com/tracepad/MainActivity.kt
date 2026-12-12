package com.tracepad

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tracepad.data.local.ThemeChoice
import com.tracepad.reminders.EXTRA_OPEN_NOTE_ID
import com.tracepad.sync.runForegroundSync
import com.tracepad.ui.TracepadApp
import com.tracepad.ui.TracepadDarkColors
import com.tracepad.ui.TracepadLightColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** The note of a tapped reminder, until the app has opened it. */
    private val reminderNote = MutableStateFlow<String?>(null)

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Reminders still set their alarms when refused; the system shows no notification.
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as TracepadApplication).container
        // The theme choice is read before the first frame, so the bars and the window behind the app are already
        // in it while startup runs. A phone in light mode set to Dark never shows a light frame.
        applyTheme(isDark(container.readThemeNow()))
        // A rotation recreates the activity with the same intent; the note was opened already.
        if (savedInstanceState == null) takeReminderNote(intent)
        setContent {
            val openNoteId by reminderNote.collectAsState()
            TracepadApp(
                container,
                openNoteId = openNoteId,
                onOpenNoteHandled = { reminderNote.value = null },
                onDarkTheme = ::applyTheme,
            )
        }
        if (savedInstanceState == null) askForNotifications()

        // While the app is on screen: sync on open, every 30 seconds, and as soon as the network is back.
        container.sync?.let { sync ->
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    container.awaitStartup()
                    runForegroundSync(applicationContext, sync.engine, sync.scheduler, sync.openNote)
                }
            }
        }
    }

    /** System default follows the phone's dark mode. Matches isDarkTheme in TracepadApp. */
    private fun isDark(choice: ThemeChoice): Boolean = when (choice) {
        ThemeChoice.SYSTEM ->
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        ThemeChoice.LIGHT -> false
        ThemeChoice.DARK -> true
    }

    /**
     * Transparent bars in the chosen theme, not only the phone's: dark icons in light, light icons in dark. The
     * window behind the app takes the page color.
     */
    private fun applyTheme(dark: Boolean) {
        val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        val page = if (dark) TracepadDarkColors.background else TracepadLightColors.background
        window.decorView.setBackgroundColor(page.toArgb())
    }

    /** A reminder tapped while Tracepad is open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeReminderNote(intent)
    }

    private fun takeReminderNote(intent: Intent?) {
        val noteId = intent?.getStringExtra(EXTRA_OPEN_NOTE_ID) ?: return
        intent.removeExtra(EXTRA_OPEN_NOTE_ID)
        reminderNote.value = noteId
    }

    /** Android 13 and later: reminders need the notification permission. The system stops showing the prompt once it is refused twice. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) return
        askNotifications.launch(permission)
    }
}
