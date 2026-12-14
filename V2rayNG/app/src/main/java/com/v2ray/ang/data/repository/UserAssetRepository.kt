package com.v2ray.ang.data.repository

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.data.dao.AssetDao
import com.v2ray.ang.data.entities.AssetUrlItem
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.dto.network.UrlContentRequest
import com.v2ray.ang.extension.network.concatUrl
import com.v2ray.ang.extension.text.toTrafficString
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.UserAssetInput
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject

/**
 * Domain model of one asset entry. It lives in the data layer on purpose: the repository used to
 * import the UI contract type, which inverted the dependency direction of the whole feature.
 */
data class AssetFile(
    val guid: String,
    val remarks: String,
    val url: String,
    val locked: Boolean,
    val properties: String
) {
    val isLocalFile: Boolean get() = url == URL_LOCAL_FILE

    companion object {
        /** Marker url used for assets imported from a local file. */
        const val URL_LOCAL_FILE = "file"
    }
}

/** Result of importing a local file, expressed without UI strings. */
enum class AssetImportResult { SUCCESS, DUPLICATE, FAILURE }

/**
 * Data layer of the user-asset feature: the assets table, the external asset directory and
 * geo-file downloads. Every entry point is main-safe.
 */
open class UserAssetRepository @Inject constructor(
    private val app: Application,
    private val assetDao: AssetDao,
    private val settings: SettingsStore,
    @IoDispatcher io: CoroutineDispatcher
) : BaseRepository(io) {

    private val extDir: File get() = app.getDir(AppConfig.DIR_ASSETS, Context.MODE_PRIVATE)

    private fun assetTarget(name: String): File? {
        if (!UserAssetInput.isFileName(name)) return null
        val file = File(extDir.canonicalFile, name)
        return file.takeIf { it.canonicalFile == it }
    }

    private val builtInGeoFiles = listOf(
        AppConfig.GEOSITE_DAT,
        AppConfig.GEOIP_DAT,
        AppConfig.GEOIP_ONLY_CN_PRIVATE_DAT
    )

    /**
     * Bumped for changes Room cannot see: the geo source preference and the asset files on disk
     * (size / timestamp columns are read from the filesystem, not from the table).
     */
    private val revision = MutableStateFlow(0)

    // ---- read ----

    open fun observeAssets(): Flow<List<AssetFile>> =
        combine(assetDao.observeAll(), revision) { saved, _ ->
            composeAssets(saved, geoSource())
        }.flowIO()

    open fun geoSources(): List<String> = AppConfig.GEO_FILES_SOURCES.toList()

    /** Snapshot read, stays synchronous. */
    open fun geoSource(): String = settings.string(AppConfig.PREF_GEO_FILES_SOURCES)
        ?: AppConfig.GEO_FILES_SOURCES.first()

    open suspend fun setGeoSource(value: String) = withIO {
        withContext(NonCancellable) {
            settings.putString(AppConfig.PREF_GEO_FILES_SOURCES, value)
        }
        refresh()
    }

    open fun refresh() {
        revision.value += 1
    }

    /**
     * Built-in geo files are merged in front of the stored ones and deliberately never inserted:
     * they are not user data, and keeping them out of the table also keeps them out of backups.
     * Their synthetic guid is stable so LazyColumn keys stay valid across emissions.
     */
    private fun composeAssets(saved: List<AssetUrlItem>, source: String): List<AssetFile> {
        val builtIn = builtInGeoFiles
            .filter { name -> saved.none { it.remarks == name } }
            .map { name ->
                AssetUrlItem(
                    guid = "$BUILT_IN_PREFIX$name",
                    remarks = name,
                    url = if (name == AppConfig.GEOIP_ONLY_CN_PRIVATE_DAT) {
                        AppConfig.GEOIP_ONLY_CN_PRIVATE_URL
                    } else {
                        String.format(AppConfig.GITHUB_DOWNLOAD_URL, source).concatUrl(name)
                    },
                    locked = true
                )
            }
        val files = extDir.canonicalFile.listFiles()?.associateBy { it.name }.orEmpty()

        return (builtIn + saved).map { item ->
            AssetFile(
                guid = item.guid,
                remarks = item.remarks,
                url = item.url,
                locked = item.locked == true,
                properties = formatProperties(files[item.remarks]?.takeIf { it == it.canonicalFile && it.isFile })
            )
        }
    }

    /** Formats the size/date line, or falls back to the localized "not found" message. */
    private fun formatProperties(file: File?): String = if (file == null) {
        app.getString(R.string.msg_file_not_found)
    } else {
        "${file.length().toTrafficString()}    ${Utils.formatTimestamp(file.lastModified())}"
    }

    // ---- write ----

    /** Copies the picked document into the asset directory and registers it. */
    open suspend fun importFile(uri: Uri): AssetImportResult = runIO(AssetImportResult.FAILURE) {
        val name = cursorName(uri) ?: uri.lastPathSegment ?: return@runIO AssetImportResult.FAILURE
        val target = assetTarget(name) ?: return@runIO AssetImportResult.FAILURE
        if (assetDao.findByRemarks(name) != null) return@runIO AssetImportResult.DUPLICATE

        withStagedFile(target) { staged ->
            val input = app.contentResolver.openInputStream(uri) ?: return@runIO AssetImportResult.FAILURE
            input.use { source -> staged.outputStream().use { output -> source.copyTo(output) } }
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                val item = AssetUrlItem(guid = Utils.getUuid(), remarks = name, url = AssetFile.URL_LOCAL_FILE)
                assetDao.upsert(item)
                try {
                    install(staged, target)
                } catch (e: Exception) {
                    assetDao.delete(item.guid)
                    throw e
                }
                refresh()
            }
        }
        AssetImportResult.SUCCESS
    }

    /**
     * List-screen delete: drops the file from disk *and* the row, then restores the bundled
     * defaults, mirroring the legacy behaviour. Built-in rows are not in the table, so the DAO
     * call is a no-op for them and only the file is dropped.
     */
    open suspend fun removeAssetWithFile(guid: String, remarks: String) {
        withIO {
            withContext(NonCancellable) {
                assetTarget(remarks)?.takeIf { it.isFile }?.delete()
                assetDao.delete(guid)
                SettingsManager.initAssets(app, app.assets)
            }
            refresh()
        }
    }

    /** Editor delete: forgets the source only; an already downloaded file stays usable. */
    open suspend fun removeAssetUrl(assetId: String) {
        withIO {
            withContext(NonCancellable) { assetDao.delete(assetId) }
            refresh()
        }
    }

    // ---- download ----

    /**
     * Downloads every listed asset, one at a time so the job stays cancellable and can
     * report progress.
     *
     * @return the number of successfully downloaded files.
     */
    open suspend fun downloadAll(
        source: String = geoSource(),
        onProgress: suspend (done: Int, total: Int) -> Unit
    ): Int = withIO {
        val items = composeAssets(assetDao.all(), source).filterNot { it.isLocalFile }
        val request = downloadRequest()
        var success = 0
        try {
            items.forEachIndexed { index, assetFile ->
                currentCoroutineContext().ensureActive()
                val ports = if (request.httpPort == 0) listOf(0) else listOf(request.httpPort, 0)
                if (ports.any { port -> download(assetFile, request.copy(httpPort = port)) }) {
                    withContext(NonCancellable) {
                        assetDao.touch(assetFile.guid, System.currentTimeMillis())
                    }
                    success++
                }
                onProgress(index + 1, items.size)
            }
        } finally {
            // Files changed on disk even when the job was cancelled half way.
            refresh()
        }
        success
    }

    /** Snapshots proxy settings once per batch; replaceable without initializing process-wide services. */
    protected open suspend fun downloadRequest(): UrlContentRequest = UrlContentRequest(
        url = null,
        timeout = 15000,
        httpPort = SettingsManager.getHttpPort(),
        proxyUsername = SettingsManager.getSocksUsername(),
        proxyPassword = SettingsManager.getSocksPassword()
    )

    /** Blocking transport boundary; replacement and success accounting stay in the repository. */
    protected open fun downloadToFile(request: UrlContentRequest, temp: File): Boolean =
        HttpUtil.downloadToFile(request, temp)

    private fun download(assetFile: AssetFile, request: UrlContentRequest): Boolean {
        return try {
            val target = assetTarget(assetFile.remarks) ?: return false
            if (UserAssetInput.url(assetFile.url) == null) return false
            withStagedFile(target) { staged ->
                if (!downloadToFile(request.copy(url = assetFile.url), staged)) return false
                install(staged, target)
                true
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to download geo file: ${assetFile.remarks}", e)
            false
        }
    }

    private inline fun <T> withStagedFile(target: File, block: (File) -> T): T {
        val staged = File.createTempFile(".asset-", ".tmp", target.parentFile)
        return try {
            block(staged)
        } finally {
            val _ = runCatching { staged.delete() }
        }
    }

    private fun install(staged: File, target: File) {
        if (!staged.renameTo(target)) throw IOException("Failed to replace ${target.name}")
    }

    // ---- editor support ----

    open suspend fun loadAsset(assetId: String): AssetUrlItem? = withIO { assetDao.find(assetId) }

    open suspend fun isRemarkDuplicated(remarks: String, assetId: String): Boolean = withIO {
        assetDao.findByRemarks(remarks)?.guid?.let { it != assetId } == true
    }

    /** Saves the asset; the stale file is dropped only when the remark actually changed. */
    open suspend fun saveAsset(assetId: String, remarks: String, url: String): String = withIO {
        requireNotNull(assetTarget(remarks))
        requireNotNull(UserAssetInput.url(url))
        val existing = assetDao.find(assetId)
        val id = existing?.guid ?: Utils.getUuid()
        withContext(NonCancellable) {
            assetDao.upsert(
                existing?.copy(remarks = remarks, url = url)
                    ?: AssetUrlItem(guid = id, remarks = remarks, url = url)
            )
            if (existing != null && existing.remarks != remarks) {
                runCatching { assetTarget(existing.remarks)?.takeIf { it.isFile }?.delete() }
                    .onFailure { LogUtil.e(AppConfig.TAG, "Failed to delete stale asset file", it) }
            }
        }
        refresh()
        id
    }

    private fun cursorName(uri: Uri): String? = try {
        app.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
            else null
        }
    } catch (e: Exception) {
        LogUtil.e(AppConfig.TAG, "Failed to get cursor name", e)
        null
    }

    private companion object {
        const val BUILT_IN_PREFIX = "builtin:"
    }
}
