package com.v2ray.ang.dto.subscription

import com.v2ray.ang.data.entities.SubscriptionItem

data class SubEditData(
    val item: SubscriptionItem?,
    val confirmRemove: Boolean
)
