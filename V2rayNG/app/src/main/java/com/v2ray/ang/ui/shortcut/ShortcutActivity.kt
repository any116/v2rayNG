package com.v2ray.ang.ui.shortcut

import android.net.VpnService
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.helper.ServiceStartFeedback
import com.v2ray.ang.ui.ExternalEntry
import com.v2ray.ang.ui.base.BaseActivity
import com.v2ray.ang.ui.base.BaseEvent
import com.v2ray.ang.util.LogUtil
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.withCreationCallback

/**
 * Toggles the core: stops it when running, starts it otherwise.
 */
@AndroidEntryPoint
class ScSwitchActivity : ScServiceActivity(ShortcutCommand.SWITCH)

/** Starts the core unless it is already running. */
@AndroidEntryPoint
class ScStartActivity : ScServiceActivity(ShortcutCommand.START)

/** Stops the core if it is running. */
@AndroidEntryPoint
class ScStopActivity : ScServiceActivity(ShortcutCommand.STOP)

/**
 * Shared host of the three service entries. It holds no state and makes no decisions - it only
 * performs the platform work described by [ShortcutEvent] and hands the ViewModel its command.
 */
abstract class ScServiceActivity(private val command: ShortcutCommand) : BaseActivity() {

    // Android 8/9 edge-to-edge adds a light navigation-bar scrim even to a transparent window.
    override val configureSystemBars: Boolean = false

    /**
     * The command is not an Intent extra, so it travels through Hilt's assisted-injection
     * callback instead of the SavedStateHandle.
     */
    private val viewModel: ShortcutViewModel by viewModels(
        extrasProducer = { defaultViewModelCreationExtras
            .withCreationCallback<ShortcutViewModel.Factory> { factory ->
                factory.create(command)
            }
        }
    )

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        viewModel.onAction(ShortcutAction.VpnPermissionResult(result.resultCode == RESULT_OK))
    }

    // The headless composition still consumes service/finish events; composesContent must remain true.
    @Composable
    override fun ScreenContent() = ShortcutScreen(viewModel, ::handleEvent)

    /** @return true when the event has been consumed. */
    private fun handleEvent(event: BaseEvent): Boolean = when (event) {
        ShortcutEvent.FinishToBack -> {
            moveTaskToBack(true)
            finish()
            true
        }

        is ShortcutEvent.StartService -> completePlatformAction {
            if (!LauncherManager.isShortcutStartCurrent(event.generation)) {
                return@completePlatformAction ShortcutAction.PlatformCompleted(moveToBack = false)
            }
            val request = if (event.checkVpnPermission) VpnService.prepare(this) else null
            if (request == null) {
                val result = LauncherManager.startServiceFromShortcut(this, event.generation)
                ServiceStartFeedback.show(this, result)
                ShortcutAction.PlatformCompleted(moveToBack = result.accepted)
            } else {
                vpnPermission.launch(request)
                null
            }
        }

        ShortcutEvent.StopService -> completePlatformAction {
            LauncherManager.stopServiceFromShortcut()
            ShortcutAction.PlatformCompleted(moveToBack = true)
        }

        else -> false
    }

    private inline fun completePlatformAction(action: () -> ShortcutAction?): Boolean {
        val result = try {
            action()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Service shortcut failed", e)
            ShortcutAction.PlatformFailed
        }
        result?.let(viewModel::onAction)
        return true
    }
}

/** Keeps the existing shortcut component while all scanner UI lives in Main's graph. */
@AndroidEntryPoint
class ScScannerActivity : BaseActivity() {
    override val composesContent: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(ExternalEntry.Scanner.toIntent(this))
        finish()
    }

    @Composable
    override fun ScreenContent() = Unit
}
