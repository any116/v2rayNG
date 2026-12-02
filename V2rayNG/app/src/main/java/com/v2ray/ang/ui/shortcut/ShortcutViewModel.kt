package com.v2ray.ang.ui.shortcut

import com.v2ray.ang.R
import com.v2ray.ang.data.repository.ShortcutRepository
import com.v2ray.ang.ui.base.BaseViewModel
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel

@HiltViewModel(assistedFactory = ShortcutViewModel.Factory::class)
class ShortcutViewModel @AssistedInject constructor(
    @Assisted command: ShortcutCommand,
    private val repo: ShortcutRepository
) : BaseViewModel<ShortcutUiState, ShortcutAction>(ShortcutUiState(command)) {

    @AssistedFactory
    interface Factory {
        fun create(command: ShortcutCommand): ShortcutViewModel
    }

    private var pendingConsent: Long? = null

    init {
        dispatchCommand()
    }

    override fun onAction(action: ShortcutAction) {
        when (action) {
            is ShortcutAction.VpnPermissionResult -> {
                val generation = pendingConsent ?: return
                pendingConsent = null
                if (action.granted && repo.isStartCurrent(generation)) {
                    platform(ShortcutEvent.StartService(generation, checkVpnPermission = false))
                } else {
                    finishWith()
                }
            }
            is ShortcutAction.PlatformCompleted -> close(action.moveToBack)
            ShortcutAction.PlatformFailed -> reportFailureAndClose()
        }
    }

    private fun dispatchCommand() = launch(onError = { reportFailureAndClose() }) {
        if (state.command == ShortcutCommand.STOP) {
            platform(ShortcutEvent.StopService)
            return@launch
        }
        val generation = repo.startGeneration()
        val running = repo.isCoreRunning()
        when {
            !repo.isStartCurrent(generation) -> close(moveToBack = false)
            running && state.command == ShortcutCommand.SWITCH -> platform(ShortcutEvent.StopService)
            running -> close(moveToBack = true)
            else -> prepareStart(generation)
        }
    }

    private suspend fun prepareStart(generation: Long) {
        when (repo.awaitStartStorage(generation)) {
            null -> close(moveToBack = false)
            false -> reportFailureAndClose(R.string.boot_storage_not_ready)
            true -> {
                val checkVpnPermission = repo.requiresVpnPermission()
                if (checkVpnPermission) pendingConsent = generation
                platform(ShortcutEvent.StartService(generation, checkVpnPermission))
            }
        }
    }

    private fun close(moveToBack: Boolean) {
        pendingConsent = null
        if (moveToBack) platform(ShortcutEvent.FinishToBack) else finishWith()
    }

    private fun reportFailureAndClose(message: Int = R.string.toast_failure) {
        toastError(message)
        close(moveToBack = false)
    }
}
