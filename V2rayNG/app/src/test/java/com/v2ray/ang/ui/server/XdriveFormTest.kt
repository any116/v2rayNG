package com.v2ray.ang.ui.server

import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.repository.toProfileItem
import com.v2ray.ang.data.repository.toServerFormData
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.profile.NetworkType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class XdriveFormTest {

    @Test
    fun templateKeepsOptionalFolderAndSecretsWhenSaved() {
        val form = validTemplateForm(endpoint = "folder", secrets = "user, pass")
        val saved = form.toProfileItem(ProfileItem.create(EConfigType.VLESS), EConfigType.VLESS)

        assertEquals(NetworkType.XDRIVE.type, saved.network)
        assertEquals(AppConfig.XDRIVE_SERVICE_TEMPLATE, saved.service)
        assertEquals("folder", saved.endpoint)
        assertEquals("user, pass", saved.secrets)
        assertEquals(form.template, saved.template)
        assertEquals(null, saved.flow)
    }

    @Test
    fun templateFolderAndSecretsAreOptional() {
        val errors = ServerValidator.validateForm(
            EConfigType.VLESS,
            validTemplateForm(endpoint = "", secrets = "")
        )
        assertTrue(errors.isEmpty(), errors.toString())
    }

    @Test
    fun googleDriveNeedsExactlyThreeSecrets() {
        val valid = ServerForm(
            remarks = "Google Drive",
            address = "drive.example.com",
            password = "uuid",
            encryption = "native-encryption",
            network = NetworkType.XDRIVE.type,
            service = AppConfig.XDRIVE_SERVICE_GOOGLE_DRIVE,
            endpoint = "folder-id",
            secrets = "client-id, client-secret, refresh-token",
        )

        assertTrue(ServerValidator.validateForm(EConfigType.VLESS, valid).isEmpty())
        assertEquals(
            R.string.server_lab_xdrive_secrets_error,
            ServerValidator.validateForm(EConfigType.VLESS, valid.copy(secrets = "one, two"))[ServerField.SECRETS]
        )
    }

    @Test
    fun xdriveRequiresVlessEncryption() {
        val errors = ServerValidator.validateForm(EConfigType.VLESS, validTemplateForm().copy(encryption = "none"))

        assertEquals(R.string.server_lab_xdrive_encryption_error, errors[ServerField.ENCRYPTION])
    }

    @Test
    fun switchingToXdriveKeepsTheDraftButSavesWithoutFlow() {
        val editor = ServerEditorState()
        editor.initialize(validTemplateForm().copy(network = NetworkType.TCP.type, flow = "xtls-rprx-vision"), "")
        editor.selectNetwork(NetworkType.XDRIVE.type, null)
        val form = editor.snapshot().form
        val saved = form.toProfileItem(ProfileItem.create(EConfigType.VLESS), EConfigType.VLESS)

        assertEquals("xtls-rprx-vision", editor.text(ServerField.FLOW))
        assertEquals("", form.flow)
        assertTrue(ServerValidator.validateForm(EConfigType.VLESS, form).isEmpty())
        assertEquals(null, saved.flow)
        assertTrue(ServerValidator.validateForm(EConfigType.VLESS, saved.toServerFormData()).isEmpty())
    }

    @Test
    fun nonVlessXdriveAndOldServiceNameAreRejected() {
        val nonVlessErrors = ServerValidator.validateForm(EConfigType.VMESS, validTemplateForm())
        val oldServiceErrors = ServerValidator.validateForm(
            EConfigType.VLESS,
            validTemplateForm(service = "Google Drive", endpoint = "folder", secrets = "a, b, c")
        )

        assertEquals(R.string.server_lab_xdrive_vless_error, nonVlessErrors[ServerField.NETWORK])
        assertEquals(R.string.server_lab_xdrive_service_error, oldServiceErrors[ServerField.SERVICE])
    }

    @Test
    fun templateNamesRegexMustContainARealCaptureGroup() {
        val errors = ServerValidator.validateForm(
            EConfigType.VLESS,
            validTemplateForm(template = templateJson(namesRegex = "[()]"))
        )
        assertEquals(R.string.server_lab_xdrive_template, errors[ServerField.TEMPLATE])
    }

    @Test
    fun s3SettingsAndCredentialsSurviveEditing() {
        val form = validS3Form()
        val saved = form.toProfileItem(ProfileItem.create(EConfigType.VLESS), EConfigType.VLESS)
        val restored = saved.toServerFormData()

        assertEquals(AppConfig.XDRIVE_SERVICE_S3, saved.service)
        assertEquals(form.s3, saved.s3)
        assertEquals("access, secret, token", saved.secrets)
        assertEquals(form.endpoint, restored.endpoint)
        assertEquals(form.s3, restored.s3)
        assertEquals(form.secrets, restored.secrets)
        assertEquals(null, saved.template)
        assertTrue(ServerValidator.validateForm(EConfigType.VLESS, form).isEmpty())
        assertTrue(ServerValidator.validateForm(EConfigType.VLESS, saved.toServerFormData()).isEmpty())
    }

    @Test
    fun s3ValidationIsSharedByFormAndProfile() {
        val cases = listOf(
            Triple(
                validS3Form().copy(s3 = "{\"bucket\":\"bucket\"}"),
                ServerField.S3,
                R.string.server_lab_xdrive_s3_error
            ),
            Triple(
                validS3Form().copy(secrets = "access, , token"),
                ServerField.SECRETS,
                R.string.server_lab_xdrive_s3_secrets_error
            ),
            Triple(
                validS3Form().copy(endpoint = "../streams"),
                ServerField.ENDPOINT,
                R.string.server_lab_xdrive_s3_endpoint_error
            )
        )
        cases.forEach { (form, field, message) ->
            assertEquals(message, ServerValidator.validateForm(EConfigType.VLESS, form)[field])
            val profile = form.toProfileItem(ProfileItem.create(EConfigType.VLESS), EConfigType.VLESS)
            assertEquals(
                message,
                ServerValidator.validateForm(EConfigType.VLESS, profile.toServerFormData())[field]
            )
        }
    }

    @Test
    fun extraIsOptionalAndOnlyAppliesToXdrive() {
        val form = validS3Form().copy(xdriveExtra = """{"pollIntervalMs":50}""")
        val saved = form.toProfileItem(ProfileItem.create(EConfigType.VLESS), EConfigType.VLESS)

        assertTrue(ServerValidator.validateForm(EConfigType.VLESS, form).isEmpty())
        assertEquals(form.xdriveExtra, saved.toServerFormData().xdriveExtra)
        assertEquals(null, form.copy(xdriveExtra = " ").toProfileItem(saved, EConfigType.VLESS).xdriveExtra)
        assertEquals(
            null,
            form.copy(network = NetworkType.TCP.type).toProfileItem(saved, EConfigType.VLESS).xdriveExtra
        )
        assertEquals(
            R.string.server_lab_xdrive_extra_error,
            ServerValidator.validateForm(EConfigType.VLESS, form.copy(xdriveExtra = "[]"))[ServerField.XDRIVE_EXTRA]
        )
    }

    @Test
    fun switchingAwayFromS3ClearsItsSettings() {
        val form = validS3Form()
        val initial = form.toProfileItem(ProfileItem.create(EConfigType.VLESS), EConfigType.VLESS)
        val local = form.copy(service = AppConfig.XDRIVE_SERVICE_LOCAL).toProfileItem(initial, EConfigType.VLESS)
        val tcp = form.copy(network = NetworkType.TCP.type).toProfileItem(initial, EConfigType.VLESS)

        assertEquals(null, local.s3)
        assertEquals(null, local.secrets)
        assertEquals(null, tcp.s3)
        assertEquals(null, tcp.secrets)
    }

    @Test
    fun dbOptionsOnlySurviveForDatabaseStorage() {
        val form = validS3Form().copy(
            service = AppConfig.XDRIVE_SERVICE_DB,
            endpoint = "redis://db.example.org/0",
            secrets = "password",
            db = """{"prefix":"link-a"}"""
        )
        assertTrue(ServerValidator.validateForm(EConfigType.VLESS, form).isEmpty())
        val saved = form.toProfileItem(ProfileItem.create(EConfigType.VLESS), EConfigType.VLESS)
        assertEquals(form.db, saved.toServerFormData().db)
        assertEquals(null, saved.s3)
        assertEquals(null, validS3Form().toProfileItem(saved, EConfigType.VLESS).db)
    }

    private fun validS3Form() = validTemplateForm(
        service = AppConfig.XDRIVE_SERVICE_S3,
        endpoint = "https://s3.example.com/bucket",
        secrets = "access, secret, token"
    ).copy(s3 = """{"region":"us-east-1","prefix":"streams/client/"}""")

    private fun validTemplateForm(
        endpoint: String = "",
        secrets: String = "",
        service: String = AppConfig.XDRIVE_SERVICE_TEMPLATE,
        template: String = templateJson(),
    ) = ServerForm(
        remarks = "XDRIVE",
        address = "xdrive.example.com",
        password = "uuid",
        encryption = "native-encryption",
        network = NetworkType.XDRIVE.type,
        service = service,
        endpoint = endpoint,
        secrets = secrets,
        template = template,
    )

    private fun templateJson(namesRegex: String = "item:([^\\n]+)"): String =
        """
        {
          "put": {"url": "https://storage.example/put/{name}"},
          "get": {"url": "https://storage.example/get/{name}"},
          "delete": {"url": "https://storage.example/delete/{name}"},
          "list": {"url": "https://storage.example/list/{prefix}", "namesRegex": "$namesRegex"}
        }
        """.trimIndent()
}
