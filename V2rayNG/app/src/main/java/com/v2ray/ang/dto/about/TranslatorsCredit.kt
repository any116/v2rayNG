package com.v2ray.ang.dto.about

data class Contributor(
    val name: String,
    val displayName: String? = null,
    val url: String? = null
)

data class TranslatorsCredit(
    val language: String,
    val contributors: List<Contributor>
)
