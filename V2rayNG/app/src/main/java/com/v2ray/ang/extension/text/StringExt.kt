package com.v2ray.ang.extension.text

internal fun String?.nullIfBlank(): String? = this?.takeIf { it.isNotBlank() }

/**
 * LIKE parameter normalisation: lowercase plus wildcard escaping, matching the LOWER(col) and
 * ESCAPE '\' in the DAO queries.
 *
 * SQLite's built-in LOWER() is ASCII-only. CJK and emoji are unaffected because they have no
 * case; locale-sensitive folding (Turkish dotted I) is not supported and would need @Fts5.
 */
internal fun String.normalizeLike(): String =
    lowercase()
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")
