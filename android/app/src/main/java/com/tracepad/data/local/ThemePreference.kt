package com.tracepad.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The app's theme: follow the phone, or always light, or always dark. */
enum class ThemeChoice { SYSTEM, LIGHT, DARK }

/**
 * The theme choice, in its own Preferences DataStore file ("settings"). It belongs to the phone, not the
 * account: not encrypted, not synced, and kept on log out. A missing or unknown value reads as [ThemeChoice.SYSTEM].
 */
class ThemePreferenceStore(private val dataStore: DataStore<Preferences>) {
    private val key = stringPreferencesKey("theme")

    val choice: Flow<ThemeChoice> = dataStore.data
        .map { prefs -> ThemeChoice.entries.firstOrNull { it.name == prefs[key] } ?: ThemeChoice.SYSTEM }
        .distinctUntilChanged()

    suspend fun set(choice: ThemeChoice) {
        dataStore.edit { it[key] = choice.name }
    }

    companion object {
        /** The DataStore file's name, without its ".preferences_pb" ending. */
        const val FILE_NAME = "settings"
    }
}
