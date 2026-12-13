package com.v2ray.ang.data.repository.perappproxy

private const val GOOGLE_PACKAGE_PREFIX = "com.google."
private const val GOOGLE_WEBVIEW_PACKAGE = "com.google.android.webview"
private val PackageName = Regex("android|[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+")

private fun packageLines(content: String): Sequence<String> =
    content.trimStart().removePrefix("\uFEFF").lineSequence().map { it.trim() }.filter(String::isNotEmpty)

internal fun parseRecommendedPackages(content: String): Set<String> =
    packageLines(content).filter(PackageName::matches).toSet()

internal fun resolveRecommendedSelection(
    installed: Set<String>,
    recommended: Set<String>,
    bypassMode: Boolean
): Set<String>? {
    if (recommended.isEmpty()) return null
    val proxied = installed.filterTo(mutableSetOf()) {
        it != GOOGLE_WEBVIEW_PACKAGE && (it in recommended || it.startsWith(GOOGLE_PACKAGE_PREFIX))
    }
    if (proxied.isEmpty()) return null
    return if (bypassMode) installed - proxied else proxied
}

internal fun encodeClipboardSelection(selection: PerAppProxySelection): String = buildString {
    append(selection.bypassMode)
    selection.selected.forEach {
        append(System.lineSeparator())
        append(it)
    }
}

internal fun decodeClipboardSelection(
    content: String,
    installed: Set<String>,
    bypassMode: Boolean
): PerAppProxySelection? {
    val lines = packageLines(content).iterator()
    if (!lines.hasNext()) return null
    val first = lines.next()
    val exportedMode = first.toBooleanStrictOrNull()
    val packages = mutableSetOf<String>()
    if (exportedMode == null) {
        if (!PackageName.matches(first)) return null
        packages.add(first)
    }
    for (name in lines) {
        if (!PackageName.matches(name)) return null
        packages.add(name)
    }
    if (exportedMode != null) {
        return if (packages.isEmpty()) null else PerAppProxySelection(packages, exportedMode)
    }
    val matched = installed intersect packages
    if (matched.isEmpty()) return null
    return PerAppProxySelection(if (bypassMode) installed - matched else matched, bypassMode)
}
