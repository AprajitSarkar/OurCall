package com.example.chat

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID

/**
 * Manages strictly private on-device chat/in-call media storage with optional
 * zero-permission MediaStore export to public Gallery and secure View-Once deletion.
 */
object ChatMediaStorage {

    private const val MEDIA_DIR = "ourcall_chat_media"

    private fun ensureDir(context: Context): File {
        val dir = File(context.filesDir, MEDIA_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun createVoiceNoteFile(context: Context): File {
        return File(ensureDir(context), "voice_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.m4a")
    }

    fun createIncomingMediaFile(context: Context, fileName: String?, fallbackExt: String): File {
        val safeName = fileName
            ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
            ?.take(48)
            ?.takeIf { it.isNotBlank() }
            ?: "media_${System.currentTimeMillis()}.$fallbackExt"
        return File(ensureDir(context), "${UUID.randomUUID().toString().take(8)}_$safeName")
    }

    fun copyUriToPrivateFile(context: Context, uri: Uri, fallbackExt: String): Triple<File, String, Long>? {
        return try {
            val resolver = context.contentResolver
            var displayName: String? = null
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) displayName = cursor.getString(idx)
                }
            }
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            val ext = displayName?.substringAfterLast('.', "")?.takeIf { it.isNotBlank() } ?: fallbackExt
            val dest = createIncomingMediaFile(context, displayName ?: "share.$ext", ext)
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output)
                }
            } ?: return null
            Triple(dest, displayName ?: dest.name, dest.length())
        } catch (_: Exception) {
            null
        }
    }

    fun saveBytesToPrivateFile(context: Context, bytes: ByteArray, fileName: String?, fallbackExt: String): File {
        val dest = createIncomingMediaFile(context, fileName, fallbackExt)
        FileOutputStream(dest).use { it.write(bytes) }
        return dest
    }

    /**
     * Zero-permission MediaStore export to the user's Gallery / Downloads.
     */
    fun saveFileToPublicGallery(context: Context, file: File, mimeType: String): Boolean {
        if (!file.exists()) return false
        return try {
            val resolver = context.contentResolver
            val isImage = mimeType.startsWith("image/")
            val isVideo = mimeType.startsWith("video/")
            val isAudio = mimeType.startsWith("audio/")

            val collection: Uri = when {
                isImage -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                isAudio -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
                else -> MediaStore.Files.getContentUri("external")
            }

            val relativeDir = when {
                isImage -> "${Environment.DIRECTORY_PICTURES}/OurCall"
                isVideo -> "${Environment.DIRECTORY_MOVIES}/OurCall"
                isAudio -> "${Environment.DIRECTORY_MUSIC}/OurCall"
                else -> "${Environment.DIRECTORY_DOWNLOADS}/OurCall"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }

            val uri = resolver.insert(collection, values) ?: return false
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(file).use { input ->
                    input.copyTo(out)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun secureDelete(path: String?) {
        if (path.isNullOrBlank()) return
        try {
            val file = File(path)
            if (file.exists()) file.delete()
        } catch (_: Exception) {
        }
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024.0)
            else -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
