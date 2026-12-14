package com.v2ray.ang.handler

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.StorageBootstrap
import com.v2ray.ang.data.settings.Prefs
import com.v2ray.ang.di.IoDispatcher
import com.v2ray.ang.di.PlatformDependencies
import com.v2ray.ang.util.LogUtil
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Performs subscription scheduling outside the short-lived boot broadcast callback. */
@HiltWorker
class SubscriptionScheduleWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    @IoDispatcher private val io: CoroutineDispatcher,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            StorageBootstrap.retry()
            if (!StorageBootstrap.awaitReadyOrNull()) {
                LogUtil.w(AppConfig.TAG, "SubscriptionScheduleWorker: storage not ready")
                return Result.retry()
            }
            withContext(io) {
                PlatformDependencies.settingsStore(applicationContext).refresh()
                if (inputData.getBoolean(KEY_REQUIRE_AUTO_START, false)
                    && !Prefs.bool(AppConfig.PREF_IS_BOOTED, false)
                ) {
                    return@withContext Result.success()
                }
                val targets = inputData.getNullableStringArray(KEY_SUB_IDS)?.filterNotNull()?.distinct()
                val scheduled = if (targets == null) {
                    SubscriptionUpdater.sync(applicationContext)
                } else {
                    var succeeded = true
                    for (subId in targets) {
                        if (!SubscriptionUpdater.reschedule(applicationContext, subId)) succeeded = false
                    }
                    succeeded
                }
                if (scheduled) Result.success() else Result.retry()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "SubscriptionScheduleWorker failed", e)
            Result.retry()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "subscription_updater_schedule"
        const val KEY_REQUIRE_AUTO_START = "requireAutoStart"
        internal const val KEY_SUB_IDS = "rescheduleSubIds"
    }
}
