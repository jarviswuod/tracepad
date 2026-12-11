package com.tracepad

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tracepad.sync.runForegroundSync
import com.tracepad.ui.TracepadApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Every surface is light, so both bars get dark icons, even when the phone is in dark mode.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        val container = (application as TracepadApplication).container
        setContent { TracepadApp(container) }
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
}
