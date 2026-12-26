package com.v2ray.ang.ui.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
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
    val flow = editor.text(ServerField.FLOW)
    val vision = configType == EConfigType.VLESS && flow.isNotBlank() && !xdrive
    val mode = editor.text(ServerField.MULTIPLEX_MODE)
    // Raw Xray tokens, deliberately untranslated: they are the value the config carries.
    val udp443Values = stringArrayResource(R.array.mux_xudp_proxy_udp443_value)
        .filter { !xdrive || it != MultiplexPolicy.UDP443_SKIP }
        .map { it to it }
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
                AppConfig.MUX_MAX_INNER_CONNS_DEFAULT,
                AppConfig.MUX_MAX_INNER_CONNS_DEFAULT,
                MultiplexPolicy.UDP443_REJECT
            ),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = FieldHorizontalPad)
        )
        if (mode == "default") {
            val noOverride: ProfileMultiplexData? = null
            val inherited = MultiplexPolicy.resolve(
                configType, network, noOverride, flow,
                options.multiplexDefaultEnabled, options.multiplexDefaults
            )
            Text(
                text = if (inherited == null) {
                    stringResource(R.string.server_mux_inherited_off)
                } else {
                    stringResource(
                        R.string.server_mux_inherited_pools,
                        inherited.maxInnerConns,
                        inherited.xudpMaxInnerConns,
                        inherited.xudpProxyUDP443
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = FieldHorizontalPad)
            )
        }
        if (vision) {
            Text(
                text = stringResource(R.string.server_mux_vision),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = FieldHorizontalPad)
            )
            if (mode == "custom" &&
                editor.text(ServerField.MULTIPLEX_XUDP_MAX_INNER_CONNS).toIntOrNull() == 0
            ) {
                Text(
                    text = stringResource(R.string.server_mux_vision_off),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = FieldHorizontalPad)
                )
            }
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
            // Vision pins the TCP pool off, so only its XUDP counterpart is editable there.
            if (!vision) {
                ServerTextField(
                    R.string.server_mux_max_inner_conns, ServerField.MULTIPLEX_MAX_INNER_CONNS,
                    editor, fieldErrors, KeyboardType.Number
                )
                ServerTextField(
                    R.string.server_mux_max_reuse_times, ServerField.MULTIPLEX_MAX_REUSE_TIMES,
                    editor, fieldErrors, KeyboardType.Number
                )
            }
            ServerTextField(
                R.string.server_mux_xudp_max_inner_conns, ServerField.MULTIPLEX_XUDP_MAX_INNER_CONNS,
                editor, fieldErrors, KeyboardType.Number
            )
            ServerTextField(
                R.string.server_mux_xudp_max_reuse_times, ServerField.MULTIPLEX_XUDP_MAX_REUSE_TIMES,
                editor, fieldErrors, KeyboardType.Number
            )
            ServerIdDropdownField(
                label = stringResource(R.string.server_mux_udp443),
                state = editor[ServerField.MULTIPLEX_UDP443],
                options = udp443Values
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
