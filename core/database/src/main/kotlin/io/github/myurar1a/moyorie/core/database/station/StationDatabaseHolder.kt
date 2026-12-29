package io.github.myurar1a.moyorie.core.database.station

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Thread- and coroutine-safe owner of [StationDatabase] (`JournalMode.TRUNCATE`).
 *
 * Uses a single [kotlinx.coroutines.sync.Mutex] so holding the lock across `suspend` points
 * and resuming on a different thread never throws `IllegalMonitorStateException` (unlike
 * `ReentrantReadWriteLock` / `ReentrantLock`).
 */
class StationDatabaseHolder(
    private val context: Context,
    private val dbFile: File = context.getDatabasePath(StationDatabase.DB_NAME),
    private val seedAssetPath: String? = null,
) {
    private val dbMutex = Mutex()
    @Volatile
    private var database: StationDatabase = openDatabase(dbFile, seedAssetPath)

    private val _stationDataVersion = MutableStateFlow(0L)
    val stationDataVersion: StateFlow<Long> = _stationDataVersion.asStateFlow()

    suspend fun <T> withReadLockSuspend(block: suspend (StationDao) -> T): T =
        dbMutex.withLock {
            block(database.stationDao())
        }

    fun <T> withReadLock(block: (StationDao) -> T): T =
        runBlocking {
            dbMutex.withLock {
                block(database.stationDao())
            }
        }

    fun quickCheck(): String =
        runBlocking {
            dbMutex.withLock {
                database.quickCheck()
            }
        }

    /**
     * Validates a staged DB file and atomically swaps it into place under [dbMutex].
     * Deletes any stale `-wal`, `-shm`, or `-journal` sidecars before renaming.
     */
    suspend fun swapFromStaging(stagingFile: File) {
        validateStagingFile(stagingFile)
        dbMutex.withLock {
            database.close()
            deleteSidecars(dbFile)
            deleteSidecars(stagingFile)

            dbFile.parentFile?.mkdirs()
            if (!stagingFile.renameTo(dbFile)) {
                stagingFile.copyTo(dbFile, overwrite = true)
                stagingFile.delete()
            }
            database = openDatabase(dbFile, assetPath = null)
        }
        _stationDataVersion.value += 1L
    }

    fun close() {
        runBlocking {
            dbMutex.withLock {
                database.close()
            }
        }
    }

    private suspend fun validateStagingFile(stagingFile: File) {
        require(stagingFile.isFile && stagingFile.length() > 0L) {
            "Staging DB file does not exist or is empty: ${stagingFile.absolutePath}"
        }
        val probe = openDatabase(stagingFile, assetPath = null)
        try {
            val dao = probe.stationDao()
            val stations = dao.countStations()
            val lines = dao.countLines()
            val check = probe.quickCheck()
            require(stations > 0) { "Staging DB validation failed: stations == 0" }
            require(lines > 0) { "Staging DB validation failed: lines == 0" }
            require(check.equals("ok", ignoreCase = true)) {
                "Staging DB validation failed: PRAGMA quick_check == '$check'"
            }
        } finally {
            probe.close()
        }
    }

    private fun openDatabase(targetFile: File, assetPath: String?): StationDatabase {
        targetFile.parentFile?.mkdirs()
        val builder = Room.databaseBuilder(
            context.applicationContext,
            StationDatabase::class.java,
            targetFile.absolutePath,
        ).setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
        if (assetPath != null && !targetFile.exists()) {
            builder.createFromAsset(assetPath)
        }
        return builder.build()
    }

    companion object {
        fun openStagingBuilder(context: Context, stagingFile: File): StationDatabase {
            stagingFile.parentFile?.mkdirs()
            if (stagingFile.exists()) stagingFile.delete()
            deleteSidecars(stagingFile)
            return Room.databaseBuilder(
                context.applicationContext,
                StationDatabase::class.java,
                stagingFile.absolutePath,
            )
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                .build()
        }

        fun deleteSidecars(baseDbFile: File) {
            val base = baseDbFile.absolutePath
            listOf("-wal", "-shm", "-journal").forEach { suffix ->
                val sidecar = File("$base$suffix")
                if (sidecar.exists()) sidecar.delete()
            }
        }
    }
}
