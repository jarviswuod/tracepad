package com.tracepad

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.work.WorkManager
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.SyncRepository
import com.tracepad.data.local.ThemeChoice
import com.tracepad.data.local.ThemePreferenceStore
import com.tracepad.data.remote.AuthRepository
import com.tracepad.data.remote.AuthStatus
import com.tracepad.data.remote.KeystoreTokenCipher
import com.tracepad.data.remote.RemoteApis
import com.tracepad.data.remote.SessionTokens
import com.tracepad.data.remote.TokenStore
import com.tracepad.reminders.ReminderScheduler
import com.tracepad.sync.OpenNote
import com.tracepad.sync.SyncEngine
import com.tracepad.sync.SyncScheduler
import com.tracepad.sync.SyncTrigger
import com.tracepad.ui.editor.DRAFT_DEBOUNCE_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** A save is followed by a short pause, so a burst of saves makes one sync. */
private const val AFTER_SAVE_DELAY_MS = 300L

/**
 * Accounts and sync. Absent in screen tests that run without a server.
 */
class SyncServices(
    val auth: AuthRepository,
    val store: SyncRepository,
    val engine: SyncEngine,
    val scheduler: SyncScheduler,
    val openNote: OpenNote,
) {
    companion object {
        /** The app's sync, against [apiUrl]. Build it once per process: DataStore allows one instance per file. */
        fun create(context: Context, repository: NoteRepository, apiUrl: String): SyncServices {
            val app = context.applicationContext
            val tokens = SessionTokens()
            val apis = RemoteApis(apiUrl, tokens)
            val store = SyncRepository(repository.database, repository::deviceId)
            val tokenStore = TokenStore(
                PreferenceDataStoreFactory.create { app.preferencesDataStoreFile("tracepad_session") },
                KeystoreTokenCipher(),
            )
            val auth = AuthRepository(apis.auth, tokens, tokenStore, store, repository::deviceId, androidDeviceName())
            lateinit var scheduler: SyncScheduler
            val openNote = OpenNote(onClosed = { scheduler.request(SyncTrigger.EDITOR_CLOSED) })
            val engine = SyncEngine(apis.sync, auth, store, openNoteId = { openNote.id })
            scheduler = SyncScheduler({ WorkManager.getInstance(app) }, engine, signedIn = {
                auth.status.value == AuthStatus.SIGNED_IN
            })
            return SyncServices(auth, store, engine, scheduler, openNote)
        }
    }
}

/** The theme choice on this phone. Build it once per process: DataStore allows one instance per file. */
fun themePreferences(context: Context): ThemePreferenceStore {
    val app = context.applicationContext
    return ThemePreferenceStore(
        PreferenceDataStoreFactory.create { app.preferencesDataStoreFile(ThemePreferenceStore.FILE_NAME) },
    )
}

/** "Pixel 7" or "Samsung SM-G991B": the name other devices show, as in "Pixel 7 is editing". */
fun androidDeviceName(): String {
    val model = Build.MODEL.orEmpty().trim()
    val maker = Build.MANUFACTURER.orEmpty().trim().replaceFirstChar { it.uppercase() }
    return when {
        model.isEmpty() -> "Android phone"
        maker.isEmpty() || model.startsWith(maker, ignoreCase = true) -> model
        else -> "$maker $model"
    }
}

/**
 * What the screens share. [appScope] lives as long as the process, so a version cut on leaving a note,
 * or a trash, finishes even after its screen is gone.
 */
class AppContainer(
    val repository: NoteRepository,
    val appScope: CoroutineScope,
    val draftDebounceMs: Long = DRAFT_DEBOUNCE_MS,
    val sync: SyncServices? = null,
    /** AlarmManager reminders. Absent in screen tests, which set no alarms. */
    val reminders: ReminderScheduler? = null,
    /** The stored theme choice. Absent in screen tests, where the choice lives in memory. */
    val themePreferences: ThemePreferenceStore? = null,
) {
    private val theme = MutableStateFlow(ThemeChoice.SYSTEM)

    /** The theme choice, read from storage during startup, so the first frame is already in it. */
    val themeChoice: StateFlow<ThemeChoice> = theme.asStateFlow()

    /**
     * Startup cleanup runs once per process, before the board shows: expired trash goes, then leftover
     * drafts become versions. Rotating the screen does not run it again, so an open note's draft stays a draft.
     * The stored login is read too, so the board knows whether it is signed in, and the theme choice, so a
     * phone set to Dark never shows a light frame.
     */
    private val startup = appScope.async(start = CoroutineStart.LAZY) {
        themePreferences?.let { store ->
            theme.value = store.choice.first()
            appScope.launch { store.choice.collect { theme.value = it } }
        }
        repository.startupLocalCleanup()
        sync?.auth?.restore()
        repository.deviceId()
    }

    init {
        // Alarms follow Room: a set, change or remove here, a reminder pulled from another device, a trash or a
        // restore. The first run in a process arms every reminder. Not cancelled midway, so a late notice is
        // never recorded without being shown.
        reminders?.let { scheduler ->
            appScope.launch {
                repository.reminderChanges().conflate().collect { runCatching { scheduler.sync() } }
            }
        }
        sync?.let { services ->
            // Sync soon after each save. The waiting count changes at once.
            appScope.launch {
                repository.queued.collectLatest {
                    runCatching { services.engine.refreshWaiting() }
                    delay(AFTER_SAVE_DELAY_MS)
                    services.scheduler.request(SyncTrigger.SAVE)
                }
            }
            // Signing in starts a sync: guest notes upload, then the account's notes come down.
            appScope.launch {
                services.auth.status.drop(1).filter { it == AuthStatus.SIGNED_IN }.collect {
                    services.scheduler.request(SyncTrigger.OPEN)
                }
            }
        }
    }

    /**
     * Reads the stored theme choice now, waiting on the small settings file, and returns it. The activity calls it
     * before its first frame, since the window behind the app shows while [awaitStartup] runs.
     */
    fun readThemeNow(): ThemeChoice {
        val store = themePreferences ?: return theme.value
        return runBlocking { store.choice.first() }.also { theme.value = it }
    }

    /** Saves [choice] and applies it at once. */
    suspend fun setTheme(choice: ThemeChoice) {
        val store = themePreferences
        if (store == null) theme.value = choice else store.set(choice)
    }

    /** Waits for startup and returns this device's id. */
    suspend fun awaitStartup(): String = startup.await()
}
