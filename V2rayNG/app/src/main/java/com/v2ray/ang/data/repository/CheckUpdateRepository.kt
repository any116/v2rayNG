package com.v2ray.ang.data.repository

import com.v2ray.ang.dto.settings.BoolPref

import com.v2ray.ang.AppConfig
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.core.CoreNativeManager
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.dto.update.UpdateInfo
import com.v2ray.ang.handler.UpdateCheckerManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import javax.inject.Inject

open class CheckUpdateRepository @Inject constructor(
    private val settings: SettingsStore,
    @IoDispatcher io: CoroutineDispatcher
) : BaseRepository(io) {

    open fun isCheckPreRelease(): Boolean =
        settings.bool(AppConfig.PREF_CHECK_UPDATE_PRE_RELEASE)

    open fun setCheckPreRelease(enabled: Boolean): Deferred<Unit> =
        settings.enqueueBoolWrite(AppConfig.PREF_CHECK_UPDATE_PRE_RELEASE, enabled)

    open fun isAutoCheckEnabled(): Boolean = with(BoolPref.AUTO_CHECK_UPDATE) {
        settings.bool(key, default)
    }

    open fun setAutoCheckEnabled(enabled: Boolean): Deferred<Unit> =
        settings.enqueueBoolWrite(BoolPref.AUTO_CHECK_UPDATE.key, enabled)

    open fun appVersionText(): String = "$VERSION_PREFIX${BuildConfig.VERSION_NAME}"

    open suspend fun fullVersionText(): String = withIO {
        "$VERSION_PREFIX${BuildConfig.VERSION_NAME} (${CoreNativeManager.getLibVersion()})"
    }

    open suspend fun checkForUpdate(includePreRelease: Boolean): UpdateInfo? =
        withIO { UpdateCheckerManager.checkForUpdate(includePreRelease) }

    private companion object {
        const val VERSION_PREFIX = "v"
    }
}
