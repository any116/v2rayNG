package com.v2ray.ang.data.repository.logcat

import java.io.File
import java.io.IOException

internal const val LOGCAT_EXPORT_RETENTION_MS = 24 * 60 * 60 * 1000L
internal const val LOGCAT_MAX_EXPORTS = 3
private const val EXPORT_PREFIX = "v2rayNG_logcat_"

internal class LogcatExports(cacheDir: File) {
    private val directory = File(cacheDir, "shared_logs")

    fun write(lines: List<String>, now: Long): File {
        prune(now)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create log export directory")
        val file = File.createTempFile(EXPORT_PREFIX, ".txt", directory)
        try {
            file.bufferedWriter(Charsets.UTF_8).use { writer ->
                lines.forEach { writer.append(it).append('\n') }
            }
            file.setLastModified(now)
            prune(now, keep = file)
            return file
        } catch (e: Exception) {
            deleteBestEffort(file)
            throw e
        }
    }

    fun prune(now: Long, keep: File? = null) {
        val _ = runCatching {
            val (expired, retained) = ownedFiles()
                .sortedByDescending { it.lastModified() }
                .partition { file -> file != keep && now - file.lastModified() >= LOGCAT_EXPORT_RETENTION_MS }
            expired.forEach(::deleteBestEffort)
            retained.filter { it != keep }
                .drop(LOGCAT_MAX_EXPORTS - if (keep == null) 0 else 1)
                .forEach(::deleteBestEffort)
        }
    }

    fun clear() {
        ownedFiles().forEach(::deleteBestEffort)
    }

    private fun deleteBestEffort(file: File) {
        val _ = runCatching { file.delete() }
    }

    private fun ownedFiles(): List<File> = runCatching {
        directory.listFiles()?.filter { file ->
            file.isFile && file.name.startsWith(EXPORT_PREFIX) && file.name.endsWith(".txt")
        }.orEmpty()
    }.getOrDefault(emptyList())
}
