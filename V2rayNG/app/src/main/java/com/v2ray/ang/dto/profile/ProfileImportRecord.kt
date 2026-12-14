package com.v2ray.ang.dto.profile

import com.v2ray.ang.data.entities.ProfileItem

/** A single staged import entry; raw JSON content stays with its profile during batched replay. */
data class ProfileImportRecord(val profile: ProfileItem, val rawConfig: String? = null)
