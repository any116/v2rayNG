package com.v2ray.ang.data.profile

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.v2ray.ang.data.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.JsonUtil
import java.security.MessageDigest

/** Single generation point for ProfileItem.dedupeKey. Unknown protocol ids are part of identity. */
fun ProfileItem.computeDedupeKey(): String {
    val identity = duplicateIdentity()
    val jsonObject = JsonUtil.parseString(JsonUtil.toJson(identity))
        ?: error("Failed to encode duplicate identity")
    identity.persistedConfigType?.let { jsonObject.add("persistedConfigType", JsonPrimitive(it)) }
    return MessageDigest.getInstance("SHA-256")
        .digest(jsonObject.toString().toByteArray())
        .joinToString("") { "%02x".format(it) }
}

/**
 * Matches a selected profile across subscription replacement. CUSTOM metadata only contains an
 * address and port, so its raw document must also match before adopting a replacement guid.
 * Parse the old document once; streaming imports only parse metadata-matching candidates.
 */
internal class ProfileReplacementIdentity(profile: ProfileItem, rawConfig: String?) {
    private val identity = profile.duplicateIdentity()
    private val requiresRaw = profile.configType == EConfigType.CUSTOM ||
        profile.configType == EConfigType.CUSTOM_OUTBOUND
    private val rawIdentity = if (requiresRaw) normalizeRaw(rawConfig) else null

    fun matches(profile: ProfileItem, rawConfig: String?): Boolean {
        if (profile.duplicateIdentity() != identity) return false
        if (!requiresRaw) return true
        return rawIdentity != null && rawIdentity == normalizeRaw(rawConfig)
    }

    private fun normalizeRaw(raw: String?): JsonObject? = JsonUtil.parseString(raw)?.apply {
        // Only top-level display labels are ignorable. Nested tags can affect routing and chains.
        if (identity.configType == EConfigType.CUSTOM) remove("remarks") else remove("tag")
    }
}
