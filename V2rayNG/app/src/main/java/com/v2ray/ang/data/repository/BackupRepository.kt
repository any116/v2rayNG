package com.v2ray.ang.data.repository

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.system.Os
import androidx.room3.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.data.AppDatabase
import com.v2ray.ang.data.appDatabaseBuilder
import com.v2ray.ang.data.entities.WebDavConfig
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.dto.backup.WebDavConfigData
import com.v2ray.ang.handler.WebDavManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.ZipUtil
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

open class BackupRepository @Inject constructor(
    private val app: Application,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    @IoDispatcher io: CoroutineDispatcher,
) : BaseRepository(io) {

    private val workDir: File get() = File(app.cacheDir, WORK_DIR_NAME)
    private val appName: String get() = app.getString(R.string.app_name)
    private val sequence = AtomicLong()

    // ---- WebDAV settings ----

    open suspend fun loadWebDav(): WebDavConfigData? = withIO {
        settings.string(SettingsStore.KEY_WEBDAV_CONFIG)
            ?.let { JsonUtil.fromJsonSafe(it, WebDavConfig::class.java)?.toData() }
    }

    open suspend fun saveWebDav(config: WebDavConfigData) = withIO {
        settings.putString(SettingsStore.KEY_WEBDAV_CONFIG, JsonUtil.toJson(config.toEntity()))
    }

    // ---- naming / scratch ----

    open suspend fun defaultFileName(): String = withIO { "${appName}_${timestamp()}$ZIP_SUFFIX" }

    open suspend fun cleanWorkDir() = withIO {
        val cutoff = System.currentTimeMillis() - CACHE_RETENTION_MS
        workDir.listFiles()?.forEach { file ->
            if (file.lastModified() in 1L..cutoff) file.deleteRecursively()
        }
        Unit
    }

    open suspend fun discard(archive: File) = withIO {
        archive.delete()
        val parent = archive.parentFile
        if (parent != null && parent.parentFile == workDir && parent.name.startsWith(PACK_PREFIX)) parent.delete()
        Unit
    }

    // ---- pack ----

    /**
     * Produces a self-consistent copy of the database with VACUUM INTO, then zips it.
     */
    open suspend fun packToCache(): File? = runIO(null) {
        val dir = File(prepareWorkDir(), "$PACK_PREFIX${UUID.randomUUID()}")
        val dumpDir = File(dir, "snapshot")
        val zip = File(dir, "${appName}_${timestamp()}$ZIP_SUFFIX")
        var ready = false
        try {
            check(dumpDir.mkdirs())
            val target = File(dumpDir, AppDatabase.NAME)
            snapshotDatabase(db, target)
            check(target.isFile && target.length() > 0L)
            if (!ZipUtil.zipFromFolder(dumpDir.absolutePath, zip.absolutePath)) return@runIO null
            ZipUtil.validateArchive(zip, dumpDir)
            ready = true
            zip
        } finally {
            if (ready) dumpDir.deleteRecursively() else dir.deleteRecursively()
        }
    }

    open suspend fun exportTo(zip: File, target: Uri): Boolean = runIO(false) {
        val output = app.contentResolver.openOutputStream(target) ?: return@runIO false
        output.use { sink -> zip.inputStream().use { it.copyTo(sink) } }
        true
    }

    open suspend fun importToCache(source: Uri): File? = runIO(null) {
        val target = File(prepareWorkDir(), "$IMPORT_PREFIX${unique()}$ZIP_SUFFIX")
        var ok = false
        try {
            app.contentResolver.openInputStream(source)?.use { stream ->
                target.outputStream().use { stream.copyTo(it) }
                ok = true
            }
        } finally {
            if (!ok) target.delete()
        }
        target.takeIf { ok }
    }

    // ---- restore ----

    /** Restores an archive containing a v2rayng.db file. */
    open suspend fun restore(zip: File): Boolean = runIO(false) {
        val target = File(prepareWorkDir(), "$UNPACK_PREFIX${unique()}")
        try {
            if (!ZipUtil.unzipToFolder(zip, target.absolutePath)) {
                LogUtil.w(AppConfig.TAG, "Restore aborted: ${zip.name} is not a readable archive")
                return@runIO false
            }

            val incoming = File(target, AppDatabase.NAME)
            if (!incoming.isFile || incoming.length() == 0L || target.listFiles()?.singleOrNull() != incoming) {
                LogUtil.w(AppConfig.TAG, "Restore aborted: archive must contain only a non-empty ${AppDatabase.NAME}")
                return@runIO false
            }

            val dbPath = app.getDatabasePath(AppDatabase.NAME)
            val dbDir = checkNotNull(dbPath.parentFile)
            check(dbDir.isDirectory || dbDir.mkdirs())
            val staged = File.createTempFile("restore-", ".db", dbDir)
            try {
                stageDatabase(incoming, staged)
                withContext<Boolean>(NonCancellable) {
                    val restart = restartIntent()
                    stopSiblingProcesses()
                    try {
                        db.close()
                        replaceDatabase(dbPath, staged)
                        true
                    } catch (error: Exception) {
                        LogUtil.e(AppConfig.TAG, "Database restore failed after shutdown", error)
                        false
                    } finally {
                        try {
                            staged.delete()
                            zip.delete()
                            target.deleteRecursively()
                        } finally {
                            restartProcess(restart)
                        }
                    }
                }
            } finally {
                staged.delete()
            }
        } finally {
            target.deleteRecursively()
        }
    }

    /**
     * Asks the core service to shut down and then kills every sibling process owned by the same
     * UID (:daemon, :bg, :tasks).
     */
    private suspend fun stopSiblingProcesses() {
        LauncherManager.stopService(app)
        MessageHelper.sendMsg2Service(app, AppConfig.MSG_STATE_STOP, "")

        delay(SERVICE_STOP_GRACE_MS)

        val am = app.getSystemService(ActivityManager::class.java) ?: return
        val selfPid = android.os.Process.myPid()
        val selfUid = android.os.Process.myUid()
        runCatching {
            am.runningAppProcesses
                ?.filter { it.uid == selfUid && it.pid != selfPid }
                ?.forEach { android.os.Process.killProcess(it.pid) }
        }.onFailure { LogUtil.w(AppConfig.TAG, "Failed to kill sibling processes", it) }
    }

    private suspend fun stageDatabase(incoming: File, staged: File) {
        val driver = BundledSQLiteDriver()
        driver.open(incoming.absolutePath).use { connection ->
            connection.prepare("PRAGMA quick_check").use { result ->
                check(result.step() && result.getText(0) == "ok" && !result.step())
            }
            connection.prepare("PRAGMA user_version").use { result ->
                check(result.step() && result.getLong(0) > 0L)
            }
            connection.execSQL("DROP TABLE IF EXISTS room_master_table")
        }
        val candidate = appDatabaseBuilder(app, incoming.absolutePath, io).build()
        try {
            snapshotDatabase(candidate, staged)
        } finally {
            candidate.close()
        }
        check(staged.length() > 0L)
        FileOutputStream(staged, true).use { it.fd.sync() }
    }

    private suspend fun snapshotDatabase(source: AppDatabase, target: File) {
        source.useWriterConnection<Unit> { conn ->
            conn.usePrepared("VACUUM INTO ?") { statement ->
                statement.bindText(1, target.absolutePath)
                statement.step()
            }
        }
    }

    private fun replaceDatabase(dbPath: File, staged: File) {
        val rollbackRoot = File(dbPath.parentFile, ROLLBACK_DIR_NAME)
        val rollback = File(rollbackRoot, UUID.randomUUID().toString())
        val sidecars = listOf("-wal", "-shm", "-journal").map { File(dbPath.path + it) }.filter { it.exists() }
        check(rollback.mkdirs())
        val removedSidecars = mutableListOf<File>()
        try {
            (listOf(dbPath).filter { it.exists() } + sidecars).forEach { file ->
                Os.link(file.absolutePath, File(rollback, file.name).absolutePath)
            }
            sidecars.forEach { file ->
                Os.remove(file.absolutePath)
                removedSidecars += file
            }
            Os.rename(staged.absolutePath, dbPath.absolutePath)
        } catch (error: Exception) {
            val failures = removedSidecars.mapNotNull { file ->
                runCatching { Os.link(File(rollback, file.name).absolutePath, file.absolutePath) }.exceptionOrNull()
            }
            if (failures.isEmpty()) rollback.deleteRecursively() else failures.forEach(error::addSuppressed)
            throw error
        }
        rollbackRoot.listFiles()?.filter { it != rollback }?.forEach { it.deleteRecursively() }
    }

    private fun restartIntent(): PendingIntent {
        val intent = checkNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return PendingIntent.getActivity(
            app, RESTART_REQUEST_CODE, intent,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun restartProcess(pending: PendingIntent) {
        try {
            checkNotNull(app.getSystemService(AlarmManager::class.java)).set(
                AlarmManager.ELAPSED_REALTIME,
                android.os.SystemClock.elapsedRealtime() + RESTART_DELAY_MS,
                pending
            )
        } catch (error: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to schedule restart", error)
        } finally {
            android.os.Process.killProcess(android.os.Process.myPid())
            kotlin.system.exitProcess(0)
        }
    }

    // ---- WebDAV transfer ----

    open suspend fun uploadBackup(config: WebDavConfigData, zip: File): Boolean = runIO(false) {
        WebDavManager(config.toEntity()).uploadFile(zip, AppConfig.WEBDAV_BACKUP_FILE_NAME)
    }

    open suspend fun downloadBackup(config: WebDavConfigData): File? = runIO(null) {
        val target = File(prepareWorkDir(), "$DOWNLOAD_PREFIX${unique()}$ZIP_SUFFIX")
        var ok = false
        try {
            ok = WebDavManager(config.toEntity()).downloadFile(AppConfig.WEBDAV_BACKUP_FILE_NAME, target)
        } finally {
            if (!ok) target.delete()
        }
        target.takeIf { ok }
    }

    // ---- cleanup ----

    open suspend fun cleanupProfiles(): Int = withIO { db.profileDao().cleanupOrphans() }

    // ---- helpers ----

    private fun prepareWorkDir(): File = workDir.apply { mkdirs() }

    /** Locale.US on purpose: a localised calendar would put non-ASCII digits into file names. */
    private fun timestamp(): String =
        SimpleDateFormat(STAMP_FORMAT, Locale.US).format(System.currentTimeMillis())

    private fun unique(): String = "${System.currentTimeMillis()}_${sequence.incrementAndGet()}"

    companion object {
        private const val WORK_DIR_NAME = "backup"
        private const val ROLLBACK_DIR_NAME = "backup-rollback"
        private const val CACHE_RETENTION_MS = 24 * 60 * 60 * 1000L
        private const val PACK_PREFIX = "pack_"
        private const val ZIP_SUFFIX = ".zip"
        private const val IMPORT_PREFIX = "restore_"
        private const val UNPACK_PREFIX = "unpack_"
        private const val DOWNLOAD_PREFIX = "webdav_"
        private const val STAMP_FORMAT = "yyyy-MM-dd-HH-mm-ss"
        private const val RESTART_REQUEST_CODE = 0x5265
        private const val RESTART_DELAY_MS = 400L
        private const val SERVICE_STOP_GRACE_MS = 600L
    }
}

private fun WebDavConfig.toData() = WebDavConfigData(
    baseUrl = baseUrl,
    username = username,
    password = password,
    remoteBasePath = remoteBasePath,
    timeoutSeconds = timeoutSeconds,
)

private fun WebDavConfigData.toEntity() = WebDavConfig(
    baseUrl = baseUrl,
    username = username,
    password = password,
    remoteBasePath = remoteBasePath,
    timeoutSeconds = timeoutSeconds,
)
