package com.nyoike.myday

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.nyoike.myday.day.data.AppearanceStore
import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Exercises DataStore on a private JVM file, independent of the device's system palette. */
class AppearanceStoreTest {
    /** Creates a new directory and removes only its contents after each test. */
    @get:Rule
    val directory = TemporaryFolder()

    /**
     * Opens one preference owner at a time. Cancel and join all store work before releasing
     * [file] to the next owner. A null [choice] reads without writing a default.
     */
    private suspend fun reopen(file: File, choice: Boolean?): Boolean? {
        val job = SupervisorJob()
        val store = AppearanceStore(PreferenceDataStoreFactory.create(
            scope = CoroutineScope(job + Dispatchers.IO), produceFile = { file },
        ))
        return try {
            val initial = store.read()
            if (choice != null) store.write(choice)
            initial
        } finally {
            job.cancelAndJoin()
        }
    }

    /** New installs follow the system. Both manual overrides survive closing and reopening the file. */
    @Test
    fun explicitLightAndDarkPersist() = runBlocking {
        val file = File(directory.root, "appearance.preferences_pb")
        assertNull(reopen(file, true))
        assertEquals(true, reopen(file, false))
        assertEquals(false, reopen(file, null))
    }
}
