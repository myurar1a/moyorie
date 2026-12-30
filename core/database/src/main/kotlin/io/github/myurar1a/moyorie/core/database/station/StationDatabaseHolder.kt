package io.github.myurar1a.moyorie.core.database.station

import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.room.Room
import androidx.room.RoomDatabase
import io.github.myurar1a.moyorie.core.common.ReadWriteMutex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Owner of the master [StationDatabase] (`station.db`, `JournalMode.TRUNCATE`).
 *
 * State ownership and concurrency:
 * - All state transitions (lazy initialization / recovery, swap, close) are
 *   serialized by the write side of a [ReadWriteMutex]; DAO reads run
 *   concurrently under the read side and may nest. A swap therefore never
 *   closes the database underneath an in-flight read, and reads are not
 *   serialized against each other.
 * - Initialization is lazy (first read or swap) so constructing the holder
 *   performs no file I/O. Initialization validates the existing file
 *   (metadata present, stations/lines non-empty, `PRAGMA quick_check == ok`)
 *   and recovers instead of serving an empty/corrupt database:
 *   valid `station.db` -> leftover backup cleanup; missing/corrupt
 *   `station.db` -> valid `station.db.bak` restore; otherwise the bundled
 *   seed asset is restored. A corrupt file is quarantined to
 *   `station.db.corrupt` (latest only) rather than silently deleted.
 * - Swap protocol (all under the write lock, so validation cannot race a
 *   concurrent staging rebuild or another swap): validate staging -> close
 *   current -> delete sidecars -> rename current to `station.db.bak` ->
 *   rename staging into place (cross-filesystem fallback copies to a temp
 *   file in the same directory and renames that; the live file is never
 *   copied over) -> open + validate the new file -> delete backup ->
 *   publish [stationDataVersion]. Any failure after the current file is
 *   moved rolls back to the backup and reopens it, so the holder stays
 *   usable.
 *
 * Blocking entry points ([withReadLock], [quickCheck], [close]) must not be
 * called from inside a read/write block of this holder.
 */
class StationDatabaseHolder(
    private val context: Context,
    private val dbFile: File = context.getDatabasePath(StationDatabase.DB_NAME),
    private val seedAssetPath: String? = null,
) {
    private val rwMutex = ReadWriteMutex()

    @Volatile
    private var database: StationDatabase? = null

    private val backupFile: File = File(dbFile.absolutePath + BACKUP_SUFFIX)
    private val quarantineFile: File = File(dbFile.absolutePath + QUARANTINE_SUFFIX)

    private val _stationDataVersion = MutableStateFlow(0L)
    val stationDataVersion: StateFlow<Long> = _stationDataVersion.asStateFlow()

    suspend fun <T> withReadLockSuspend(block: suspend (StationDao) -> T): T {
        while (true) {
            ensureInitialized()
            var executed = false
            var result: T? = null
            rwMutex.withReadLock {
                val db = database
                if (db != null) {
                    result = block(db.stationDao())
                    executed = true
                }
            }
            if (executed) {
                @Suppress("UNCHECKED_CAST")
                return result as T
            }
            // A concurrent close() released the database between
            // ensureInitialized() and acquiring the read lock; retry so the
            // database is lazily reopened instead of failing the read.
        }
    }

    fun <T> withReadLock(block: (StationDao) -> T): T =
        runBlocking { withReadLockSuspend { dao -> block(dao) } }

    /**
     * Attribute coverage of the installed dataset. When
     * [EkimemoAttrCoverage.needsSameVersionRefetch] is true, the UI may
     * offer an explicit same-version re-fetch to populate
     * `stations.ekimemo_attr`; see [EkimemoAttrCoverage].
     */
    suspend fun getEkimemoAttrCoverage(): EkimemoAttrCoverage =
        withReadLockSuspend { dao ->
            EkimemoAttrCoverage(
                activeStationCount = dao.countActiveStations(),
                attributedStationCount = dao.countActiveStationsWithEkimemoAttr(),
            )
        }

    fun quickCheck(): String = runBlocking {
        ensureInitialized()
        rwMutex.withReadLock {
            database?.quickCheck()
                ?: throw IllegalStateException("StationDatabase is not initialized")
        }
    }

    /**
     * Validates [stagingFile] and atomically swaps it into place.
     * On any failure the previous database remains (or is restored as) the
     * live one and the exception propagates to the caller.
     */
    suspend fun swapFromStaging(stagingFile: File) {
        require(stagingFile.canonicalFile != dbFile.canonicalFile) {
            "Staging DB must not be the live DB file: ${stagingFile.absolutePath}"
        }
        rwMutex.withWriteLock {
            ensureInitializedLocked()
            // Validate inside the write lock: the file that is checked is
            // the file that gets installed, even if another update is queued.
            validateStagingFile(stagingFile)

            val current = checkNotNull(database) { "StationDatabase is not initialized" }
            current.close()
            database = null
            deleteSidecars(dbFile)
            deleteSidecars(stagingFile)

            var backedUp = false
            var installed = false
            try {
                if (dbFile.exists()) {
                    deleteFileAndSidecars(backupFile)
                    moveFile(dbFile, backupFile)
                    backedUp = true
                }
                moveFile(stagingFile, dbFile)
                installed = true
                deleteSidecars(dbFile)
                database = openAndValidate(dbFile, assetPath = null, requireData = true)
            } catch (failure: Throwable) {
                rollbackSwapLocked(backedUp = backedUp, installed = installed, failure = failure)
                throw failure
            }
            deleteFileAndSidecars(backupFile)
            _stationDataVersion.value += 1L
        }
    }

    /** Releases the database; the next read lazily reopens it. */
    fun close() {
        runBlocking {
            rwMutex.withWriteLock {
                database?.close()
                database = null
            }
        }
    }

    private suspend fun ensureInitialized() {
        if (database != null) return
        rwMutex.withWriteLock { ensureInitializedLocked() }
    }

    /** Must be called with the write lock held. */
    private suspend fun ensureInitializedLocked() {
        if (database != null) return
        dbFile.parentFile?.mkdirs()

        if (dbFile.exists()) {
            try {
                database = openAndValidate(
                    dbFile,
                    assetPath = null,
                    // A production holder (seed available) must never serve
                    // an empty master DB; a seed-less holder is used for
                    // staging / test files where an empty database is
                    // legitimate.
                    requireData = seedAssetPath != null,
                )
                // The live file is valid, so any backup is a leftover from
                // a swap that crashed after installing the new file.
                deleteFileAndSidecars(backupFile)
                return
            } catch (_: Throwable) {
                database = null
                quarantine(dbFile)
                deleteSidecars(dbFile)
            }
        } else {
            // Orphan sidecars without a DB file are stale (a swap closes
            // the DB cleanly before renaming); removing them prevents a hot
            // journal from being replayed against a restored seed/backup.
            deleteSidecars(dbFile)
        }

        if (backupFile.isFile) {
            try {
                openAndValidate(backupFile, assetPath = null, requireData = true).close()
                deleteSidecars(backupFile)
                moveFile(backupFile, dbFile)
                database = openAndValidate(dbFile, assetPath = null, requireData = true)
                return
            } catch (_: Throwable) {
                database = null
                if (dbFile.exists()) quarantine(dbFile)
                if (backupFile.exists()) quarantine(backupFile)
                deleteSidecars(dbFile)
                deleteSidecars(backupFile)
            }
        }

        if (seedAssetPath != null) {
            deleteSidecars(dbFile)
            try {
                database = openAndValidate(dbFile, assetPath = seedAssetPath, requireData = true)
            } catch (failure: Throwable) {
                database = null
                if (dbFile.exists()) quarantine(dbFile)
                deleteSidecars(dbFile)
                throw IllegalStateException(
                    "Station database is missing/corrupt and seed restore from " +
                        "'$seedAssetPath' failed",
                    failure,
                )
            }
        } else {
            database = openAndValidate(dbFile, assetPath = null, requireData = false)
        }
    }

    /** Must be called with the write lock held; [database] is null on entry. */
    private suspend fun rollbackSwapLocked(
        backedUp: Boolean,
        installed: Boolean,
        failure: Throwable,
    ) {
        runCatching { database?.close() }
        database = null
        if (installed && dbFile.exists()) {
            // Keep the rejected file for forensics instead of deleting it.
            runCatching { quarantine(dbFile) }
                .onFailure { failure.addSuppressed(it) }
        }
        deleteSidecars(dbFile)
        if (backedUp && backupFile.isFile) {
            try {
                moveFile(backupFile, dbFile)
                database = openAndValidate(
                    dbFile,
                    assetPath = null,
                    requireData = seedAssetPath != null,
                )
                return
            } catch (rollbackFailure: Throwable) {
                failure.addSuppressed(rollbackFailure)
                database = null
                // Leave whatever remains (backup and/or live file) in place;
                // the next read retries recovery via ensureInitializedLocked.
            }
        }
        if (database == null) {
            // No usable previous file (e.g. first swap into an empty
            // holder): re-initialize from backup/seed/empty so the holder
            // stays usable.
            runCatching { ensureInitializedLocked() }
                .onFailure { failure.addSuppressed(it) }
        }
    }

    private suspend fun validateStagingFile(stagingFile: File) {
        require(stagingFile.isFile && stagingFile.length() > 0L) {
            "Staging DB file does not exist or is empty: ${stagingFile.absolutePath}"
        }
        openAndValidate(stagingFile, assetPath = null, requireData = true).close()
    }

    private suspend fun openAndValidate(
        targetFile: File,
        assetPath: String?,
        requireData: Boolean,
    ): StationDatabase {
        val db = openDatabase(targetFile, assetPath)
        try {
            val dao = db.stationDao()
            val stations = dao.countStations()
            val lines = dao.countLines()
            val metadata = dao.getMetadata()
            val check = db.quickCheck()
            require(check.equals("ok", ignoreCase = true)) {
                "PRAGMA quick_check failed for ${targetFile.absolutePath}: '$check'"
            }
            if (requireData) {
                require(stations > 0) {
                    "Station DB has no stations: ${targetFile.absolutePath}"
                }
                require(lines > 0) { "Station DB has no lines: ${targetFile.absolutePath}" }
                require(metadata != null) {
                    "Station DB has no metadata: ${targetFile.absolutePath}"
                }
            }
            return db
        } catch (failure: Throwable) {
            runCatching { db.close() }
            throw failure
        }
    }

    private fun openDatabase(targetFile: File, assetPath: String?): StationDatabase {
        targetFile.parentFile?.mkdirs()
        val builder = Room.databaseBuilder(
            context.applicationContext,
            StationDatabase::class.java,
            targetFile.absolutePath,
        ).setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .addMigrations(StationDatabase.MIGRATION_1_2, StationDatabase.MIGRATION_2_3)
        if (assetPath != null && !targetFile.exists()) {
            builder.createFromAsset(assetPath)
        }
        return builder.build()
    }

    private fun quarantine(file: File) {
        if (!file.exists()) return
        deleteFileAndSidecars(quarantineFile)
        moveFile(file, quarantineFile)
    }

    private fun deleteFileAndSidecars(file: File) {
        if (file.exists() && !file.delete()) {
            throw IOException("Failed to delete ${file.absolutePath}")
        }
        deleteSidecars(file)
    }

    companion object {
        const val BACKUP_SUFFIX = ".bak"
        const val QUARANTINE_SUFFIX = ".corrupt"

        fun openStagingBuilder(context: Context, stagingFile: File): StationDatabase {
            stagingFile.parentFile?.mkdirs()
            if (stagingFile.exists() && !stagingFile.delete()) {
                throw IOException(
                    "Failed to delete stale staging DB: ${stagingFile.absolutePath}",
                )
            }
            deleteSidecars(stagingFile)
            return Room.databaseBuilder(
                context.applicationContext,
                StationDatabase::class.java,
                stagingFile.absolutePath,
            )
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                .addMigrations(StationDatabase.MIGRATION_1_2, StationDatabase.MIGRATION_2_3)
                .build()
        }

        fun deleteSidecars(baseDbFile: File) {
            val base = baseDbFile.absolutePath
            listOf("-wal", "-shm", "-journal").forEach { suffix ->
                val sidecar = File("$base$suffix")
                if (sidecar.exists()) sidecar.delete()
            }
        }

        /**
         * Renames [source] to [destination], falling back to copy-to-temp +
         * rename within the destination directory when a direct rename is
         * not possible (e.g. different filesystems). The destination is
         * never truncated or partially overwritten.
         */
        internal fun moveFile(source: File, destination: File) {
            destination.parentFile?.mkdirs()
            if (source.renameTo(destination)) {
                syncDirectory(destination.parentFile)
                return
            }
            val dir = destination.parentFile
                ?: throw IOException(
                    "Destination has no parent directory: ${destination.absolutePath}",
                )
            val temp = File(dir, destination.name + ".tmp-" + System.nanoTime())
            try {
                source.inputStream().use { input ->
                    FileOutputStream(temp).use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
                if (destination.exists() && !destination.delete()) {
                    throw IOException("Failed to replace ${destination.absolutePath}")
                }
                if (!temp.renameTo(destination)) {
                    throw IOException(
                        "Failed to move ${source.absolutePath} to ${destination.absolutePath}",
                    )
                }
                syncDirectory(dir)
            } finally {
                if (temp.exists()) temp.delete()
            }
            if (!source.delete()) {
                throw IOException("Failed to delete moved source ${source.absolutePath}")
            }
        }

        private fun syncDirectory(dir: File?) {
            if (dir == null) return
            // Best-effort durability for the rename; not all filesystems /
            // test environments support directory fsync.
            runCatching {
                val fd = Os.open(dir.absolutePath, OsConstants.O_RDONLY, 0)
                try {
                    Os.fsync(fd)
                } finally {
                    Os.close(fd)
                }
            }
        }
    }
}
