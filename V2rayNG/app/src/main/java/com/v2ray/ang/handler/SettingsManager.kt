package com.v2ray.ang.handler

import android.content.Context
import android.content.res.AssetManager
import android.os.Build
import android.text.TextUtils
import com.v2ray.ang.AngApplication
import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.ANG_PACKAGE
import com.v2ray.ang.AppConfig.GEOIP_PRIVATE
import com.v2ray.ang.AppConfig.GEOSITE_PRIVATE
import com.v2ray.ang.AppConfig.TAG_DIRECT
import com.v2ray.ang.AppConfig.VPN
import com.v2ray.ang.data.dao.ProfileDao
import com.v2ray.ang.data.dao.RoutingDao
import com.v2ray.ang.data.dao.SubscriptionDao
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.RulesetItem
import com.v2ray.ang.data.settings.Prefs
import com.v2ray.ang.data.settings.SettingsStore
import com.v2ray.ang.di.PlatformDependencies
import com.v2ray.ang.dto.core.V2rayConfig
import com.v2ray.ang.enums.network.VpnInterfaceAddressConfig
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.enums.routing.RoutingType
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import kotlin.random.Random

object SettingsManager {

    private const val DYNAMIC_SOCKS_PORT_MIN = 10000
    private const val MAX_LOCAL_PORT = 65535
    private val assetCopyLock = Any()

    private val settings: SettingsStore by lazy {
        PlatformDependencies.settingsStore(AngApplication.application)
    }

    /**
     * by lazy: every accessor goes through EntryPointAccessors.fromApplication, which resolves
     * the Hilt graph on each call.
     */
    private val profileDao: ProfileDao by lazy {
        PlatformDependencies.profileDao(AngApplication.application)
    }

    private val subscriptionDao: SubscriptionDao by lazy {
        PlatformDependencies.subscriptionDao(AngApplication.application)
    }

    private val routingDao: RoutingDao by lazy {
        PlatformDependencies.routingDao(AngApplication.application)
    }

    // ---------------- routing rulesets ----------------

    /**
     * Seeds the preset rulesets when the table is empty. Idempotent: called from application
     * bootstrap and again at the head of the core startup sequence.
     */
    suspend fun ensureRoutingRulesets(context: Context) {
        if (routingDao.count() != 0) return
        val presets = getPresetRoutingRulesets(context) ?: return
        routingDao.replaceAll(presets, onlyIfEmpty = true)
    }

    private fun getPresetRoutingRulesets(
        context: Context,
        type: RoutingType = RoutingType.WHITE
    ): List<RulesetItem>? {
        val assets = Utils.readTextFromAssets(context, type.fileName)
        if (TextUtils.isEmpty(assets)) return null
        return JsonUtil.fromJsonSafe(assets, Array<RulesetItem>::class.java)?.toList()
    }

    suspend fun resetRoutingRulesetsFromPresets(
        context: Context,
        type: RoutingType,
        onlyIfEmpty: Boolean
    ): Boolean {
        val presets = getPresetRoutingRulesets(context, type) ?: return false
        return applyRoutingImport(presets, onlyIfEmpty)
    }

    suspend fun resetRoutingRulesets(content: String, onlyIfEmpty: Boolean): Boolean {
        val rules = JsonUtil.fromJsonSafe(content, Array<RulesetItem>::class.java)?.toList()
        if (rules.isNullOrEmpty()) return false
        return applyRoutingImport(rules, onlyIfEmpty)
    }

    private suspend fun applyRoutingImport(rules: List<RulesetItem>, onlyIfEmpty: Boolean): Boolean {
        currentCoroutineContext().ensureActive()
        return withContext(NonCancellable) { routingDao.replaceAll(rules, onlyIfEmpty) }
    }

    suspend fun getRoutingRuleset(id: String?): RulesetItem? {
        if (id.isNullOrEmpty()) return null
        return routingDao.find(id)
    }

    /**
     * Inserts or updates one rule. A new rule goes to the top, because rule order is match
     * priority and that is where the previous list based implementation put it.
     */
    suspend fun saveRoutingRuleset(id: String?, ruleset: RulesetItem?) {
        if (ruleset == null) return
        if (ruleset.id.isBlank()) {
            ruleset.id = UUID.randomUUID().toString()
        }
        val targetId = id?.takeIf { it.isNotEmpty() } ?: ruleset.id
        val existing = routingDao.find(targetId)
        if (existing != null) {
            routingDao.upsert(ruleset.copy(id = targetId, sortOrder = existing.sortOrder))
            return
        }
        val head = routingDao.all().firstOrNull()?.sortOrder ?: ProfileItem.SORT_STEP
        routingDao.upsert(ruleset.copy(id = targetId, sortOrder = head - ProfileItem.SORT_STEP))
    }

    suspend fun removeRoutingRuleset(id: String?) {
        if (id.isNullOrEmpty()) return
        routingDao.delete(id)
    }

    /**
     * Suspend because the enabled rules now come from the database. The core startup sequence
     * evaluates this once and carries the result in CoreConfigContext instead of calling it
     * while building the tun interface.
     */
    suspend fun routingRulesetsBypassLan(): Boolean {
        when (Prefs.string(AppConfig.PREF_VPN_BYPASS_LAN) ?: "1") {
            "1" -> return true
            "2" -> return false
        }

        val guid = profileDao.selectedGuid() ?: return false
        val config = profileDao.findByGuid(guid) ?: return false
        if (config.configType == EConfigType.CUSTOM) {
            val raw = profileDao.raw(guid) ?: return false
            val v2rayConfig = JsonUtil.fromJsonSafe(raw, V2rayConfig::class.java)
            return v2rayConfig?.routing?.rules
                ?.filter { it.process.isNullOrEmpty() && it.outboundTag == TAG_DIRECT }
                ?.any {
                    it.domain?.contains(GEOSITE_PRIVATE) == true ||
                        it.ip?.contains(GEOIP_PRIVATE) == true
                } == true
        }

        return routingDao.enabled()
            .filter { it.process.isNullOrEmpty() && it.outboundTag == TAG_DIRECT }
            .any {
                it.domain?.contains(GEOSITE_PRIVATE) == true ||
                    it.ip?.contains(GEOIP_PRIVATE) == true
            }
    }

    // ---------------- profiles ----------------

    /**
     * Routing outbound tags and proxy chain nodes are referenced by remark, so this is an
     * indexed single row lookup now instead of decoding every payload in the store.
     */
    suspend fun getServerViaRemarks(remarks: String?): ProfileItem? {
        if (remarks.isNullOrEmpty()) return null
        return profileDao.findByRemarks(remarks)
    }

    suspend fun getProfileRemarks(
        excludeConfigTypes: Set<EConfigType> = setOf(EConfigType.CUSTOM)
    ): List<String> = profileDao.remarks(excludeConfigTypes.map { it.value })

    /**
     * Idempotent bootstrap step, called alongside ensureRoutingRulesets. Without it a fresh
     * install has no group row at all and MainScreen renders nothing.
     */
    suspend fun ensureDefaultSubscription() {
        val repair = subscriptionDao.ensureDefault(AppConfig.DEFAULT_SUBSCRIPTION_REMARKS)
        if (repair.createdDefault || repair.adoptedProfiles > 0) {
            LogUtil.i(
                AppConfig.TAG,
                "Default subscription repaired: created=${repair.createdDefault}, " +
                    "adopted=${repair.adoptedProfiles}"
            )
        }
    }

    /**
     * Cancelling the worker stays outside the transaction: WorkManager writes to its own
     * database and must not be rolled back by a profile transaction failure.
     */
    suspend fun removeSubscriptionWithDefault(subid: String) {
        SubscriptionUpdater.cancelOne(subId = subid)
        subscriptionDao.removeWithDefault(subid, AppConfig.DEFAULT_SUBSCRIPTION_REMARKS, profileDao)
    }

    // ---------------- ports ----------------

    /** Exported configs can use the configured port before the first core launch. */
    suspend fun getSocksPort(): Int = resolveSocksPort(settings) ?: configuredSocksPort(settings)

    /** An HTTP request must not guess a dynamic port that the daemon has not published. */
    suspend fun getHttpPort(): Int = getHttpPort(settings, Utils.isXray())

    internal suspend fun getHttpPort(settings: SettingsStore, isXray: Boolean): Int =
        resolveSocksPort(settings)?.let { httpPortForSocksPort(it, isXray) } ?: 0

    internal fun httpPortForSocksPort(socksPort: Int, isXray: Boolean = Utils.isXray()): Int =
        when {
            socksPort !in 1..MAX_LOCAL_PORT -> 0
            isXray -> socksPort
            socksPort < MAX_LOCAL_PORT -> socksPort + 1
            else -> 0
        }

    private suspend fun resolveSocksPort(settings: SettingsStore): Int? =
        if (settings.bool(AppConfig.PREF_DYNAMIC_SOCKS_PORT)) {
            settings.readCommittedInt(AppConfig.CACHE_RUNTIME_SOCKS_PORT)
                ?.takeIf { it in DYNAMIC_SOCKS_PORT_MIN..MAX_LOCAL_PORT }
        } else {
            configuredSocksPort(settings)
        }

    private fun configuredSocksPort(settings: SettingsStore): Int =
        Utils.parseInt(settings.string(AppConfig.PREF_SOCKS_PORT), AppConfig.PORT_SOCKS.toInt())

    /** Only daemon startup may choose a port; commit it before configuring any listeners. */
    internal suspend fun prepareSocksPort(settings: SettingsStore): Int {
        if (!settings.bool(AppConfig.PREF_DYNAMIC_SOCKS_PORT)) return configuredSocksPort(settings)
        // Leave room for a separate HTTP listener at SOCKS + 1 on non-Xray builds.
        val port = Random.nextInt(DYNAMIC_SOCKS_PORT_MIN, MAX_LOCAL_PORT)
        settings.putInt(AppConfig.CACHE_RUNTIME_SOCKS_PORT, port)
        return port
    }

    fun getSocksUsername(): String? =
        Prefs.string(AppConfig.PREF_SOCKS_USERNAME)?.trim()?.takeIf { it.isNotEmpty() }

    fun getSocksPassword(): String? =
        Prefs.string(AppConfig.PREF_SOCKS_PASSWORD)?.trim()?.takeIf { it.isNotEmpty() }

    // ---------------- assets ----------------

    fun initAssets(context: Context, assets: AssetManager) {
        try {
            val path = Utils.userAssetPath(context).takeIf { it.isNotEmpty() } ?: return
            val folder = File(path)
            synchronized(assetCopyLock) {
                RandomAccessFile(File(folder, ".bundled-assets.lock"), "rw").use { lockFile ->
                    val lock = lockFile.channel.lock()
                    try {
                        val geo = setOf(
                            AppConfig.GEOSITE_DAT,
                            AppConfig.GEOIP_DAT,
                            AppConfig.GEOIP_ONLY_CN_PRIVATE_DAT
                        )
                        for (name in assets.list("").orEmpty().filter { it in geo }) {
                            val target = File(folder, name)
                            if (target.isFile && target.length() > 0L) continue
                            val staged = File.createTempFile(".bundled-", ".tmp", folder)
                            try {
                                assets.open(name).use { input ->
                                    FileOutputStream(staged).use { output ->
                                        input.copyTo(output)
                                        output.fd.sync()
                                    }
                                }
                                if (!staged.renameTo(target)) {
                                    throw IOException("Failed to install bundled asset: $name")
                                }
                                LogUtil.i(AppConfig.TAG, "Copied from apk assets folder to ${target.absolutePath}")
                            } finally {
                                if (staged.exists() && !staged.delete()) {
                                    LogUtil.w(AppConfig.TAG, "Failed to clean bundled asset staging file")
                                }
                            }
                        }
                    } finally {
                        lock.release()
                    }
                }
            }
        } catch (e: Exception) {
            LogUtil.e(ANG_PACKAGE, "asset copy failed", e)
        }
    }

    // ---------------- DNS ----------------

    fun getDomesticDnsServers(): List<String> {
        val domesticDns = Prefs.string(AppConfig.PREF_DOMESTIC_DNS) ?: AppConfig.DNS_DIRECT
        val ret = parseDnsServers(domesticDns) { Utils.isPureIpAddress(it) || Utils.isCoreDNSAddress(it) }
        return ret.ifEmpty { listOf(AppConfig.DNS_DIRECT) }
    }

    fun getRemoteDnsServers(): List<String> {
        val remoteDns = Prefs.string(AppConfig.PREF_REMOTE_DNS) ?: AppConfig.DNS_PROXY
        val ret = parseDnsServers(remoteDns) { Utils.isPureIpAddress(it) || Utils.isCoreDNSAddress(it) }
        return ret.ifEmpty { listOf(AppConfig.DNS_PROXY) }
    }

    fun getVpnDnsServers(): List<String> {
        val vpnDns = Prefs.string(AppConfig.PREF_VPN_DNS) ?: AppConfig.DNS_VPN
        return parseDnsServers(vpnDns) { Utils.isPureIpAddress(it) }
    }

    /** Trims each entry so comma-separated preferences with spaces retain valid DNS servers. */
    private fun parseDnsServers(raw: String, isValid: (String) -> Boolean): List<String> {
        return raw.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() && isValid(it) }
    }

    // ---------------- misc preferences ----------------

    fun getDelayTestUrl(second: Boolean = false): String {
        return if (second) {
            AppConfig.DELAY_TEST_URL2
        } else {
            Prefs.string(AppConfig.PREF_DELAY_TEST_URL) ?: AppConfig.DELAY_TEST_URL
        }
    }

    fun getDelayTestTimeoutSeconds(): Long {
        val timeoutMs = Prefs.string(AppConfig.PREF_DELAY_TEST_TIMEOUT_MS)?.toLongOrNull()
            ?.takeIf { it > 0 } ?: AppConfig.DELAY_TEST_TIMEOUT_MS
        return (timeoutMs.coerceAtMost(AppConfig.DELAY_TEST_MAX_TIMEOUT_MS) + 999L) / 1_000L
    }

    /** Clamped to 1..128; the stored value is user editable text. */
    fun getRealPingConcurrency(): Int {
        val value = Prefs.string(AppConfig.PREF_REAL_PING_CONCURRENCY)?.toIntOrNull() ?: 16
        return value.coerceIn(1, 128)
    }

    fun getCurrentVpnInterfaceAddressConfig(): VpnInterfaceAddressConfig =
        VpnInterfaceAddressConfig.fromIndex(
            Prefs.string(AppConfig.PREF_VPN_INTERFACE_ADDRESS_CONFIG_INDEX)?.toIntOrNull()
        )

    fun getVpnMtu(): Int = Utils.parseInt(Prefs.string(AppConfig.PREF_VPN_MTU), AppConfig.VPN_MTU)

    fun isUsingHevTun(): Boolean = Prefs.bool(AppConfig.PREF_USE_HEV_TUNNEL, true)

    fun isVpnMode(): Boolean {
        val mode = Prefs.string(AppConfig.PREF_MODE)
        return mode == null || mode == VPN
    }

    fun isRootMode(): Boolean = Prefs.bool(AppConfig.PREF_ROOT_MODE_ENABLE, false)

    fun canUseProcessRouting(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        if (isVpnMode() && isUsingHevTun()) return false
        return Prefs.bool(AppConfig.PREF_ROUTE_ONLY_ENABLED, false)
    }
}
