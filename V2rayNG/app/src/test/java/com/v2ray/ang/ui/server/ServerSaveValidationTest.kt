package com.v2ray.ang.ui.server

import com.v2ray.ang.R
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.fmt.CustomFmt
import com.v2ray.ang.fmt.CustomOutboundFmt
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ServerSaveValidationTest {
    @Test
    fun customFormatsRejectBlankAndNullDocuments() {
        for (input in listOf("", " \n\t", "null")) {
            assertThrows(IllegalArgumentException::class.java) { CustomFmt.parse(input) }
            assertThrows(IllegalArgumentException::class.java) { CustomOutboundFmt.parse(input) }
        }
    }

    @Test
    fun hysteria2RequiresAValidMainPortEvenWithPortHopping() {
        val form = ServerForm(
            remarks = "Hysteria2",
            address = "example.com",
            password = "password",
            portHopping = "4000-4010"
        )

        for (port in listOf("", "abc", "4000-4010", "0", "-1", "65536")) {
            val errors = ServerValidator.validateForm(EConfigType.HYSTERIA2, form.copy(port = port))
            assertEquals(R.string.server_lab_port, errors[ServerField.PORT], port)
        }
        for (port in listOf("1", "443", "65535")) {
            val errors = ServerValidator.validateForm(EConfigType.HYSTERIA2, form.copy(port = port))
            assertNull(errors[ServerField.PORT], port)
        }
    }
}
