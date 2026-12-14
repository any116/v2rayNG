package com.v2ray.ang.data

import android.content.Context
import androidx.room3.ColumnTypeConverter
import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.v2ray.ang.data.dao.AssetDao
import com.v2ray.ang.data.dao.ProfileDao
import com.v2ray.ang.data.dao.RoutingDao
import com.v2ray.ang.data.dao.SettingsDao
import com.v2ray.ang.data.dao.SubscriptionDao
import com.v2ray.ang.data.database.GROUP_ORDER_TRIGGERS
import com.v2ray.ang.data.database.MIGRATION_1_2
import com.v2ray.ang.data.database.MIGRATION_2_3
import com.v2ray.ang.data.entities.AssetUrlItem
import com.v2ray.ang.data.entities.ProfileMetadataItem
import com.v2ray.ang.data.entities.ProfilePayloadItem
import com.v2ray.ang.data.entities.ProfileRaw
import com.v2ray.ang.data.entities.RulesetItem
import com.v2ray.ang.data.entities.ServerAffiliationInfo
import com.v2ray.ang.data.entities.SettingsEntry
import com.v2ray.ang.data.entities.SubscriptionItem
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.util.JsonUtil
import kotlinx.coroutines.CoroutineDispatcher

internal fun appDatabaseBuilder(context: Context, name: String, io: CoroutineDispatcher) =
    Room.databaseBuilder<AppDatabase>(context, name)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(io)
        .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
        .addCallback(object : RoomDatabase.Callback() {
            override suspend fun onCreate(connection: SQLiteConnection) = installGroupOrderTriggers(connection)

            override suspend fun onOpen(connection: SQLiteConnection) = installGroupOrderTriggers(connection)
        })

private fun installGroupOrderTriggers(connection: SQLiteConnection) {
    GROUP_ORDER_TRIGGERS.forEach { sql -> connection.execSQL(sql) }
}

object DbConverters {

    @ColumnTypeConverter
    fun configTypeToInt(value: EConfigType): Int = value.value

    @ColumnTypeConverter
    fun intToConfigType(value: Int): EConfigType =
        EConfigType.fromInt(value) ?: EConfigType.CUSTOM

    @ColumnTypeConverter
    fun stringListToJson(value: List<String>?): String? = value?.let(JsonUtil::toJson)

    @ColumnTypeConverter
    fun jsonToStringList(value: String?): List<String>? =
        if (value.isNullOrBlank()) null
        else JsonUtil.fromJsonSafe(value, Array<String>::class.java)?.toList()
}

@Database(
    entities = [
        ProfileMetadataItem::class,
        ProfilePayloadItem::class,
        ServerAffiliationInfo::class,
        ProfileRaw::class,
        SubscriptionItem::class,
        AssetUrlItem::class,
        RulesetItem::class,
        SettingsEntry::class,
    ],
    version = 3,
    exportSchema = true,
)
@ColumnTypeConverters(DbConverters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun profileDao(): ProfileDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun assetDao(): AssetDao
    abstract fun routingDao(): RoutingDao
    abstract fun settingsDao(): SettingsDao

    companion object {
        const val NAME = "v2rayng.db"
    }
}
