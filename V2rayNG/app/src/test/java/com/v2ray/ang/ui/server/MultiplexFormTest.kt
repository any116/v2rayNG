package com.v2ray.ang.ui.server

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.saveable.SaverScope
import com.v2ray.ang.R
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMultiplex
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MultiplexFormTest {
    @Test
    fun restoringPreMultiplexDraftKeepsExistingEditsAndSuppliesOptionalDefaults() {
        val editor = ServerEditorState()
        editor.initialize(ServerForm(remarks = "unsaved edit"), "")
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        val saved = checkNotNull(with(ServerEditorState.Saver) { scope.save(editor) }) as List<*>
        val oldFields = (saved[0] as List<*>).filterNot { entry ->
            ((entry as List<*>)[0] as String).startsWith("MULTIPLEX_")
        }
        val oldPayload = saved.toMutableList().apply { this[0] = oldFields }
        val restored = checkNotNull(ServerEditorState.Saver.restore(oldPayload))
        assertEquals("unsaved edit", restored.snapshot().form.remarks)
        assertEquals("default", restored.snapshot().form.multiplexMode)
        assertEquals("8", restored.snapshot().form.multiplexConcurrency)
    }

    @Test
    fun inheritanceExplicitOffAndCustomSurviveProfileRoundTrip() {
        val initial = ProfileItem.create(EConfigType.VLESS)
        listOf(null, ProfileMultiplex(0, 0), ProfileMultiplex(16, 0, "skip")).forEach { pools ->
            val node = initial.copy(multiplex = pools)
            assertEquals(pools, ServerForm.from(node).toProfileItem(node, EConfigType.VLESS).multiplex)
        }
        val custom = ServerForm(multiplexMode = "custom", multiplexConcurrency = "16")
        assertNull(custom.toProfileItem(initial, EConfigType.TROJAN).multiplex)
    }

    @Test
    fun customPoolsRejectNegativeOutOfRangeAndMalformedValuesButAcceptZero() {
        val form = ServerForm(multiplexMode = "custom")
        listOf("-1", "1025", "bad", "").forEach { value ->
            val errors = ServerValidator.validateForm(EConfigType.VLESS, form.copy(multiplexConcurrency = value))
            assertEquals(R.string.server_mux_concurrency_error, errors[ServerField.MULTIPLEX_CONCURRENCY])
        }
        val errors = ServerValidator.validateForm(
            EConfigType.VMESS, form.copy(multiplexConcurrency = "0", multiplexXudpConcurrency = "1024")
        )
        assertFalse(errors.containsKey(ServerField.MULTIPLEX_CONCURRENCY))
        assertFalse(errors.containsKey(ServerField.MULTIPLEX_XUDP_CONCURRENCY))
        assertFalse(ServerValidator.validateForm(EConfigType.TROJAN, form.copy(multiplexConcurrency = "bad"))
            .containsKey(ServerField.MULTIPLEX_CONCURRENCY))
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
        editor[ServerField.MULTIPLEX_CONCURRENCY].setTextAndPlaceCursorAtEnd("16")
        editor[ServerField.MULTIPLEX_UDP443].setTextAndPlaceCursorAtEnd("allow")
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        val saved = checkNotNull(with(ServerEditorState.Saver) { scope.save(editor) })
        val restored = checkNotNull(ServerEditorState.Saver.restore(saved))
        assertEquals(editor.snapshot(), restored.snapshot())
        val pools = restored.snapshot().form.toProfileItem(ProfileItem.create(EConfigType.VLESS), EConfigType.VLESS)
        assertEquals(ProfileMultiplex(16, 8, "allow"), pools.multiplex)
    }
}
