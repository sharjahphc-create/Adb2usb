package com.example.usb

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException
import java.io.InputStream

data class SelectedApkFile(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
)

/**
 * Resolves metadata and opens streams for APKs selected through Android's Storage Access Framework.
 */
object ApkDocumentHelper {

    @Throws(IOException::class)
    fun inspect(contentResolver: ContentResolver, uri: Uri): SelectedApkFile {
        var displayName: String? = null
        var sizeBytes: Long = -1L

        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    displayName = cursor.getString(nameIndex)
                }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    sizeBytes = cursor.getLong(sizeIndex)
                }
            }
        }

        if (sizeBytes <= 0L) {
            sizeBytes = contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length
            } ?: -1L
        }

        if (sizeBytes <= 0L) {
            // Fallback: count bytes once so `cmd package install -S <size>` always gets an exact size
            sizeBytes = contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                }
                total
            } ?: -1L
        }

        if (sizeBytes <= 0L) {
            throw IOException("Selected file is empty or unreadable.")
        }

        val resolvedName = displayName?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "selected.apk"

        return SelectedApkFile(
            uri = uri,
            displayName = resolvedName,
            sizeBytes = sizeBytes,
        )
    }

    @Throws(IOException::class)
    fun openInputStream(contentResolver: ContentResolver, uri: Uri): InputStream {
        return contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open APK file for reading.")
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(java.util.Locale.US, "%.2f MB", mb)
        val gb = mb / 1024.0
        return String.format(java.util.Locale.US, "%.2f GB", gb)
    }
}
