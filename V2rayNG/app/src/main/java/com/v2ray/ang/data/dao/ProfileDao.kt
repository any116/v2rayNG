package com.v2ray.ang.data.dao

import androidx.paging.PagingSource
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import androidx.room3.paging.PagingSourceDaoReturnTypeConverter
import com.v2ray.ang.AppConfig
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.data.entities.ProfileMetadataItem
import com.v2ray.ang.data.entities.ProfilePayloadItem
import com.v2ray.ang.data.entities.ProfileRaw
import com.v2ray.ang.data.entities.ServerAffiliationInfo
import com.v2ray.ang.data.entities.SubscriptionItem
import com.v2ray.ang.data.profile.PROFILE_PAYLOAD_VERSION
import com.v2ray.ang.data.profile.ProfileReplacementIdentity
import com.v2ray.ang.data.profile.computeDedupeKey
import com.v2ray.ang.data.profile.mergeOrNull
import com.v2ray.ang.data.profile.toMetadataItem
import com.v2ray.ang.data.profile.toPayloadItem
import com.v2ray.ang.dto.profile.ProfileImportRecord
import com.v2ray.ang.dto.profile.TaskerProfile
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow

// ---- Shared SQL fragments (compile-time constants, legal inside @Query) ----

/**
 * Search predicate on alias `p`. CONTRACT: :query must already be lowercased and LIKE-escaped
 * by String.normalizeLike() before it reaches any DAO method that embeds this fragment.
 * Semantics unchanged from the former inline copies (remarks / description / server).
 */
private const val MATCH_P = """(:query = ''
             OR LOWER(p.remarks)                LIKE '%' || :query || '%' ESCAPE '\'
             OR LOWER(IFNULL(p.description,'')) LIKE '%' || :query || '%' ESCAPE '\'
             OR LOWER(IFNULL(p.server,''))      LIKE '%' || :query || '%' ESCAPE '\')"""

private const val LIST_ORDER = " ORDER BY p.groupSortOrder, p.sortOrder, p.guid "

private const val ROW_BASE_COLUMNS = """
    SELECT p.guid           AS guid,
           p.remarks        AS remarks,
           p.description    AS description,
           p.server         AS server,
           p.serverPort     AS serverPort,
           p.configType     AS configType,
           p.network        AS network,
           p.security       AS security,
           p.insecure       AS insecure,
           p.subscriptionId AS subscriptionId,
           IFNULL(st.testDelayMillis, 0)  AS testDelayMillis,
    """

@Dao
@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)
interface ProfileDao {

    // =====================================================================================
    // Scope splitting.
    //
    // The former single-statement shape `(:subscriptionId = '' OR p.subscriptionId = :id)`
    // cannot drive an index: SQLite only applies the OR optimisation when EVERY disjunct is
    // indexable, and `:subscriptionId = ''` is not a column constraint. A group page therefore
    // walked the global order and filtered row by row — and Room's paging COUNT repeated the
    // scan on every invalidation. Each scoped query now has a group variant that hits
    // Index(subscriptionId, groupSortOrder, sortOrder, guid) (equality on the leading column
    // narrows the range AND satisfies the ORDER BY, so no temp B-tree) and an "All" variant
    // that hits Index(groupSortOrder, sortOrder, guid). The old names stay as dispatching
    // default methods so no caller changes.
    //
    // NOTE: the paging COUNT is still O(rows in scope); it walks index pages now instead of
    // scanning and sorting the whole table. Do not describe it as constant-time.
    // =====================================================================================

    // ---- Paging: the only entry point for the main list ----

    /** subscriptionId = '' means the "All" group. */
    fun pageServers(subscriptionId: String, query: String): PagingSource<Int, ServerRowProjection> =
        if (subscriptionId.isEmpty()) pageAllServers(query) else pageGroupServers(subscriptionId, query)

    /**
     * No subscriptions JOIN: the badge is only rendered in "All"
     * (MainRepository.toRowItem drops subscriptionInitial whenever groupId is non-empty).
     * Besides saving the join, this removes `subscriptions` from the table set Room watches
     * for this PagingSource, so markImported(lastUpdated) during a subscription
     * update no longer invalidates every group page.
     *
     * CAST(NULL AS TEXT), not a bare NULL: a NULL literal has no type affinity, and Room's
     * compile-time column-type resolution then has nothing to bind the String? property to.
     */
    @Query(
        ROW_BASE_COLUMNS + """
           CAST(NULL AS TEXT) AS subscriptionInitial
      FROM profiles AS p
      LEFT JOIN profile_stats AS st ON st.guid = p.guid
     WHERE p.subscriptionId = :subscriptionId
       AND """ + MATCH_P + LIST_ORDER
    )
    fun pageGroupServers(subscriptionId: String, query: String): PagingSource<Int, ServerRowProjection>

    @Query(
        ROW_BASE_COLUMNS + """
           UPPER(SUBSTR(s.remarks, 1, 1)) AS subscriptionInitial
      FROM profiles AS p
      LEFT JOIN subscriptions AS s  ON s.guid = p.subscriptionId
      LEFT JOIN profile_stats AS st ON st.guid = p.guid
     WHERE """ + MATCH_P + LIST_ORDER
    )
    fun pageAllServers(query: String): PagingSource<Int, ServerRowProjection>

    // ---- Counts: drives the group tab badges ----
    // LEFT JOIN rather than a correlated subquery per subscription: the LIKEs must live in ON,
    // not WHERE, or the LEFT JOIN degrades into an INNER JOIN and empty groups disappear.
    //
    // The two branches partition the profiles table (branch 2 excludes every subscriptionId
    // present in `subscriptions`), so sum(counts) == total matching rows. MainRepository
    // derives the "All" badge from that sum, which also removes a real defect: the "All"
    // count and the per-group counts now come from ONE snapshot instead of two Flows that
    // could be momentarily out of step.
    @Query(
        """
        SELECT s.guid AS groupId, COUNT(p.guid) AS count
          FROM subscriptions AS s
          LEFT JOIN profiles AS p
            ON p.subscriptionId = s.guid
           AND """ + MATCH_P + """
         GROUP BY s.guid
        UNION ALL
        SELECT p.subscriptionId AS groupId, COUNT(*) AS count
          FROM profiles AS p
         WHERE p.subscriptionId NOT IN (SELECT guid FROM subscriptions)
           AND """ + MATCH_P + """
         GROUP BY p.subscriptionId
        """
    )
    fun observeCounts(query: String): Flow<List<GroupCount>>

    // ---- Locate: ROW_NUMBER needs SQLite >= 3.25, guaranteed by BundledSQLiteDriver ----
    // Must take :query — pageServers' itemCount is post-filter, so an index computed without
    // the search term jumps to the wrong row while searching.

    suspend fun indexOf(subscriptionId: String, query: String, guid: String): Int? =
        if (subscriptionId.isEmpty()) indexOfInAll(query, guid) else indexOfInGroup(subscriptionId, query, guid)

    @Query(
        """
        SELECT rn - 1 FROM (
            SELECT p.guid AS g,
                   ROW_NUMBER() OVER (
                       ORDER BY p.groupSortOrder, p.sortOrder, p.guid
                   ) AS rn
              FROM profiles AS p
             WHERE p.subscriptionId = :subscriptionId
               AND """ + MATCH_P + """
        ) WHERE g = :guid
        """
    )
    suspend fun indexOfInGroup(subscriptionId: String, query: String, guid: String): Int?

    @Query(
        """
        SELECT rn - 1 FROM (
            SELECT p.guid AS g,
                   ROW_NUMBER() OVER (
                       ORDER BY p.groupSortOrder, p.sortOrder, p.guid
                   ) AS rn
              FROM profiles AS p
             WHERE """ + MATCH_P + """
        ) WHERE g = :guid
        """
    )
    suspend fun indexOfInAll(query: String, guid: String): Int?

    /**
     * Two guids starting at :offset in list order, excluding the dragged row. Drag targets are
     * resolved here rather than from LazyColumn layoutInfo: with placeholders enabled a
     * placeholder row's key is a PagingPlaceholderKey, not the profile guid.
     */
    suspend fun neighboursAt(
        subscriptionId: String,
        query: String,
        excludeGuid: String,
        offset: Int,
    ): List<String> =
        if (subscriptionId.isEmpty()) {
            neighboursInAll(query, excludeGuid, offset)
        } else {
            neighboursInGroup(subscriptionId, query, excludeGuid, offset)
        }

    @Query(
        """
        SELECT p.guid FROM profiles AS p
         WHERE p.subscriptionId = :subscriptionId
           AND p.guid <> :excludeGuid
           AND """ + MATCH_P + LIST_ORDER + """
         LIMIT 2 OFFSET :offset
        """
    )
    suspend fun neighboursInGroup(
        subscriptionId: String,
        query: String,
        excludeGuid: String,
        offset: Int,
    ): List<String>

    /**
     * Currently unreachable: moveProfileToIndex refuses the "All" scope outright, because
     * neighbours there can live in different subscriptions and one sortOrder update cannot
     * express that position. Kept so the neighboursAt dispatcher stays symmetric with the
     * other scoped pairs — do not delete one half of a pair.
     */
    @Query(
        """
        SELECT p.guid FROM profiles AS p
         WHERE p.guid <> :excludeGuid
           AND """ + MATCH_P + LIST_ORDER + """
         LIMIT 2 OFFSET :offset
        """
    )
    suspend fun neighboursInAll(query: String, excludeGuid: String, offset: Int): List<String>

    // ---- Single row / aggregate hydration ----

    @Query("SELECT * FROM profiles WHERE guid = :guid")
    suspend fun findMetadataByGuid(guid: String): ProfileMetadataItem?

    @Query("SELECT * FROM profile_payload WHERE guid = :guid")
    suspend fun findPayloadByGuid(guid: String): ProfilePayloadItem?

    @Transaction
    suspend fun findByGuid(guid: String): ProfileItem? {
        val metadata = findMetadataByGuid(guid) ?: return null
        return metadata.mergeOrNull(findPayloadByGuid(guid)).also { profile ->
            if (profile == null) logDroppedPayload(guid)
        }
    }

    /** Existence probe; avoids materialising ~60 columns just to test for null. */
    @Query("SELECT EXISTS(SELECT 1 FROM profiles WHERE guid = :guid)")
    suspend fun profileExists(guid: String): Boolean

    /**
     * Routing outbound tags, proxy chain nodes and policy-group fallback tags are all resolved
     * by remark. Duplicate remarks are common in subscriptions, so the ORDER BY is not
     * cosmetic: without it the row SQLite happens to return first is unspecified, and the
     * core config would drift between launches.
     *
     * Resolution deliberately follows the global list order (subscription order first, then
     * the in-group order): the first row the user sees wins. NOTE: reordering subscriptions
     * therefore CAN change which node a duplicated remark resolves to. The former
     * `ORDER BY sortOrder, guid` looked more stable, but it pointed at whatever happened to
     * share the lowest in-group index, i.e. at a row the user never sees first.
     */
    @Query(
        """
        SELECT p.* FROM profiles AS p
          JOIN profile_payload AS payload ON payload.guid = p.guid
         WHERE p.remarks = :remarks AND payload.payloadVersion = $PROFILE_PAYLOAD_VERSION
        """ + LIST_ORDER + "LIMIT 1 OFFSET :offset"
    )
    suspend fun remarkCandidate(remarks: String, offset: Int): ProfileMetadataItem?

    @Transaction
    suspend fun findByRemarks(remarks: String): ProfileItem? {
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val metadata = remarkCandidate(remarks, offset++) ?: return null
            val profile = metadata.mergeOrNull(findPayloadByGuid(metadata.guid))
            if (profile != null) return profile
            logDroppedPayload(metadata.guid)
        }
    }

    @Query(
        """
        SELECT remarks FROM profiles
         WHERE configType NOT IN (:excludeTypes) AND TRIM(remarks) <> ''
         GROUP BY remarks
         ORDER BY MIN(groupSortOrder), MIN(sortOrder), remarks
        """
    )
    suspend fun remarks(excludeTypes: List<Int>): List<String>

    /**
     * Data source for FormPagedDropdownField. GROUP BY (not SELECT DISTINCT) because SQLite
     * rejects an ORDER BY term that is absent from a DISTINCT select list, and grouping lets us
     * order by MIN(groupSortOrder), MIN(sortOrder) while still emitting one row per remark for
     * LazyColumn keys. The same two keys are what findByRemarks() resolves with, so the
     * dropdown order and the duplicated-remark resolution agree.
     */
    @Query(
        """
        SELECT p.remarks AS remarks
          FROM profiles AS p
         WHERE p.configType NOT IN (:excludeTypes)
           AND TRIM(p.remarks) <> ''
           AND (:query = '' OR LOWER(p.remarks) LIKE '%' || :query || '%' ESCAPE '\')
         GROUP BY p.remarks
         ORDER BY MIN(p.groupSortOrder), MIN(p.sortOrder), p.remarks
        """
    )
    fun pageRemarks(excludeTypes: List<Int>, query: String): PagingSource<Int, RemarkRow>

    @Query(
        "SELECT guid FROM profiles WHERE subscriptionId = :subscriptionId " +
            "ORDER BY groupSortOrder, sortOrder, guid"
    )
    suspend fun guidsInGroup(subscriptionId: String): List<String>

    /** First row of a group; replaces guidsInGroup(...).firstOrNull() on fallback paths. */
    @Query(
        "SELECT guid FROM profiles WHERE subscriptionId = :subscriptionId " +
            "ORDER BY groupSortOrder, sortOrder, guid LIMIT 1"
    )
    suspend fun firstGuidInGroup(subscriptionId: String): String?

    /** First row in global list order; replaces allGuidsInOrder().firstOrNull() on fallback paths. */
    @Query("SELECT guid FROM profiles ORDER BY groupSortOrder, sortOrder, guid LIMIT 1")
    suspend fun firstGuid(): String?

    @Query(
        "SELECT p.guid FROM profiles AS p JOIN profile_payload AS payload ON payload.guid = p.guid " +
            "WHERE p.subscriptionId = :group AND payload.payloadVersion = $PROFILE_PAYLOAD_VERSION " +
            LIST_ORDER + "LIMIT 1 OFFSET :offset"
    )
    suspend fun groupCandidate(group: String, offset: Int): String?

    @Query(
        "SELECT p.guid FROM profiles AS p JOIN profile_payload AS payload ON payload.guid = p.guid " +
            "WHERE payload.payloadVersion = $PROFILE_PAYLOAD_VERSION " + LIST_ORDER + "LIMIT 1 OFFSET :offset"
    )
    suspend fun globalCandidate(offset: Int): String?

    private suspend fun isReadableProfile(guid: String): Boolean {
        val metadata = findMetadataByGuid(guid) ?: return false
        val profile = metadata.mergeOrNull(findPayloadByGuid(guid)) ?: return false
        if (profile.persistedConfigType != null) return false
        return when (profile.configType) {
            EConfigType.CUSTOM, EConfigType.CUSTOM_OUTBOUND -> JsonUtil.parseString(raw(guid)) != null
            else -> true
        }
    }

    suspend fun firstReadableGuid(group: String? = null): String? {
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val guid = if (group == null) globalCandidate(offset) else groupCandidate(group, offset)
            if (guid == null) return null
            if (guid.isNotBlank() && isReadableProfile(guid)) return guid
            offset++
        }
    }

    /**
     * Profiles of one scope, complex types excluded. Replaces the pre-Room
     * decodeAllServerList() + per-guid decode loop used for POLICYGROUP resolution, which walked
     * the entire table. subscriptionId = '' means "all groups".
     */
    suspend fun profilesOfScope(subscriptionId: String, complexTypes: List<Int>): List<ProfileItem> =
        if (subscriptionId.isEmpty()) profilesOfAll(complexTypes) else profilesOfGroup(subscriptionId, complexTypes)

    @Query(
        """
        SELECT * FROM profiles
         WHERE subscriptionId = :subscriptionId
           AND configType NOT IN (:complexTypes)
         ORDER BY groupSortOrder, sortOrder, guid
        """
    )
    suspend fun profilesOfGroupMetadata(subscriptionId: String, complexTypes: List<Int>): List<ProfileMetadataItem>

    @Query(
        """
        SELECT * FROM profiles
         WHERE configType NOT IN (:complexTypes)
         ORDER BY groupSortOrder, sortOrder, guid
        """
    )
    suspend fun profilesOfAllMetadata(complexTypes: List<Int>): List<ProfileMetadataItem>

    @Transaction
    suspend fun profilesOfGroup(subscriptionId: String, complexTypes: List<Int>): List<ProfileItem> =
        hydrate(profilesOfGroupMetadata(subscriptionId, complexTypes))

    @Transaction
    suspend fun profilesOfAll(complexTypes: List<Int>): List<ProfileItem> =
        hydrate(profilesOfAllMetadata(complexTypes))

    private suspend fun hydrate(rows: List<ProfileMetadataItem>): List<ProfileItem> = buildList(rows.size) {
        for (start in rows.indices step HYDRATION_BATCH) {
            currentCoroutineContext().ensureActive()
            val chunk = rows.subList(start, minOf(start + HYDRATION_BATCH, rows.size))
            val payloads = findPayloads(chunk.map { it.guid }).associateBy { it.guid }
            for (metadata in chunk) {
                val profile = metadata.mergeOrNull(payloads[metadata.guid])
                if (profile == null) logDroppedPayload(metadata.guid) else add(profile)
            }
        }
    }

    private fun logDroppedPayload(guid: String) {
        LogUtil.w(AppConfig.TAG, "Profile $guid dropped: payload missing, unsupported, or unreadable")
    }

    @Query("SELECT * FROM profile_payload WHERE guid IN (:guids)")
    suspend fun findPayloads(guids: List<String>): List<ProfilePayloadItem>

    @Query("SELECT guid FROM profiles ORDER BY groupSortOrder, sortOrder, guid")
    suspend fun allGuidsInOrder(): List<String>

    @Query(
        """
        SELECT p.guid, p.remarks FROM profiles AS p
        INNER JOIN profile_payload AS payload ON payload.guid = p.guid
        WHERE payload.payloadVersion = :payloadVersion
        """ + LIST_ORDER
    )
    suspend fun taskerProfiles(payloadVersion: Int): List<TaskerProfile>

    /** Guids of the currently visible set, in list order. Backs export / batch test / scoped delete. */
    suspend fun guidsInScope(subscriptionId: String, query: String): List<String> =
        if (subscriptionId.isEmpty()) guidsInAllScope(query) else guidsInGroupScope(subscriptionId, query)

    @Query(
        "SELECT p.guid FROM profiles AS p WHERE p.subscriptionId = :subscriptionId AND " +
            MATCH_P + LIST_ORDER
    )
    suspend fun guidsInGroupScope(subscriptionId: String, query: String): List<String>

    @Query("SELECT p.guid FROM profiles AS p WHERE " + MATCH_P + LIST_ORDER)
    suspend fun guidsInAllScope(query: String): List<String>

    @Query("SELECT subscriptionId FROM profiles WHERE guid = :guid")
    suspend fun subscriptionIdOf(guid: String): String?

    @Upsert
    suspend fun upsertMetadata(profile: ProfileMetadataItem)

    @Upsert
    suspend fun upsertMetadataAll(profiles: List<ProfileMetadataItem>)

    @Upsert
    suspend fun upsertPayload(payload: ProfilePayloadItem)

    @Upsert
    suspend fun upsertPayloadAll(payloads: List<ProfilePayloadItem>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertFreshMetadataAll(profiles: List<ProfileMetadataItem>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertFreshPayloadAll(payloads: List<ProfilePayloadItem>)

    /** Inserts import-owned fresh GUIDs without querying payload rows that cannot exist yet. */
    @Transaction
    suspend fun insertFreshAll(profiles: List<ProfileItem>) {
        if (profiles.isEmpty()) return
        check(profiles.all { it.guid.isNotBlank() }) { "Fresh profile GUID must not be blank" }
        check(profiles.map { it.guid }.toSet().size == profiles.size) {
            "Fresh profile GUIDs must be unique within a batch"
        }
        insertFreshMetadataAll(profiles.map(ProfileItem::toMetadataItem))
        insertFreshPayloadAll(
            profiles.map { profile ->
                profile.copy(dedupeKey = "").toPayloadItem()
            }
        )
        profiles.filter {
            it.configType != EConfigType.CUSTOM && it.configType != EConfigType.CUSTOM_OUTBOUND
        }
            .map { it.guid }
            .chunked(SQLITE_VAR_LIMIT)
            .forEach { deleteRawRows(it) }
    }

    @Transaction
    suspend fun saveManualProfile(
        profile: ProfileItem,
        rawContent: String?,
        subscriptions: SubscriptionDao,
        editing: Boolean
    ) {
        require(profile.guid.isNotBlank())
        val existing = findMetadataByGuid(profile.guid)
        check((existing != null) == editing)
        val group = existing?.subscriptionId?.takeIf { it.isNotEmpty() }
            ?: profile.subscriptionId.ifEmpty { AppConfig.DEFAULT_SUBSCRIPTION_ID }
        if (groupSortOrderOf(group) == null) {
            check(group == AppConfig.DEFAULT_SUBSCRIPTION_ID)
            subscriptions.ensureDefaultForced(AppConfig.DEFAULT_SUBSCRIPTION_REMARKS)
        }
        val saved = profile.copy(
            subscriptionId = group,
            sortOrder = existing?.sortOrder ?: (importSortBase(group, true, 1) + ProfileItem.SORT_STEP),
            dedupeKey = ""
        )
        if (rawContent == null) upsert(saved) else upsertWithRaw(saved, rawContent)
        if (selectedGuid().isNullOrEmpty()) check(selectProfile(saved.guid))
    }

    /** Writes one aggregate while avoiding a profiles UPDATE for payload-only edits. */
    @Transaction
    suspend fun upsert(profile: ProfileItem) {
        val metadata = profile.toMetadataItem()
        if (findMetadataByGuid(profile.guid) != metadata) upsertMetadata(metadata)
        val existing = findPayloadByGuid(profile.guid)
        check(existing == null || existing.payloadVersion == PROFILE_PAYLOAD_VERSION) {
            "Cannot rewrite unsupported payload version ${existing?.payloadVersion} for ${profile.guid}"
        }
        upsertPayload(profile.copy(dedupeKey = "").toPayloadItem(existing?.content))
        if (profile.configType != EConfigType.CUSTOM && profile.configType != EConfigType.CUSTOM_OUTBOUND) {
            deleteRaw(profile.guid)
        }
    }

    @Transaction
    suspend fun upsertAll(profiles: List<ProfileItem>) {
        if (profiles.isEmpty()) return
        val existingPayloads = profiles.map { it.guid }
            .chunked(SQLITE_VAR_LIMIT)
            .flatMap { findPayloads(it) }
            .associateBy { it.guid }
        check(existingPayloads.values.all { it.payloadVersion == PROFILE_PAYLOAD_VERSION }) {
            "Cannot rewrite an unsupported profile payload version"
        }
        upsertMetadataAll(profiles.map(ProfileItem::toMetadataItem))
        upsertPayloadAll(
            profiles.map { profile ->
                profile.copy(dedupeKey = "").toPayloadItem(existingPayloads[profile.guid]?.content)
            }
        )
        profiles.filter {
            it.configType != EConfigType.CUSTOM && it.configType != EConfigType.CUSTOM_OUTBOUND
        }
            .map { it.guid }
            .chunked(SQLITE_VAR_LIMIT)
            .forEach { deleteRawRows(it) }
    }

    // ---- SELECTED_SERVER, written inside the same transaction as profile writes/deletes ----

    @Query("SELECT value FROM settings WHERE key = 'SELECTED_SERVER'")
    suspend fun selectedGuid(): String?

    @Query("INSERT OR REPLACE INTO settings(key, value, kind) VALUES ('SELECTED_SERVER', :guid, 's')")
    suspend fun putSelectedGuid(guid: String)

    @Query("DELETE FROM settings WHERE key = 'SELECTED_SERVER'")
    suspend fun clearSelectedGuid()

    suspend fun writeSelectedGuid(guid: String?) {
        if (guid.isNullOrBlank()) clearSelectedGuid() else putSelectedGuid(guid)
    }

    suspend fun selectTaskerProfile(guid: String): Boolean = selectProfile(guid)

    @Transaction
    suspend fun selectProfile(guid: String): Boolean {
        if (guid.isBlank() || !isReadableProfile(guid)) return false
        putSelectedGuid(guid)
        return true
    }

    // ---- Ordering: sparse sortOrder with midpoint insertion ----

    @Query("SELECT IFNULL(MIN(sortOrder), 0) FROM profiles WHERE subscriptionId = :subscriptionId")
    suspend fun minSortOrder(subscriptionId: String): Long

    @Query("SELECT IFNULL(MAX(sortOrder), 0) FROM profiles WHERE subscriptionId = :subscriptionId")
    suspend fun maxSortOrder(subscriptionId: String): Long

    @Query("SELECT guid, sortOrder FROM profiles WHERE guid IN (:guids)")
    suspend fun sortAnchors(guids: List<String>): List<SortAnchor>

    @Query("UPDATE profiles SET sortOrder = :sortOrder WHERE guid = :guid")
    suspend fun setSortOrder(guid: String, sortOrder: Long)

    /**
     * Owning subscription's sortOrder; null for an orphan group. Read with the exact expression
     * GROUP_ORDER_TRIGGERS compare against, so a pre-filled groupSortOrder matches what the
     * trigger would have written (see [replaceGroup]).
     */
    @Query("SELECT sortOrder FROM subscriptions WHERE guid = :subscriptionId")
    suspend fun groupSortOrderOf(subscriptionId: String): Long?

    /**
     * Drag drop. targetIndex is the index AFTER removing the dragged row (reorderable's
     * to.index). Neighbours come from neighboursInGroup, not from the UI.
     *
     * Only valid for a concrete group: in the "All" view neighbours can live in different
     * subscriptions and a single sortOrder update cannot express that position, so the caller
     * must disable reordering there. Guarded rather than silently mis-ordering.
     */
    @Transaction
    suspend fun moveProfileToIndex(
        subscriptionId: String,
        query: String,
        movedGuid: String,
        targetIndex: Int,
    ) {
        if (subscriptionId.isEmpty()) return
        if (subscriptionIdOf(movedGuid) != subscriptionId) return

        val offset = (targetIndex - 1).coerceAtLeast(0)
        val window = neighboursInGroup(subscriptionId, query, movedGuid, offset)
        val prevGuid = if (targetIndex == 0) null else window.getOrNull(0)
        val nextGuid = if (targetIndex == 0) window.getOrNull(0) else window.getOrNull(1)

        val anchors = sortAnchors(listOfNotNull(prevGuid, nextGuid)).associate { it.guid to it.sortOrder }
        val prev = prevGuid?.let { anchors[it] }
        val next = nextGuid?.let { anchors[it] }

        val target = when {
            prev != null && next != null -> {
                if (next - prev < 2L) {
                    renormalize(subscriptionId)
                    return moveProfileToIndex(subscriptionId, query, movedGuid, targetIndex)
                }
                prev + (next - prev) / 2
            }
            prev != null -> prev + ProfileItem.SORT_STEP
            next != null -> next - ProfileItem.SORT_STEP
            else -> ProfileItem.SORT_STEP
        }
        setSortOrder(movedGuid, target)
    }

    /**
     * Renumbers the group into a dense sequence. Read-then-write on purpose: the former single
     * UPDATE ranked the same table while rewriting it, and SQLite gives a correlated subquery no
     * snapshot guarantee — rows updated early were re-read by later ranks, which collapsed
     * originally distinct sortOrders to duplicates and broke the spacing the drag path relies on.
     * The read and every write run inside one transaction, so the order cannot change in between.
     */
    @Transaction
    suspend fun renormalize(subscriptionId: String) {
        guidsInGroup(subscriptionId).forEachIndexed { index, guid ->
            setSortOrder(guid, (index + 1) * ProfileItem.SORT_STEP)
        }
    }

    /**
     * Guids of one group ranked by test delay, failures and untested rows last. Mirrors the
     * ORDER BY of the former single-statement re-sort, so equal delays keep their list order.
     */
    @Query(
        """
        SELECT p.guid FROM profiles AS p
          LEFT JOIN profile_stats AS st ON st.guid = p.guid
         WHERE p.subscriptionId = :subscriptionId
         ORDER BY CASE WHEN IFNULL(st.testDelayMillis, 0) <= 0
                       THEN 9223372036854775807
                       ELSE st.testDelayMillis END,
                  p.groupSortOrder, p.sortOrder, p.guid
        """
    )
    suspend fun guidsByDelay(subscriptionId: String): List<String>

    /**
     * Re-sorts the group by test delay. Two-phase for the same reason as [renormalize]: the
     * rank must be computed against the pre-update order, never against rows this method is
     * already rewriting.
     */
    @Transaction
    suspend fun sortByDelay(subscriptionId: String) {
        guidsByDelay(subscriptionId).forEachIndexed { index, guid ->
            setSortOrder(guid, (index + 1) * ProfileItem.SORT_STEP)
        }
    }

    // ---- Deletion: all profile companion tables together ----

    @Query("DELETE FROM profiles      WHERE guid IN (:guids)")
    suspend fun deleteProfileRows(guids: List<String>)

    @Query("DELETE FROM profile_payload WHERE guid IN (:guids)")
    suspend fun deletePayloadRows(guids: List<String>)

    @Query("DELETE FROM profile_stats WHERE guid IN (:guids)")
    suspend fun deleteStatRows(guids: List<String>)

    @Query("DELETE FROM profile_raw   WHERE guid IN (:guids)")
    suspend fun deleteRawRows(guids: List<String>)

    /**
     * The only profile deletion exit. Also repairs the long-standing "selection dangles after
     * deleting the selected profile" bug, inside the same transaction. Only the first fallback
     * guid is read (LIMIT 1), not the whole group.
     */
    @Transaction
    suspend fun deleteProfiles(guids: List<String>): Int {
        if (guids.isEmpty()) return 0
        val selected = selectedGuid()
        val group = if (selected != null && selected in guids) subscriptionIdOf(selected) else null

        guids.chunked(SQLITE_VAR_LIMIT).forEach {
            deleteProfileRows(it)
            deletePayloadRows(it)
            deleteStatRows(it)
            deleteRawRows(it)
        }

        if (group != null) {
            writeSelectedGuid(firstReadableGuid(group) ?: firstReadableGuid())
        }
        return guids.size
    }

    @Query("SELECT COUNT(*) FROM profiles")
    suspend fun count(): Int

    @Query("DELETE FROM profiles")
    suspend fun clearProfiles()

    @Query("DELETE FROM profile_payload")
    suspend fun clearPayloads()

    @Query("DELETE FROM profile_stats")
    suspend fun clearStats()

    @Query("DELETE FROM profile_raw")
    suspend fun clearRaw()

    @Transaction
    suspend fun deleteAll(): Int {
        val removed = count()
        clearProfiles()
        clearPayloads()
        clearStats()
        clearRaw()
        writeSelectedGuid(null)
        return removed
    }

    // ---- Cleanup: invalid / duplicate ----
    // Both carry :query so "only act on currently visible rows" keeps the pre-Room semantics.

    /**
     * Automatic post-test cleanup must not turn a transient network failure into a new selection.
     * Read the selection and failures inside the deletion transaction, not from a process snapshot.
     * Explicit user deletions still use deleteProfiles() and retain their existing fallback policy.
     */
    @Transaction
    suspend fun deleteInvalidProfilesExceptSelected(subscriptionId: String): Int {
        val selected = selectedGuid()
        val targets = invalidGuids(subscriptionId, "").filter { it != selected }
        return deleteProfiles(targets)
    }

    suspend fun invalidGuids(subscriptionId: String, query: String): List<String> =
        if (subscriptionId.isEmpty()) invalidGuidsInAll(query) else invalidGuidsInGroup(subscriptionId, query)

    @Query(
        """
        SELECT p.guid FROM profiles AS p
          JOIN profile_stats AS st ON st.guid = p.guid
         WHERE st.testDelayMillis < 0
           AND p.subscriptionId = :subscriptionId
           AND """ + MATCH_P
    )
    suspend fun invalidGuidsInGroup(subscriptionId: String, query: String): List<String>

    @Query(
        """
        SELECT p.guid FROM profiles AS p
          JOIN profile_stats AS st ON st.guid = p.guid
         WHERE st.testDelayMillis < 0
           AND """ + MATCH_P
    )
    suspend fun invalidGuidsInAll(query: String): List<String>

    /**
     * Duplicates: per dedupeKey keep the lowest (sortOrder, guid) inside the SAME visible set —
     * otherwise a keeper in another group or filtered out by the search term would cause every
     * visible copy to be deleted. One window pass instead of the former correlated subquery
     * per row; the keeper rule is identical to the former `ORDER BY q.sortOrder, q.guid LIMIT 1`.
     */
    suspend fun duplicateGuids(
        subscriptionId: String,
        query: String,
        complexTypes: List<Int>,
    ): List<String> =
        if (subscriptionId.isEmpty()) {
            duplicateGuidsInAll(query, complexTypes)
        } else {
            duplicateGuidsInGroup(subscriptionId, query, complexTypes)
        }

    @Query(
        """
        SELECT guid FROM (
            SELECT p.guid AS guid,
                   ROW_NUMBER() OVER (
                       PARTITION BY payload.dedupeKey
                       ORDER BY p.sortOrder, p.guid
                   ) AS rn
              FROM profiles AS p
              JOIN profile_payload AS payload ON payload.guid = p.guid
             WHERE p.configType NOT IN (:complexTypes)
               AND payload.dedupeKey <> ''
               AND payload.payloadVersion = $PROFILE_PAYLOAD_VERSION
               AND p.subscriptionId = :subscriptionId
               AND """ + MATCH_P + """
        ) WHERE rn > 1
        """
    )
    suspend fun duplicateGuidsInGroup(
        subscriptionId: String,
        query: String,
        complexTypes: List<Int>,
    ): List<String>

    @Query(
        """
        SELECT guid FROM (
            SELECT p.guid AS guid,
                   ROW_NUMBER() OVER (
                       PARTITION BY payload.dedupeKey
                       ORDER BY p.sortOrder, p.guid
                   ) AS rn
              FROM profiles AS p
              JOIN profile_payload AS payload ON payload.guid = p.guid
             WHERE p.configType NOT IN (:complexTypes)
               AND payload.dedupeKey <> ''
               AND payload.payloadVersion = $PROFILE_PAYLOAD_VERSION
               AND """ + MATCH_P + """
        ) WHERE rn > 1
        """
    )
    suspend fun duplicateGuidsInAll(query: String, complexTypes: List<Int>): List<String>

    // ---- dedupeKey lazy backfill ----

    @Query(
        """
        SELECT p.* FROM profile_payload AS payload
        JOIN profiles AS p ON p.guid = payload.guid
        WHERE payload.dedupeKey = '' AND payload.payloadVersion = $PROFILE_PAYLOAD_VERSION
          AND payload.guid > :after AND p.subscriptionId = :subscriptionId
        ORDER BY payload.guid LIMIT :limit
        """
    )
    suspend fun profilesMissingDedupeKeyInGroup(
        subscriptionId: String,
        after: String,
        limit: Int
    ): List<ProfileMetadataItem>

    @Query(
        """
        SELECT p.* FROM profile_payload AS payload
        JOIN profiles AS p ON p.guid = payload.guid
        WHERE payload.dedupeKey = '' AND payload.payloadVersion = $PROFILE_PAYLOAD_VERSION
          AND payload.guid > :after
        ORDER BY payload.guid LIMIT :limit
        """
    )
    suspend fun profilesMissingDedupeKeyInAll(after: String, limit: Int): List<ProfileMetadataItem>

    @Query("UPDATE profile_payload SET dedupeKey = :key WHERE guid = :guid")
    suspend fun setDedupeKey(guid: String, key: String)

    @Query("UPDATE profile_payload SET dedupeKey = ''")
    suspend fun clearAllDedupeKeys()

    /**
     * One transaction per batch so the write lock is never held for thousands of digests. The
     * digest stays INSIDE the transaction on purpose: computing it outside would let a
     * concurrent edit slip in between read and write and persist a stale key.
     */
    @Transaction
    suspend fun backfillDedupeKeyBatch(subscriptionId: String, after: String, limit: Int): DedupeProgress {
        require(limit > 0)
        val rows = if (subscriptionId.isEmpty()) {
            profilesMissingDedupeKeyInAll(after, limit)
        } else {
            profilesMissingDedupeKeyInGroup(subscriptionId, after, limit)
        }
        val profiles = hydrate(rows)
        profiles.forEach {
            currentCoroutineContext().ensureActive()
            val key = it.computeDedupeKey()
            check(key.isNotEmpty()) { "Computed empty dedupe key for ${it.guid}" }
            setDedupeKey(it.guid, key)
        }
        return DedupeProgress(profiles.size, if (rows.size == limit) rows.last().guid else null)
    }

    suspend fun backfillDedupeKeys(subscriptionId: String, batch: Int = DEDUPE_BATCH): Int {
        require(batch > 0)
        var total = 0
        var after = ""
        while (true) {
            currentCoroutineContext().ensureActive()
            val progress = backfillDedupeKeyBatch(subscriptionId, after, batch)
            total += progress.written
            after = progress.nextGuid ?: return total
        }
    }

    // ---- Test results ----

    @Upsert
    suspend fun upsertStats(stats: List<ServerAffiliationInfo>)

    @Query("SELECT * FROM profile_stats WHERE guid = :guid")
    suspend fun stats(guid: String): ServerAffiliationInfo?

    @Query("UPDATE profile_stats SET testDelayMillis = 0 WHERE guid IN (:guids)")
    suspend fun clearDelays(guids: List<String>)

    // ---- Raw JSON config (CUSTOM / CUSTOM_OUTBOUND) ----

    @Query("SELECT content FROM profile_raw WHERE guid = :guid")
    suspend fun raw(guid: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRaw(raw: ProfileRaw)

    @Query("DELETE FROM profile_raw WHERE guid = :guid")
    suspend fun deleteRaw(guid: String)

    /** Batch variant: one prepared statement reused for the whole list. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRaws(raws: List<ProfileRaw>)

    @Transaction
    suspend fun upsertWithRaw(profile: ProfileItem, rawContent: String) {
        upsert(profile)
        putRaw(ProfileRaw(profile.guid, rawContent))
    }

    // ---- Orphan cleanup (replaces OrphanProfileCleaner / StoredProfileReference) ----

    @Query(
        """
        SELECT p.guid FROM profiles AS p
        WHERE NOT EXISTS (SELECT 1 FROM profile_payload AS payload WHERE payload.guid = p.guid)
        """
    )
    suspend fun orphanMetadataGuids(): List<String>

    @Query("DELETE FROM profile_stats WHERE guid NOT IN (SELECT guid FROM profiles)")
    suspend fun deleteOrphanStats(): Int

    @Query("DELETE FROM profile_raw WHERE guid NOT IN (SELECT guid FROM profiles)")
    suspend fun deleteOrphanRaws(): Int

    @Query("DELETE FROM profile_payload WHERE guid NOT IN (SELECT guid FROM profiles)")
    suspend fun deleteOrphanPayloads(): Int

    @Transaction
    suspend fun cleanupOrphans(): Int {
        // Metadata-only rows are real profile rows, so route them through deleteProfiles() to
        // remove companion data and repair SELECTED_SERVER in the same transaction.
        val removedMetadata = deleteProfiles(orphanMetadataGuids())
        return removedMetadata + deleteOrphanStats() + deleteOrphanRaws() + deleteOrphanPayloads()
    }

    /**
     * Reserves one sparse range before the group for the entire import, not one range per batch
     * (which would reverse batch order). Callers hold the import transaction while reserving and
     * writing. Existing rows need no updates unless their minimum would underflow a Long.
     */
    private suspend fun importSortBase(subscriptionId: String, append: Boolean, profileCount: Int): Long {
        if (!append || profileCount == 0) return 0L
        val span = (profileCount.toLong() + 1L) * ProfileItem.SORT_STEP
        var minimum = minSortOrder(subscriptionId)
        if (minimum < Long.MIN_VALUE + span) {
            renormalize(subscriptionId)
            minimum = minSortOrder(subscriptionId)
        }
        return minimum - span
    }

    /**
     * Batch import (subscription update / paste import). Replaces saveServerProfiles +
     * ProfileReplacement + OrphanProfileCleaner.
     *
     * When append is true, old rows are retained and incoming rows go to the head of the group
     * in source order, matching manual profile creation. When false the group's old rows are
     * dropped first. If the selected profile is among them and the incoming set carries an
     * identical configuration, the selection is
     * repointed inside the same transaction and that guid is returned so the repository can
     * poke its snapshot. Replacement matching compares duplicateIdentity() objects directly;
     * CUSTOM/CUSTOM_OUTBOUND also compare normalized raw JSON, since address/port metadata alone
     * cannot distinguish credentials, transports or routing. The old raw is read before deletion.
     *
     * groupSortOrder is pre-filled with the owning subscription's sortOrder, read in this same
     * transaction via [groupSortOrderOf] — the exact expression GROUP_ORDER_TRIGGERS compare
     * against. This is a DELIBERATE, DOCUMENTED exception to "never write groupSortOrder by
     * hand" (repository-rules.md section 3, amended): every row here takes the INSERT path of
     * @Upsert (append = false deletes the group first, append = true carries fresh UUIDs), and
     * without the hint the AFTER INSERT trigger fired one extra single-row UPDATE per imported
     * row — measurable on five-thousand-node subscription refreshes.
     *
     * GROUP_ORDER_TRIGGERS remain the source of truth: their WHEN clause only skips the
     * corrective UPDATE when the value already matches, so a wrong hint is still repaired. Do
     * NOT remove that corrective UPDATE on the assumption that this hint is authoritative.
     * Covered by ProfileDaoQueryTest (existing subscription / orphan group / later reorder).
     */
    @Transaction
    suspend fun replaceGroup(
        subscriptionId: String,
        profiles: List<ProfileItem>,
        raws: List<ProfileRaw>,
        append: Boolean,
    ): String? {
        var replacement: String? = null
        val selected = selectedGuid()

        if (!append) {
            if (selected != null && subscriptionIdOf(selected) == subscriptionId) {
                val identity = findByGuid(selected)?.let { ProfileReplacementIdentity(it, raw(selected)) }
                val rawByGuid = raws.associate { it.guid to it.content }
                replacement = profiles.firstOrNull { identity?.matches(it, rawByGuid[it.guid]) == true }?.guid
            }
            deleteGroupRows(subscriptionId)
        }

        val base = importSortBase(subscriptionId, append, profiles.size)
        val groupOrder = groupSortOrderOf(subscriptionId) ?: Long.MAX_VALUE
        upsertAll(
            profiles.mapIndexed { index, profile ->
                profile.copy(
                    subscriptionId = subscriptionId,
                    sortOrder = base + (index + 1) * ProfileItem.SORT_STEP,
                    groupSortOrder = groupOrder,
                    dedupeKey = "",
                )
            }
        )
        if (raws.isNotEmpty()) putRaws(raws)

        if (replacement != null && isReadableProfile(replacement)) {
            writeSelectedGuid(replacement)
        } else if (selected != null && !profileExists(selected)) {
            writeSelectedGuid(firstReadableGuid(subscriptionId) ?: firstReadableGuid())
        }
        return replacement
    }

    @Query("DELETE FROM profile_stats WHERE guid IN (SELECT guid FROM profiles WHERE subscriptionId = :subscriptionId)")
    suspend fun deleteGroupStats(subscriptionId: String)

    @Query("DELETE FROM profile_raw WHERE guid IN (SELECT guid FROM profiles WHERE subscriptionId = :subscriptionId)")
    suspend fun deleteGroupRaws(subscriptionId: String)

    @Query("DELETE FROM profile_payload WHERE guid IN (SELECT guid FROM profiles WHERE subscriptionId = :subscriptionId)")
    suspend fun deleteGroupPayloads(subscriptionId: String)

    @Query("DELETE FROM profiles WHERE subscriptionId = :subscriptionId")
    suspend fun deleteGroupProfiles(subscriptionId: String)

    @Transaction
    suspend fun deleteGroupRows(subscriptionId: String) {
        deleteGroupStats(subscriptionId)
        deleteGroupRaws(subscriptionId)
        deleteGroupPayloads(subscriptionId)
        deleteGroupProfiles(subscriptionId)
    }

    /**
     * Replays validated staging files in bounded batches. All deletes/inserts/selection repair
     * share one transaction, so a later read/write failure or cancellation restores the old group.
     * Empty input never deletes existing profiles. Only the selected old profile is materialized.
     * A subscription removed while parsing is not recreated as an orphan profile group.
     * The sequence adapter preserves the synchronous test and legacy callers; production imports
     * use [importGroupBatchesPrefetched] to decode a bounded number of batches ahead of the write.
     *
     * @param append Retain existing rows and prepend the import; false replaces the group.
     * @param profileCount Exact staged row count, used to reserve a head range without buffering
     * all profiles or traversing a single-use sequence twice. A count mismatch rolls back the import.
     */
    @Transaction
    suspend fun importGroupBatches(
        subscriptionId: String,
        batches: Sequence<List<ProfileImportRecord>>,
        append: Boolean,
        profileCount: Int
    ): Int {
        val iterator = batches.iterator()
        return importGroupBatchesInternal(subscriptionId, append, profileCount) {
            var nextBatch: List<ProfileImportRecord>? = null
            while (iterator.hasNext() && nextBatch == null) {
                val batch = iterator.next()
                if (batch.isNotEmpty()) nextBatch = batch
            }
            nextBatch
        }
    }

    @Query("SELECT * FROM subscriptions WHERE guid = :id")
    suspend fun importTarget(id: String): SubscriptionItem?

    @Query("UPDATE subscriptions SET lastUpdated = :time WHERE guid = :id")
    suspend fun markImported(id: String, time: Long): Int

    @Transaction
    suspend fun importGroupBatchesPrefetched(
        subscriptionId: String,
        batches: ReceiveChannel<List<ProfileImportRecord>>,
        append: Boolean,
        profileCount: Int,
        expected: SubscriptionItem? = null
    ): Int {
        if (expected != null) {
            require(!append && expected.guid == subscriptionId)
            val current = importTarget(subscriptionId) ?: return 0
            if (!current.enabled || current.copy(sortOrder = expected.sortOrder) != expected) return 0
        }
        val count = importGroupBatchesInternal(subscriptionId, append, profileCount) {
            val result = batches.receiveCatching()
            result.exceptionOrNull()?.let { throw it }
            result.getOrNull()
        }
        if (count > 0 && expected != null) {
            val timestamp = maxOf(System.currentTimeMillis(), expected.lastUpdated + 1L)
            check(markImported(subscriptionId, timestamp) == 1)
        }
        return count
    }

    private suspend fun importGroupBatchesInternal(
        subscriptionId: String,
        append: Boolean,
        profileCount: Int,
        nextBatch: suspend () -> List<ProfileImportRecord>?
    ): Int {
        require(profileCount >= 0) { "Staged profile count must not be negative" }
        var batch = nextBatch()
        while (batch != null && batch.isEmpty()) batch = nextBatch()
        if (batch == null) {
            check(profileCount == 0) { "Staged profile count does not match imported rows" }
            return 0
        }
        val groupOrder = groupSortOrderOf(subscriptionId) ?: return 0
        val selected = selectedGuid()
        val selectedProfile = if (!append && selected != null) findByGuid(selected) else null
        val identity = selectedProfile?.takeIf { it.subscriptionId == subscriptionId }
            ?.let { ProfileReplacementIdentity(it, raw(it.guid)) }
        var replacement: String? = null
        val base = importSortBase(subscriptionId, append, profileCount)
        if (!append) deleteGroupRows(subscriptionId)
        var count = 0
        while (batch != null) {
            currentCoroutineContext().ensureActive()
            check(batch.size <= profileCount - count) { "Staged profile count does not match imported rows" }
            val profiles = ArrayList<ProfileItem>(batch.size)
            val raws = ArrayList<ProfileRaw>()
            for (entry in batch) {
                // Parsers may allocate a guid for their in-memory model, but the persistence
                // boundary owns identity so every imported row is fresh and unique.
                val profile = entry.profile.copy(
                    guid = Utils.getUuid(),
                    subscriptionId = subscriptionId,
                    sortOrder = base + (++count).toLong() * ProfileItem.SORT_STEP,
                    groupSortOrder = groupOrder,
                    dedupeKey = ""
                )
                if (replacement == null && identity?.matches(profile, entry.rawConfig) == true) {
                    replacement = profile.guid
                }
                profiles.add(profile)
                entry.rawConfig?.let { raws.add(ProfileRaw(profile.guid, it)) }
            }
            insertFreshAll(profiles)
            if (raws.isNotEmpty()) putRaws(raws)
            batch = nextBatch()
            while (batch != null && batch.isEmpty()) batch = nextBatch()
        }
        check(count == profileCount) { "Staged profile count does not match imported rows" }
        if (replacement != null && isReadableProfile(replacement)) {
            writeSelectedGuid(replacement)
        } else if (selected != null && !profileExists(selected)) {
            writeSelectedGuid(firstReadableGuid(subscriptionId) ?: firstReadableGuid())
        }
        return count
    }

    companion object {
        /** SQLITE_MAX_VARIABLE_NUMBER defaults to 999; leave headroom. */
        const val SQLITE_VAR_LIMIT = 900
        private const val HYDRATION_BATCH = 128
        const val DEDUPE_BATCH = 300
    }
}
