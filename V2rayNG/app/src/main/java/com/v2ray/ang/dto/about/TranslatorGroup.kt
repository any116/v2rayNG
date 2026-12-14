package com.v2ray.ang.dto.about

/**
 * One contributor line, already resolved for display.
 */
data class TranslatorRow(
    val id: String,
    val displayName: String,
    val url: String?
)

/** One language block of the translators page. */
data class TranslatorGroup(
    val language: String,
    val members: List<TranslatorRow>
)
