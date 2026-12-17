package com.tracepad

import android.app.Application
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.TracepadDatabase
import com.tracepad.reminders.ReminderScheduler
import com.tracepad.reminders.SystemAlarms
import com.tracepad.reminders.SystemNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class TracepadApplication : Application() {
    val container: AppContainer by lazy {
        val repository = NoteRepository(TracepadDatabase.open(this))
        AppContainer(
            repository = repository,
            appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            sync = SyncServices.create(this, repository, BuildConfig.API_URL),
            reminders = ReminderScheduler(repository, SystemAlarms(this), SystemNotifier(this)),
            themePreferences = themePreferences(this),
        )
    }
}
