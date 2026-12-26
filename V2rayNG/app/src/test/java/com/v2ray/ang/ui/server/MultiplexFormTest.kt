package com.v2ray.ang.ui.server

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.saveable.SaverScope
import com.v2ray.ang.R
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMultiplex
import com.v2ray.ang.data.repository.toServerFormData
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MultiplexFormTest {
    @Test
    fun inheritanceExplicitOffAndCustomSurviveProfileRoundTrip() {
        val initial = ProfileItem.create(EConfigType.VLESS)
        val overrides = listOf(
            null,
            ProfileMultiplex(0, 0),
            ProfileMultiplex(16, 0, "skip"),
            ProfileMultiplex(16, 8, "allow", maxReuseTimes = 64, xudpMaxReuseTimes = 128)
        )
        overrides.forEach { pools ->
            val node = initial.copy(multiplex = pools)
            assertEquals(pools, node.toServerFormData().toProfileItem(node, EConfigType.VLESS).multiplex)
        }
        val custom = ServerForm(multiplexMode = "custom", multiplexMaxInnerConns = "16")
        assertNull(custom.toProfileItem(initial, EConfigType.TROJAN).multiplex)
    }

    @Test
    fun customPoolsRejectNegativeOutOfRangeAndMalformedValuesButAcceptZero() {
        val form = ServerForm(multiplexMode = "custom")
        listOf("-1", "1025", "bad", "").forEach { value ->
            val errors = ServerValidator.validateForm(EConfigType.VLESS, form.copy(multiplexMaxInnerConns = value))
            assertEquals(R.string.server_mux_max_inner_conns_error, errors[ServerField.MULTIPLEX_MAX_INNER_CONNS])
        }
        val errors = ServerValidator.validateForm(
            EConfigType.VMESS,
            form.copy(multiplexMaxInnerConns = "0", multiplexXudpMaxInnerConns = "1024")
        )
        assertFalse(errors.containsKey(ServerField.MULTIPLEX_MAX_INNER_CONNS))
        assertFalse(errors.containsKey(ServerField.MULTIPLEX_XUDP_MAX_INNER_CONNS))
        assertFalse(ServerValidator.validateForm(EConfigType.TROJAN, form.copy(multiplexMaxInnerConns = "bad"))
            .containsKey(ServerField.MULTIPLEX_MAX_INNER_CONNS))
    }

    @Test
    fun reuseLimitsAcceptBlankZeroAndValidNumbersButRejectNegatives() {
        val form = ServerForm(multiplexMode = "custom")
        listOf("", "0", "65535").forEach { value ->
            val errors = ServerValidator.validateForm(
                EConfigType.VLESS,
                form.copy(multiplexMaxReuseTimes = value, multiplexXudpMaxReuseTimes = value)
            )
            assertFalse(errors.containsKey(ServerField.MULTIPLEX_MAX_REUSE_TIMES), "value=$value")
            assertFalse(errors.containsKey(ServerField.MULTIPLEX_XUDP_MAX_REUSE_TIMES), "value=$value")
        }
        listOf("-1", "65536", "bad").forEach { value ->
            val errors = ServerValidator.validateForm(
                EConfigType.VLESS,
                form.copy(multiplexMaxReuseTimes = value, multiplexXudpMaxReuseTimes = value)
            )
            assertEquals(R.string.server_mux_max_reuse_times_error, errors[ServerField.MULTIPLEX_MAX_REUSE_TIMES])
            assertEquals(
                R.string.server_mux_max_reuse_times_error,
                errors[ServerField.MULTIPLEX_XUDP_MAX_REUSE_TIMES]
            )
        }
    }

    @Test
    fun visionHidesAndDoesNotValidateTheTcpPoolFields() {
        val form = ServerForm(
            multiplexMode = "custom",
            flow = "xtls-rprx-vision",
            multiplexMaxInnerConns = "bad",
            multiplexMaxReuseTimes = "-1",
            multiplexXudpMaxInnerConns = "16"
        )
        val errors = ServerValidator.validateForm(EConfigType.VLESS, form)
        assertFalse(errors.containsKey(ServerField.MULTIPLEX_MAX_INNER_CONNS))
        assertFalse(errors.containsKey(ServerField.MULTIPLEX_MAX_REUSE_TIMES))
        assertFalse(errors.containsKey(ServerField.MULTIPLEX_XUDP_MAX_INNER_CONNS))
    }

    @Test
    fun xdriveCannotBeDisabledOrSkipUdp443() {
        val form = ServerForm(network = NetworkType.XDRIVE.type, multiplexMode = "off")
        assertTrue(ServerValidator.validateForm(EConfigType.VLESS, form).containsKey(ServerField.MULTIPLEX_MODE))
        val errors = ServerValidator.validateForm(
            EConfigType.VLESS,
            form.copy(multiplexMode = "custom", multiplexUdp443 = "skip")
        )
        assertTrue(errors.containsKey(ServerField.MULTIPLEX_UDP443))
    }

    @Test
    fun customDraftAndHiddenValuesSurviveSaverAndImmediateSnapshot() {
        val editor = ServerEditorState()
        editor.initialize(ServerForm(multiplexMode = "custom"), "")
        editor[ServerField.MULTIPLEX_MAX_INNER_CONNS].setTextAndPlaceCursorAtEnd("16")
        editor[ServerField.MULTIPLEX_MAX_REUSE_TIMES].setTextAndPlaceCursorAtEnd("64")
        editor[ServerField.MULTIPLEX_UDP443].setTextAndPlaceCursorAtEnd("allow")
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        val saved = checkNotNull(with(ServerEditorState.Saver) { scope.save(editor) })
        val restored = checkNotNull(ServerEditorState.Saver.restore(saved))
        assertEquals(editor.snapshot(), restored.snapshot())
        val pools = restored.snapshot().form.toProfileItem(ProfileItem.create(EConfigType.VLESS), EConfigType.VLESS)
        assertEquals(ProfileMultiplex(16, 8, "allow", maxReuseTimes = 64), pools.multiplex)
    }
}
