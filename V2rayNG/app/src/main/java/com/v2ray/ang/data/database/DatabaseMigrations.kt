package com.v2ray.ang.data.database

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.profile.PROFILE_PAYLOAD_VERSION
import com.v2ray.ang.data.profile.ProfilePayloadCodec
import com.v2ray.ang.data.profile.persistedTypeOf
import com.v2ray.ang.enums.profile.EConfigType

/** Adds the Xray WireGuard options without rewriting existing profile rows. */
val MIGRATION_1_2 = Migration(1, 2) { connection ->
    connection.execSQL("ALTER TABLE `profiles` ADD COLUMN `remoteDNS` TEXT")
}

/**
 * Splits list metadata from the complete protocol object.
 *
 * The migration rebuilds only the profiles table because SQLite cannot safely express the
 * required column removal as a portable Room schema change. Payload rows are written while the
 * old table still exists, so a failed migration rolls back both tables together.
 */
val MIGRATION_2_3 = Migration(2, 3) { connection ->
    // SQLite re-parses surviving subscriptions triggers while profiles is temporarily absent.
    // Drop all six first; The onOpen callback in appDatabaseBuilder recreates them after the rename completes.
    GROUP_ORDER_TRIGGER_NAMES.forEach { name ->
        connection.execSQL("DROP TRIGGER IF EXISTS `$name`")
    }

    // Copy configType verbatim so protocol ids unknown to this build survive the migration.
    connection.execSQL(
        """
        CREATE TABLE IF NOT EXISTS `profile_payload` (
            `guid` TEXT NOT NULL,
            `payloadVersion` INTEGER NOT NULL,
            `content` TEXT NOT NULL,
            `dedupeKey` TEXT NOT NULL DEFAULT '',
            PRIMARY KEY(`guid`)
        )
        """.trimIndent()
    )

    connection.execSQL(
        """
        CREATE TABLE `profiles_new` (
            `guid` TEXT NOT NULL,
            `sortOrder` INTEGER NOT NULL,
            `groupSortOrder` INTEGER NOT NULL DEFAULT 9223372036854775807,
            `configType` INTEGER NOT NULL,
            `subscriptionId` TEXT NOT NULL,
            `addedTime` INTEGER NOT NULL,
            `remarks` TEXT NOT NULL,
            `description` TEXT,
            `server` TEXT,
            `serverPort` TEXT,
            `network` TEXT,
            `security` TEXT,
            `insecure` INTEGER,
            PRIMARY KEY(`guid`)
        )
        """.trimIndent()
    )

    connection.execSQL(
        """
        INSERT INTO `profiles_new`(
            `guid`, `sortOrder`, `groupSortOrder`, `configType`, `subscriptionId`, `addedTime`,
            `remarks`, `description`, `server`, `serverPort`, `network`, `security`, `insecure`
        )
        SELECT `guid`, `sortOrder`, `groupSortOrder`, `configType`, `subscriptionId`, `addedTime`,
               `remarks`, `description`, `server`, `serverPort`, `network`, `security`,
               CASE
                   WHEN `insecure` IS NULL THEN NULL
                   WHEN `insecure` <> 0 THEN 1
                   ELSE 0
               END
          FROM `profiles`
        """.trimIndent()
    )
    connection.prepare(
        """
        INSERT INTO `profile_payload`(`guid`, `payloadVersion`, `content`, `dedupeKey`)
        VALUES (?, ?, ?, ?)
        """.trimIndent()
    ).use { payloadInsert ->
        connection.prepare(
            """
            SELECT `guid`, `sortOrder`, `groupSortOrder`, `dedupeKey`, `configVersion`, `configType`,
                   `subscriptionId`, `addedTime`, `remarks`, `description`, `server`, `serverPort`,
                   `password`, `method`, `flow`, `username`, `network`, `headerType`, `host`, `path`,
                   `seed`, `kcpMtu`, `kcpTti`, `quicSecurity`, `quicKey`, `mode`, `serviceName`,
                   `authority`, `xhttpMode`, `xhttpExtra`, `finalMask`, `security`, `sni`, `alpn`,
                   `fingerPrint`, `insecure`, `echConfigList`, `verifyPeerCertByName`, `pinnedCA256`,
                   `publicKey`, `shortId`, `spiderX`, `mldsa65Verify`, `secretKey`, `preSharedKey`,
                   `localAddress`, `reserved`, `mtu`, `obfsPassword`, `portHopping`,
                   `portHoppingInterval`, `pinSHA256`, `bandwidthDown`, `bandwidthUp`,
                   `policyGroupType`, `policyGroupSubscriptionId`, `policyGroupFilter`,
                   `policyGroupTestOutbounds`, `policyGroupFallbackTag`, `proxyChainProfiles`,
                   `browserDialerMode`, `remoteDNS`
              FROM `profiles`
            """.trimIndent()
        ).use { source ->
            while (source.step()) {
                val profile = source.toLegacyProfile()

                // SQLiteStatement must be reset before it can be executed again after SQLITE_DONE.
                // clearBindings() alone does not reset the native statement state.
                payloadInsert.reset()
                payloadInsert.clearBindings()
                payloadInsert.bindText(1, profile.guid)
                payloadInsert.bindLong(2, PROFILE_PAYLOAD_VERSION.toLong())
                payloadInsert.bindText(3, ProfilePayloadCodec.encode(profile))
                // The identity algorithm now includes unknown protocol ids. Recompute lazily.
                payloadInsert.bindText(4, "")
                payloadInsert.step()
            }
        }
    }

    connection.execSQL("DROP TABLE `profiles`")
    connection.execSQL("ALTER TABLE `profiles_new` RENAME TO `profiles`")
    connection.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_profiles_subscriptionId_groupSortOrder_sortOrder_guid` " +
            "ON `profiles` (`subscriptionId`, `groupSortOrder`, `sortOrder`, `guid`)"
    )
    connection.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_profiles_groupSortOrder_sortOrder_guid` " +
            "ON `profiles` (`groupSortOrder`, `sortOrder`, `guid`)"
    )
    connection.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_profiles_remarks` ON `profiles` (`remarks`)"
    )
    connection.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_profile_payload_dedupeKey` ON `profile_payload` (`dedupeKey`)"
    )
    GROUP_ORDER_TRIGGERS.forEach { sql ->
        connection.execSQL(sql)
    }
}

private fun SQLiteStatement.toLegacyProfile(): ProfileItem = ProfileItem(
    guid = getText(0),
    sortOrder = getLong(1),
    groupSortOrder = getLong(2),
    dedupeKey = getText(3),
    configVersion = getLong(4).toInt(),
    configType = EConfigType.fromInt(getLong(5).toInt()) ?: EConfigType.CUSTOM,
    persistedConfigType = persistedTypeOf(getLong(5).toInt()),
    subscriptionId = getText(6),
    addedTime = getLong(7),
    remarks = getText(8),
    description = nullableText(9),
    server = nullableText(10),
    serverPort = nullableText(11),
    password = nullableText(12),
    method = nullableText(13),
    flow = nullableText(14),
    username = nullableText(15),
    network = nullableText(16),
    headerType = nullableText(17),
    host = nullableText(18),
    path = nullableText(19),
    seed = nullableText(20),
    kcpMtu = nullableInt(21),
    kcpTti = nullableInt(22),
    quicSecurity = nullableText(23),
    quicKey = nullableText(24),
    mode = nullableText(25),
    serviceName = nullableText(26),
    authority = nullableText(27),
    xhttpMode = nullableText(28),
    xhttpExtra = nullableText(29),
    finalMask = nullableText(30),
    security = nullableText(31),
    sni = nullableText(32),
    alpn = nullableText(33),
    fingerPrint = nullableText(34),
    insecure = nullableBoolean(35),
    echConfigList = nullableText(36),
    verifyPeerCertByName = nullableText(37),
    pinnedCA256 = nullableText(38),
    publicKey = nullableText(39),
    shortId = nullableText(40),
    spiderX = nullableText(41),
    mldsa65Verify = nullableText(42),
    secretKey = nullableText(43),
    preSharedKey = nullableText(44),
    localAddress = nullableText(45),
    reserved = nullableText(46),
    mtu = nullableInt(47),
    obfsPassword = nullableText(48),
    portHopping = nullableText(49),
    portHoppingInterval = nullableText(50),
    pinSHA256 = nullableText(51),
    bandwidthDown = nullableText(52),
    bandwidthUp = nullableText(53),
    policyGroupType = nullableText(54),
    policyGroupSubscriptionId = nullableText(55),
    policyGroupFilter = nullableText(56),
    policyGroupTestOutbounds = nullableBoolean(57),
    policyGroupFallbackTag = nullableText(58),
    proxyChainProfiles = nullableText(59),
    browserDialerMode = nullableText(60),
    remoteDNS = nullableText(61),
)

private fun SQLiteStatement.nullableText(index: Int): String? = if (isNull(index)) null else getText(index)

private fun SQLiteStatement.nullableInt(index: Int): Int? = if (isNull(index)) null else getLong(index).toInt()

private fun SQLiteStatement.nullableBoolean(index: Int): Boolean? =
    if (isNull(index)) null else getLong(index) != 0L
