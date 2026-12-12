package com.tracepad

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tracepad.reminders.EXTRA_OPEN_NOTE_ID
import com.tracepad.sync.runForegroundSync
import com.tracepad.ui.TracepadApp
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
        // Transparent bars that follow the phone's dark mode: dark icons in light, light icons in dark.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        val container = (application as TracepadApplication).container
        // A rotation recreates the activity with the same intent; the note was opened already.
        if (savedInstanceState == null) takeReminderNote(intent)
        setContent {
            val openNoteId by reminderNote.collectAsState()
            TracepadApp(container, openNoteId = openNoteId, onOpenNoteHandled = { reminderNote.value = null })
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
