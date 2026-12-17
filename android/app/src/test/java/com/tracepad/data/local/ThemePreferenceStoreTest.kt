package com.tracepad.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.AppContainer
import com.tracepad.sync.SyncHarness
import com.tracepad.sync.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

/** The theme choice in its own DataStore file: its default, its values, and that log out keeps it. */
@RunWith(AndroidJUnit4::class)
class ThemePreferenceStoreTest {
    @get:Rule
    val dir = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file by lazy { File(dir.root, "settings.preferences_pb") }
    private val dataStore by lazy { PreferenceDataStoreFactory.create(scope = scope) { file } }
    private val store by lazy { ThemePreferenceStore(dataStore) }

    @After
    fun close() = scope.cancel()

    @Test
    fun aMissingValueReadsSystem() = runBlocking {
        assertEquals(ThemeChoice.SYSTEM, store.choice.first())
    }

    @Test
    fun eachChoiceReadsBackAsSet() = runBlocking {
        store.set(ThemeChoice.DARK)
        assertEquals(ThemeChoice.DARK, store.choice.first())
        store.set(ThemeChoice.LIGHT)
        assertEquals(ThemeChoice.LIGHT, store.choice.first())
        store.set(ThemeChoice.SYSTEM)
        assertEquals(ThemeChoice.SYSTEM, store.choice.first())
    }

    @Test
    fun theValueIsAPlainStringUnderTheKeyTheme() = runBlocking {
        store.set(ThemeChoice.DARK)
        assertEquals("DARK", dataStore.data.first()[stringPreferencesKey("theme")])
        assertEquals(setOf("theme"), dataStore.data.first().asMap().keys.map { it.name }.toSet())
    }

    @Test
    fun anUnknownValueReadsSystem() = runBlocking {
        dataStore.edit { it[stringPreferencesKey("theme")] = "SEPIA" }
        assertEquals(ThemeChoice.SYSTEM, store.choice.first())
        dataStore.edit { it[stringPreferencesKey("theme")] = "dark" }
        assertEquals(ThemeChoice.SYSTEM, store.choice.first())
    }

    @Test
    fun loggingOutKeepsTheChoice(): Unit = runBlocking {
        val sync = SyncHarness(dir.newFolder("sync"))
        try {
            store.set(ThemeChoice.DARK)
            sync.login()
            sync.server.enqueue(json("", 204))
            sync.auth.logout()
            assertEquals(ThemeChoice.DARK, store.choice.first())
        } finally {
            sync.close()
        }
    }

    @Test
    fun startupReadsTheStoredChoiceAndSetThemeSavesIt(): Unit = runBlocking {
        store.set(ThemeChoice.DARK)
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), TracepadDatabase::class.java,
        ).allowMainThreadQueries().build()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val container = AppContainer(NoteRepository(db), appScope, themePreferences = store)
            container.awaitStartup()
            assertEquals("read before the first frame", ThemeChoice.DARK, container.themeChoice.value)
            container.setTheme(ThemeChoice.LIGHT)
            assertEquals(ThemeChoice.LIGHT, store.choice.first())
            container.themeChoice.first { it == ThemeChoice.LIGHT }
        } finally {
            appScope.cancel()
            db.close()
        }
    }
}
