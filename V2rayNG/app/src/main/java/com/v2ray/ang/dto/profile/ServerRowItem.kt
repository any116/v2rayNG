package com.v2ray.ang.dto.profile

import androidx.compose.runtime.Immutable
import com.v2ray.ang.enums.profile.EConfigType

@Immutable
data class ServerRowItem(
    val guid: String,
    val remarks: String,
    val statistics: String,
    val typeDescription: String,
    val subscriptionBadge: String,
    val configType: EConfigType,
    val testDelayMillis: Long = 0L,
    /** SQL filter of this PagingData generation; requested text can already be ahead of these rows. */
    val pagingQuery: String = ""
)
