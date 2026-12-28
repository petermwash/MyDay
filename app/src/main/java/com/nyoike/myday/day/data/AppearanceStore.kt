package com.nyoike.myday.day.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

/** Android creates a single DataStore per process. The application context owns its lifetime. */
private val Context.appearancePreferences by preferencesDataStore(name = "appearance")

/**
 * Stores only the explicit palette choice. A fresh installation follows the system until
 * the first toggle. Tests can supply a private DataStore without touching device preferences.
 *
 * @property data The store responsible for serialized, atomic file updates.
 */
class AppearanceStore(private val data: DataStore<Preferences>) {
    /** Resolves the application's single preferences file without retaining an Activity. */
    constructor(context: Context) : this(context.applicationContext.appearancePreferences)

    /** Null means the user has never chosen an override. */
    private val dark = booleanPreferencesKey("dark")

    /** Reads the initial setting off the UI thread. A read failure is handled by the screen owner. */
    suspend fun read(): Boolean? = data.data.first()[dark]

    /** Persists [enabled] after a user gesture. Animation progress is never written to disk. */
    suspend fun write(enabled: Boolean) {
        data.edit { it[dark] = enabled }
    }
}
