package com.tracepad

import android.app.Application
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.TracepadDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class TracepadApplication : Application() {
    val container: AppContainer by lazy {
        AppContainer(
            repository = NoteRepository(TracepadDatabase.open(this)),
            appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        )
    }
}
