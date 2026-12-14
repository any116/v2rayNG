package com.v2ray.ang.dto.update

import androidx.compose.runtime.Immutable

@Immutable
data class UpdateInfo(
    val version: String,
    val releaseNotes: String,
    val downloadUrl: String
)
