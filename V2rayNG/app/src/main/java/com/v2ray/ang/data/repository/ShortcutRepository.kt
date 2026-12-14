package com.v2ray.ang.data.repository

import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.data.StorageBootstrap
import com.v2ray.ang.data.dao.ProfileDao
import com.v2ray.ang.data.profile.PROFILE_PAYLOAD_VERSION
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.dto.profile.TaskerProfile
import com.v2ray.ang.handler.SettingsManager
import kotlinx.coroutines.CoroutineDispatcher
import javax.inject.Inject

open class ShortcutRepository @Inject constructor(
    private val profileDao: ProfileDao,
    @IoDispatcher io: CoroutineDispatcher
) : BaseRepository(io) {

    open suspend fun isCoreRunning(): Boolean = withIO { CoreServiceManager.isRunning() }

    open fun startGeneration(): Long = LauncherManager.shortcutStartGeneration()

    open suspend fun awaitStartStorage(generation: Long): Boolean? = LauncherManager.awaitShortcutStorage(generation)

    open fun isStartCurrent(generation: Long): Boolean = LauncherManager.isShortcutStartCurrent(generation)

    open fun requiresVpnPermission(): Boolean = !SettingsManager.isRootMode() && SettingsManager.isVpnMode()

    open suspend fun loadTaskerProfiles(): List<TaskerProfile> = withIO {
        StorageBootstrap.retry()
        check(StorageBootstrap.awaitReadyOrNull())
        profileDao.taskerProfiles(PROFILE_PAYLOAD_VERSION)
    }
}
