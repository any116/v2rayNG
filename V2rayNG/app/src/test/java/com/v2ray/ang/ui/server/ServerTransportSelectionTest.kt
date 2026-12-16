package com.v2ray.ang.ui.server

import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.ui.components.StringOptions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ServerTransportSelectionTest {

    @Test
    fun switchingTcpHttpToKcpResetsTheSavedHeader() {
        val editor = editor("tcp", "http")

        editor.selectNetwork("kcp", options.headerOptionsFor("kcp"))

        val profile = savedProfile(editor)
        assertEquals("kcp", profile.network)
        assertEquals("none", profile.headerType)
        assertEquals("none", editor.text(ServerField.HEADER_TYPE))
    }

    @Test
    fun switchingKcpSrtpToTcpResetsTheSavedHeader() {
        val editor = editor("kcp", "srtp")

        editor.selectNetwork("tcp", options.headerOptionsFor("tcp"))

        val profile = savedProfile(editor)
        assertEquals("tcp", profile.network)
        assertEquals("none", profile.headerType)
        assertEquals("none", editor.text(ServerField.HEADER_TYPE))
    }

    @Test
    fun switchingBetweenTcpAndKcpPreservesACompatibleHeader() {
        val editor = editor("tcp", "none")

        editor.selectNetwork("kcp", options.headerOptionsFor("kcp"))
        assertEquals("none", savedProfile(editor).headerType)
        editor.selectNetwork("tcp", options.headerOptionsFor("tcp"))
        assertEquals("none", savedProfile(editor).headerType)
    }

    @Test
    fun leavingAndReturningToKcpPreservesASupportedHeader() {
        val editor = editor("kcp", "srtp")

        editor.selectNetwork("ws", options.headerOptionsFor("ws"))
        assertEquals("srtp", savedProfile(editor).headerType)
        editor.selectNetwork("kcp", options.headerOptionsFor("kcp"))

        assertEquals("srtp", savedProfile(editor).headerType)
    }

    @Test
    fun loadingOrReselectingTheSameNetworkDoesNotRewriteTheHeader() {
        val editor = editor("kcp", "http")
        val before = editor.snapshot()
        assertEquals("http", savedProfile(editor).headerType)

        editor.selectNetwork("kcp", options.headerOptionsFor("kcp"))

        assertEquals(before, editor.snapshot())
        assertEquals("http", savedProfile(editor).headerType)
    }

    @Test
    fun networkChangesDoNotModifySeparateTransportSelectorsOrOtherDraftFields() {
        val editor = editor("tcp", "http")
        val before = editor.snapshot().form

        editor.selectNetwork("kcp", options.headerOptionsFor("kcp"))

        assertEquals(before.copy(network = "kcp", headerType = "none"), editor.snapshot().form)
        for (network in listOf("ws", "grpc", "xhttp", "xdrive")) {
            val previous = editor.snapshot().form
            editor.selectNetwork(network, options.headerOptionsFor(network))
            assertEquals(previous.copy(network = network), editor.snapshot().form)
        }
    }

    @Test
    fun switchingFromAnotherTransportToTcpOrKcpResetsAnUnsupportedHeader() {
        for (network in listOf("tcp", "kcp")) {
            val editor = editor("ws", "unsupported")

            editor.selectNetwork(network, options.headerOptionsFor(network))

            assertEquals(network, savedProfile(editor).network)
            assertEquals("none", savedProfile(editor).headerType)
        }
    }

    private fun editor(network: String, header: String) = ServerEditorState().apply {
        initialize(
            ServerForm(
                network = network,
                headerType = header,
                host = "example.com",
                path = "/transport",
                seed = "seed",
                mode = "multi",
                xhttpMode = "stream-up",
                service = "s3"
            ),
            ""
        )
    }

    private fun savedProfile(editor: ServerEditorState): ProfileItem =
        editor.snapshot().form.toProfileItem(ProfileItem(configType = EConfigType.VLESS), EConfigType.VLESS)

    private val options = FieldOptions(
        networks = StringOptions(listOf("tcp", "kcp", "ws", "grpc", "xhttp", "xdrive")),
        tcpHeaders = StringOptions(listOf("none", "http")),
        kcpHeaders = StringOptions(listOf("none", "srtp", "utp", "wechat-video", "dtls", "wireguard", "dns")),
        grpcModes = StringOptions(listOf("gun", "multi")),
        xhttpModes = StringOptions(listOf("auto", "packet-up", "stream-up")),
        streamSecurities = StringOptions.Empty,
        uTls = StringOptions.Empty,
        alpn = StringOptions.Empty,
        browserDialer = StringOptions.Empty,
        vmessSecurities = StringOptions.Empty,
        ssSecurities = StringOptions.Empty,
        hysteria2ObfsTypes = StringOptions.Empty,
        flows = StringOptions.Empty,
        xdriveServices = StringOptions.Empty,
        policyGroupTypes = StringOptions.Empty
    )
}
