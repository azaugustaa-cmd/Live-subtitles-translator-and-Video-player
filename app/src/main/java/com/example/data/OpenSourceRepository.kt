package com.example.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

data class SourceFileEntry(
    val path: String,
    val name: String,
    val category: String,
    val language: String,
    val lines: Int,
    val bytes: Long,
)

data class OpenSourceCatalogSummary(
    val entries: List<SourceFileEntry>,
    val totalLines: Int,
    val totalBytes: Long,
    val categories: List<String>,
)

/**
 * Loads the sanitized open-source codebase bundled into generated assets at build time
 * and exports a shareable MIT-licensed ZIP archive without requiring storage permissions.
 */
object OpenSourceRepository {
    private const val INDEX_ASSET_PATH = "opensource/index.json"
    private const val FILES_ASSET_PREFIX = "opensource/files/"
    private const val EXPORT_SUBDIR = "opensource_export"
    private const val EXPORT_ZIP_NAME = "SubGlass-open-source.zip"

    private val CATEGORY_ORDER = listOf("UI", "Core", "Data", "Overlay", "Resources", "Config", "App", "License")

    suspend fun loadCatalog(context: Context): OpenSourceCatalogSummary = withContext(Dispatchers.IO) {
        val raw = runCatching {
            context.assets.open(INDEX_ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrDefault("[]")

        val array = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val entries = ArrayList<SourceFileEntry>(array.length())
        var totalLines = 0
        var totalBytes = 0L

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val lines = obj.optInt("lines", 0)
            val bytes = obj.optLong("bytes", 0L)
            totalLines += lines
            totalBytes += bytes
            entries.add(
                SourceFileEntry(
                    path = obj.optString("path"),
                    name = obj.optString("name"),
                    category = obj.optString("category", "App"),
                    language = obj.optString("language", "text"),
                    lines = lines,
                    bytes = bytes,
                )
            )
        }

        val presentCategories = entries.map { it.category }.toSet()
        val orderedCategories = buildList {
            add("All")
            CATEGORY_ORDER.forEach { if (it in presentCategories) add(it) }
            presentCategories.sorted().forEach { if (it !in this) add(it) }
        }

        OpenSourceCatalogSummary(
            entries = entries,
            totalLines = totalLines,
            totalBytes = totalBytes,
            categories = orderedCategories,
        )
    }

    suspend fun readSourceFile(context: Context, path: String): String = withContext(Dispatchers.IO) {
        runCatching {
            context.assets.open(FILES_ASSET_PREFIX + path)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        }.getOrElse { "// Unable to read file: $path" }
    }

    suspend fun readLicense(context: Context): String = readSourceFile(context, "LICENSE")

    suspend fun exportSourceZip(
        context: Context,
        entries: List<SourceFileEntry>,
    ): File = withContext(Dispatchers.IO) {
        val exportDir = File(context.cacheDir, EXPORT_SUBDIR).apply { mkdirs() }
        val zipFile = File(exportDir, EXPORT_ZIP_NAME)
        if (zipFile.exists()) zipFile.delete()

        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            entries.forEach { entry ->
                val content = runCatching {
                    context.assets.open(FILES_ASSET_PREFIX + entry.path).use { it.readBytes() }
                }.getOrNull() ?: return@forEach
                zos.putNextEntry(ZipEntry("SubGlass/${entry.path}"))
                zos.write(content)
                zos.closeEntry()
            }

            val readme = buildString {
                appendLine("# SubGlass (Open Source)")
                appendLine()
                appendLine("Real-time AI video & picture subtitle translator for Android (Kotlin + Jetpack Compose + Media3).")
                appendLine()
                appendLine("## License")
                appendLine("Released under the **MIT License**. See `LICENSE` in this archive for full terms.")
                appendLine()
                appendLine("## Security Notice")
                appendLine("Environment-specific configuration files (`google-services.json`, `firebase_applet_config.xml`, `.env`, and signing keystores) are intentionally excluded from this export.")
                appendLine("The app contains no API keys. Gemini and Claude are optional and use a key each user adds in the app.")
            }.toByteArray(Charsets.UTF_8)
            zos.putNextEntry(ZipEntry("SubGlass/README.md"))
            zos.write(readme)
            zos.closeEntry()
        }
        zipFile
    }

    fun shareZipFile(context: Context, zipFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            zipFile,
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "SubGlass Open Source Code (MIT License)")
            putExtra(
                Intent.EXTRA_TEXT,
                "Full sanitized source code for SubGlass, licensed under the MIT License.",
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share SubGlass Source ZIP"))
    }

    fun shareTextFile(context: Context, entry: SourceFileEntry, content: String) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, entry.path)
            putExtra(Intent.EXTRA_TEXT, "// ${entry.path}\n\n$content")
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share ${entry.name}"))
    }

    fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "${bytes} B"
        bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024f)
        else -> String.format("%.2f MB", bytes / (1024f * 1024f))
    }
}
