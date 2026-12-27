package com.v2ray.ang.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.TextUtils
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.helper.ServiceStartFeedback
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TaskerReceiver : BroadcastReceiver() {

    /**
     * This method is called when the BroadcastReceiver is receiving an Intent broadcast.
     * It retrieves the bundle from the intent and checks the switch and guid values.
     * Depending on the switch value, it starts or stops the V2Ray service.
     *
     * @param context The Context in which the receiver is running.
     * @param intent The Intent being received.
     */
    override fun onReceive(context: Context, intent: Intent?) {
        try {
            val bundle = intent?.getBundleExtra(AppConfig.TASKER_EXTRA_BUNDLE)
            val switch = bundle?.getBoolean(AppConfig.TASKER_EXTRA_BUNDLE_SWITCH, false)
            val guid = bundle?.getString(AppConfig.TASKER_EXTRA_BUNDLE_GUID).orEmpty()

            if (switch == null || TextUtils.isEmpty(guid)) return
            if (!switch) {
                LauncherManager.stopServiceFromShortcut()
                return
            }

            // The :daemon process may be cold (Tasker wakes it from nowhere), so this must
            // not pick the run mode from an empty snapshot. goAsync keeps the process alive
            // while the generation-aware wait lets a later stop supersede this request.
            val generation = LauncherManager.shortcutStartGeneration()
            val pendingResult = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    if (LauncherManager.awaitShortcutStorage(generation) != true) return@launch
                    val result = withContext(Dispatchers.Main.immediate) {
                        LauncherManager.startServiceFromShortcut(
                            context = context,
                            generation = generation,
                            guid = guid.takeUnless { it == AppConfig.TASKER_DEFAULT_GUID }
                        )
                    }
                    ServiceStartFeedback.show(context, result)
                    if (!result.accepted) {
                        LogUtil.w(AppConfig.TAG, "Tasker: service start skipped; storage not ready or start refused")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Error processing Tasker broadcast", e)
                } finally {
                    pendingResult.finish()
                }
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Error processing Tasker broadcast", e)
        }
    }
}
