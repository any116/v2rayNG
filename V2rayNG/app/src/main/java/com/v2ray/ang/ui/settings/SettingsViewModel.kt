package com.v2ray.ang.ui.settings

import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.settings.BoolPref
import com.v2ray.ang.data.repository.SettingsRepository
import com.v2ray.ang.dto.settings.StringPref
import com.v2ray.ang.ui.AppRoute
import com.v2ray.ang.ui.base.BaseResult
import com.v2ray.ang.ui.base.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repo: SettingsRepository
) : BaseViewModel<SettingsUiState, SettingsAction>(SettingsUiState()) {

    private var writeJob: Job? = null
    private var exiting = false

    init {
        load()
    }

    override fun onAction(action: SettingsAction) {
        if (exiting || (!state.loaded && action != SettingsAction.Back)) return
        when (action) {
            SettingsAction.Back -> exit()
            is SettingsAction.BoolChanged -> {
                val checkRoot = action.value && action.pref in RootPreferences
                enqueue(loading = checkRoot) { onBoolChanged(action.pref, action.value) }
            }
            is SettingsAction.TextChanged -> enqueue { onTextChanged(action.pref, action.value) }
            SettingsAction.ModeHelpClicked -> navigate(AppRoute.OpenUrl(AppConfig.APP_WIKI_MODE))
        }
    }

    private fun load() = launch(loading = true) {
        val prefs = repo.load()
        setState {
            copy(
                bools = prefs.bools,
                strings = prefs.strings,
                dynamicColorSupported = prefs.dynamicColorSupported
            )
        }
    }

    private fun exit() {
        exiting = true
        launch(loading = true) {
            writeJob?.join()
            finishWith(
                if (state.changed) {
                    BaseResult.Changed(restartService = state.restartService, refreshList = true)
                } else {
                    BaseResult.Cancelled
                }
            )
        }
    }

    private suspend fun onBoolChanged(pref: BoolPref, value: Boolean) {
        if (state[pref] == value) return
        val bools = mapOf(pref to value)
        when (pref) {
            BoolPref.ROOT_MODE_ENABLE, BoolPref.ROOT_LAN_SHARING -> {
                if (!value) {
                    commit(bools = bools)
                } else if (repo.ensureRoot()) {
                    commit(bools = bools + SocksInboundRequirements)
                } else {
                    toastError(R.string.toast_root_required)
                }
            }
            BoolPref.USE_HEV_TUNNEL ->
                commit(bools = if (value && state.isVpn) bools + SocksInboundRequirements else bools)
            BoolPref.ENABLE_LOCAL_PROXY -> {
                if (state.localProxyForced) return
                commit(bools = if (value) bools else bools + (BoolPref.APPEND_HTTP_PROXY to false))
            }
            BoolPref.SOCKS_ENABLE_UDP -> if (!state.socksUdpForced) commit(bools = bools)
            BoolPref.DYNAMIC_COLOR -> if (state.dynamicColorSupported) commit(bools = bools)
            else -> commit(bools = bools)
        }
    }

    private suspend fun onTextChanged(pref: StringPref, value: String) {
        val text = value.trim()
        val normalized = when (pref) {
            StringPref.DELAY_TEST_TIMEOUT_MS -> text.toLongOrNull()
                ?.takeIf { it > 0 }
                ?.coerceAtMost(AppConfig.DELAY_TEST_MAX_TIMEOUT_MS)
                ?.toString() ?: pref.default
            StringPref.OBS_LEAST_PING_INTERVAL,
            StringPref.OBS_LEAST_LOAD_INTERVAL,
            StringPref.OBS_LEAST_LOAD_TIMEOUT -> validDuration(text) ?: return
            StringPref.OBS_LEAST_LOAD_SAMPLING -> validSampling(text) ?: return
            StringPref.HYSTERIA2_HOP_INTERVAL -> text.ifEmpty { pref.default }
            StringPref.MUX_MAX_INNER_CONNS,
            StringPref.MUX_XUDP_MAX_INNER_CONNS -> validMuxMaxInnerConns(text) ?: return
            StringPref.MUX_MAX_REUSE_TIMES,
            StringPref.MUX_XUDP_MAX_REUSE_TIMES -> validMuxMaxReuseTimes(text) ?: return
            else -> text
        }
        val bools = if (pref == StringPref.MODE && normalized == AppConfig.VPN && state[BoolPref.USE_HEV_TUNNEL]) {
            SocksInboundRequirements
        } else {
            emptyMap()
        }
        commit(bools = bools, strings = mapOf(pref to normalized))
    }

    private fun validDuration(value: String): String? {
        if (AppConfig.OBSERVATORY_DURATION_PATTERN.matches(value)) return value
        toastError(R.string.toast_invalid_observatory_duration)
        return null
    }

    private fun validSampling(value: String): String? {
        val sampling = value.toIntOrNull()?.takeIf { it > 0 }
        if (sampling != null) return sampling.toString()
        toastError(R.string.toast_invalid_observatory_sampling)
        return null
    }

    private fun validMuxMaxInnerConns(value: String): String? {
        val maxInnerConns = value.toIntOrNull()?.takeIf { it in AppConfig.MUX_MAX_INNER_CONNS_RANGE }
        if (maxInnerConns != null) return maxInnerConns.toString()
        toastError(R.string.server_mux_max_inner_conns_error)
        return null
    }

    /** Blank is valid and keeps Xray's own reuse limit. */
    private fun validMuxMaxReuseTimes(value: String): String? {
        if (value.isEmpty()) return ""
        val maxReuseTimes = value.toIntOrNull()?.takeIf { it in AppConfig.MUX_REUSE_TIMES_RANGE }
        if (maxReuseTimes != null) return maxReuseTimes.toString()
        toastError(R.string.server_mux_max_reuse_times_error)
        return null
    }

    private fun enqueue(loading: Boolean = false, write: suspend () -> Unit) {
        val previous = writeJob
        writeJob = launch(loading = loading) {
            previous?.join()
            write()
        }
    }

    private suspend fun commit(
        bools: Map<BoolPref, Boolean> = emptyMap(),
        strings: Map<StringPref, String> = emptyMap()
    ) {
        val changedBools = bools.filter { (pref, value) -> state[pref] != value }
        val changedStrings = strings.filter { (pref, value) -> state[pref] != value }
        if (changedBools.isEmpty() && changedStrings.isEmpty()) return

        withContext(NonCancellable) { repo.setPreferences(changedBools, changedStrings) }
        setState {
            copy(
                bools = this.bools + changedBools,
                strings = this.strings + changedStrings,
                changed = true,
                restartService = restartService || repo.requiresServiceRestart(changedBools.keys, changedStrings.keys)
            )
        }
        changedStrings[StringPref.LANGUAGE]?.let { platform(SettingsEvent.ApplyLanguage(it)) }
        if (BoolPref.PREDICTIVE_BACK in changedBools) platform(SettingsEvent.PredictiveBackChanged)
    }

    private companion object {
        val RootPreferences = setOf(BoolPref.ROOT_MODE_ENABLE, BoolPref.ROOT_LAN_SHARING)
        val SocksInboundRequirements = mapOf(BoolPref.ENABLE_LOCAL_PROXY to true, BoolPref.SOCKS_ENABLE_UDP to true)
    }
}
