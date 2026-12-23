package com.v2ray.ang.dto.userasset

/** Immutable repository projection consumed by the user-asset screen. */
data class AssetFileData(
    val guid: String,
    val remarks: String,
    val url: String,
    val locked: Boolean,
    val properties: String
) {
    val isLocalFile: Boolean get() = url == URL_LOCAL_FILE

    companion object {
        const val URL_LOCAL_FILE = "file"
    }
}


/** Result of importing a local asset file, without UI-specific strings. */
enum class AssetImportResult { SUCCESS, DUPLICATE, FAILURE }
