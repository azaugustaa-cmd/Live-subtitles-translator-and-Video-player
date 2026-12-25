package com.example.core

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import kotlin.math.max

/**
 * Resolves imported media URIs across all video and picture formats (including containers/extensions
 * that file managers label as application/octet-stream) without requiring storage permissions.
 */
object MediaImportHelper {
    private const val TAG = "MediaImportHelper"
    private const val MAX_IMAGE_EDGE_PX = 1080

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mkv", "webm", "avi", "mov", "flv", "f4v", "wmv", "asf",
        "3gp", "3g2", "ts", "m2ts", "mts", "ogv", "ogg", "mpg", "mpeg", "mpe",
        "vob", "divx", "xvid", "rm", "rmvb", "mxf", "m3u8", "mpd", "dv", "wtv",
    )

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "jpe", "png", "webp", "gif", "bmp", "dib",
        "heic", "heif", "avif", "tif", "tiff", "ico", "jxl", "svg", "dng", "cr2", "nef", "arw",
    )

    /**
     * Requests persistable read access when supported by the document provider so imported media
     * stays readable across orientation changes and backgrounding.
     */
    fun tryPersistReadPermission(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    /**
     * Looks up the real user-visible filename from OpenableColumns, falling back to URI path.
     */
    fun resolveDisplayName(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()
        return queried?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast("/")?.takeIf { it.isNotBlank() }
            ?: "Imported media"
    }

    /**
     * Determines whether an imported URI is a video or an image across MIME types, extensions,
     * and a lightweight image-bounds probe fallback for untyped files.
     */
    fun resolveMediaType(context: Context, uri: Uri, displayName: String): ImportedMediaType {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty().lowercase()
        when {
            mime.startsWith("image/") -> return ImportedMediaType.IMAGE
            mime.startsWith("video/") -> return ImportedMediaType.VIDEO
            mime == "application/x-mpegurl" ||
                mime == "application/vnd.apple.mpegurl" ||
                mime == "application/dash+xml" -> return ImportedMediaType.VIDEO
        }

        val ext = displayName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        if (ext in IMAGE_EXTENSIONS) return ImportedMediaType.IMAGE
        if (ext in VIDEO_EXTENSIONS) return ImportedMediaType.VIDEO

        // Probe image bounds for ambiguous or extensionless files (zero pixel memory allocation).
        val isDecodableImage = runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
            opts.outWidth > 0 && opts.outHeight > 0
        }.getOrDefault(false)

        return if (isDecodableImage) ImportedMediaType.IMAGE else ImportedMediaType.VIDEO
    }

    /**
     * Decodes any supported picture format (JPG, PNG, WebP, HEIC/HEIF, AVIF, GIF, BMP, TIFF, etc.)
     * into a downscaled software ARGB_8888 Bitmap suitable for display fallback and text recognition.
     */
    fun decodeImageBitmap(context: Context, uri: Uri, maxEdgePx: Int = MAX_IMAGE_EDGE_PX): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    // Use software allocator so text recognition can read pixels directly.
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val longest = max(info.size.width, info.size.height)
                    if (longest > maxEdgePx) {
                        val sample = (longest.toFloat() / maxEdgePx.toFloat()).toInt().coerceAtLeast(1)
                        decoder.setTargetSampleSize(sample)
                    }
                }
            }.onFailure { err ->
                Log.w(TAG, "ImageDecoder failed for $uri, falling back to BitmapFactory", err)
            }.getOrNull()
            if (decoded != null) {
                return downscaleIfNeeded(decoded, maxEdgePx)
            }
        }

        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            val longest = max(bounds.outWidth, bounds.outHeight)
            while (longest / sampleSize > maxEdgePx * 2) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return null
            downscaleIfNeeded(raw, maxEdgePx)
        }.onFailure { err ->
            Log.e(TAG, "BitmapFactory failed decoding image $uri", err)
        }.getOrNull()
    }

    private fun downscaleIfNeeded(bitmap: Bitmap, maxEdgePx: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxEdgePx) return bitmap
        val scale = maxEdgePx.toFloat() / longest.toFloat()
        val targetW = max(1, (bitmap.width * scale).toInt())
        val targetH = max(1, (bitmap.height * scale).toInt())
        val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        if (scaled != bitmap) {
            bitmap.recycle()
        }
        return scaled
    }
}
