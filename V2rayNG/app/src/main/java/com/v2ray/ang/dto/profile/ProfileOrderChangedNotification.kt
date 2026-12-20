package com.v2ray.ang.dto.profile

import java.io.Serializable

/** UI-process notification that one or more subscription groups were reordered after testing. */
data class ProfileOrderChangedNotification(
    val subscriptionIds: List<String>
) : Serializable
