package com.v2ray.ang.ui.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.profile.ProfileMultiplexData
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import com.v2ray.ang.ui.components.FieldHorizontalPad
import com.v2ray.ang.util.MultiplexPolicy

/** Uses the same UI-owned draft and Save snapshot as the protocol and transport sections. */
@Composable
internal fun ServerMultiplexFields(
    configType: EConfigType,
    editor: ServerEditorState,
    options: ServerOptions,
    fieldErrors: Map<ServerField, Int>,
    modifier: Modifier = Modifier
) {
    if (!MultiplexPolicy.supports(configType)) return
    val network = editor.text(ServerField.NETWORK)
    val xdrive = network == NetworkType.XDRIVE.type
    val mode = editor.text(ServerField.MULTIPLEX_MODE)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(ServerDimens.FieldSpacing)) {
        Text(
            text = stringResource(R.string.server_mux_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = FieldHorizontalPad)
        )
        ServerIdDropdownField(
            label = stringResource(R.string.server_mux_mode),
            state = editor[ServerField.MULTIPLEX_MODE],
            options = buildList {
                add("default" to stringResource(R.string.server_mux_default))
                if (!xdrive) add("off" to stringResource(R.string.server_mux_off))
                add("custom" to stringResource(R.string.server_mux_custom))
            }
        )
        Text(
            text = stringResource(
                R.string.server_mux_initial_defaults,
                AppConfig.MUX_CONCURRENCY_DEFAULT,
                AppConfig.MUX_CONCURRENCY_DEFAULT,
                stringResource(R.string.server_mux_reject)
            ),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = FieldHorizontalPad)
        )
        if (mode == "default") {
            val noOverride: ProfileMultiplexData? = null
            val inherited = MultiplexPolicy.resolve(
                configType, network, noOverride,
                options.multiplexDefaultEnabled, options.multiplexDefaults
            )
            Text(
                text = if (inherited == null) {
                    stringResource(R.string.server_mux_inherited_off)
                } else {
                    val udp443 = when (inherited.xudpProxyUDP443) {
                        "allow" -> R.string.server_mux_allow
                        "skip" -> R.string.server_mux_skip
                        else -> R.string.server_mux_reject
                    }
                    stringResource(
                        R.string.server_mux_inherited_pools,
                        inherited.concurrency,
                        inherited.xudpConcurrency,
                        stringResource(udp443)
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = FieldHorizontalPad)
            )
        }
        if (configType == EConfigType.VLESS && editor.text(ServerField.FLOW).isNotBlank() && !xdrive) {
            Text(
                text = stringResource(R.string.server_mux_flow_help),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = FieldHorizontalPad)
            )
        }
        Text(
            text = stringResource(if (xdrive) R.string.server_mux_xdrive else R.string.server_mux_help),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = FieldHorizontalPad)
        )
        fieldErrors[ServerField.MULTIPLEX_MODE]?.let {
            Text(
                text = stringResource(it),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = FieldHorizontalPad)
            )
        }
        if (mode == "custom") {
            ServerTextField(
                R.string.server_mux_tcp, ServerField.MULTIPLEX_CONCURRENCY, editor, fieldErrors, KeyboardType.Number
            )
            ServerTextField(
                R.string.server_mux_xudp, ServerField.MULTIPLEX_XUDP_CONCURRENCY,
                editor, fieldErrors, KeyboardType.Number
            )
            ServerIdDropdownField(
                label = stringResource(R.string.server_mux_udp443),
                state = editor[ServerField.MULTIPLEX_UDP443],
                options = buildList {
                    add("reject" to stringResource(R.string.server_mux_reject))
                    add("allow" to stringResource(R.string.server_mux_allow))
                    if (!xdrive) add("skip" to stringResource(R.string.server_mux_skip))
                }
            )
            fieldErrors[ServerField.MULTIPLEX_UDP443]?.let {
                Text(
                    text = stringResource(it),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = FieldHorizontalPad)
                )
            }
        }
        if (network == NetworkType.XHTTP.type) {
            Text(
                text = stringResource(R.string.server_mux_xhttp),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = FieldHorizontalPad)
            )
        }
    }
}
