package com.kral.troyabiblioteca.multimedia

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

data class MultimediaItem(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val isVideo: Boolean
)

class MultimediaMediaStore(private val context: Context) {

    companion object {
        private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic")
        private val VIDEO_EXTS = setOf("mp4", "mkv", "3gp")
        private const val PREFS_NAME = "troya_multimedia_lists_prefs"
        private const val KEY_LIST_NAMES = "list_names"
        private const val KEY_LIST_PREFIX = "list_items_"
    }

    fun isVideoPath(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in VIDEO_EXTS
    }

    fun isImagePath(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXTS
    }

    fun scanAllMultimedia(): List<MultimediaItem> {
        val items = mutableListOf<MultimediaItem>()
        val seen = HashSet<String>()

        queryCollection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, seen, items)
        queryCollection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, seen, items)

        return items.sortedByDescending { it.lastModifiedMs }
    }

    private fun queryCollection(
        collection: Uri,
        isVideo: Boolean,
        seen: HashSet<String>,
        out: MutableList<MultimediaItem>
    ) {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED
        )
        runCatching {
            context.contentResolver.query(collection, projection, null, null, null)?.use { cursor ->
                val idxId = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                val idxData = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                val idxName = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val idxSize = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val idxDate = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)

                while (cursor.moveToNext()) {
                    val path = if (idxData >= 0) cursor.getString(idxData).orEmpty() else ""
                    if (path.isBlank() || path in seen) continue
                    val file = File(path)
                    if (!file.exists()) continue

                    val ext = path.substringAfterLast('.', "").lowercase()
                    val validType = if (isVideo) ext in VIDEO_EXTS else ext in IMAGE_EXTS
                    if (!validType) continue

                    seen.add(path)
                    val name = if (idxName >= 0 && !cursor.getString(idxName).isNullOrBlank()) {
                        cursor.getString(idxName)
                    } else {
                        file.name
                    }
                    val size = if (idxSize >= 0) cursor.getLong(idxSize) else file.length()
                    val dateMs = if (idxDate >= 0) cursor.getLong(idxDate) * 1000L else file.lastModified()
                    if (idxId >= 0) cursor.getLong(idxId)

                    out.add(MultimediaItem(path, name, size, dateMs, isVideo))
                }
            }
        }
    }

    fun resolveShareUri(path: String): Uri? {
        val file = File(path)
        if (!file.exists()) return null
        val authority = "${context.packageName}.fileprovider"
        return runCatching {
            FileProvider.getUriForFile(context, authority, file)
        }.getOrElse {
            val collection = if (isVideoPath(path)) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            queryUriByPath(collection, path)
        }
    }

    private fun queryUriByPath(collection: Uri, path: String): Uri? {
        val escaped = path.replace("'", "''")
        return runCatching {
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DATA} = ?",
                arrayOf(escaped),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    ContentUris.withAppendedId(collection, id)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    fun buildSendIntent(path: String, targetPackage: String? = null): Intent? {
        val uri = resolveShareUri(path) ?: return null
        val mime = if (isVideoPath(path)) "video/*" else "image/*"
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
        }
    }

    fun renameItem(path: String, newBaseName: String): MultimediaItem? {
        val clean = newBaseName.trim()
        if (clean.isEmpty() || clean.contains('/')) return null
        val file = File(path)
        if (!file.exists()) return null
        val ext = file.extension
        val finalName = if (clean.contains('.') || ext.isBlank()) clean else "$clean.$ext"
        val dest = File(file.parentFile, finalName)
        if (dest.exists()) return null
        if (!file.renameTo(dest)) return null
        return MultimediaItem(
            path = dest.absolutePath,
            name = dest.name,
            sizeBytes = dest.length(),
            lastModifiedMs = dest.lastModified(),
            isVideo = isVideoPath(dest.absolutePath)
        )
    }

    fun deleteItem(path: String): Boolean {
        val file = File(path)
        if (!file.exists()) return false
        val deleted = file.delete()
        if (deleted) {
            val collection = if (isVideoPath(path)) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val uri = queryUriByPath(collection, path)
            if (uri != null) {
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
            removePathFromAllLists(path)
        }
        return deleted
    }

    fun getListNames(): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LIST_NAMES, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun createList(name: String): Boolean {
        val clean = name.trim()
        if (clean.isEmpty()) return false
        val current = getListNames().toMutableList()
        if (current.any { it.equals(clean, ignoreCase = true) }) return false
        current.add(clean)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LIST_NAMES, current.joinToString("\n"))
            .apply()
        return true
    }

    fun getListItems(listName: String): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString("$KEY_LIST_PREFIX$listName", "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() && File(it).exists() }
    }

    fun addToList(listName: String, path: String): Boolean {
        val items = getListItems(listName).toMutableList()
        if (path in items) return false
        items.add(path)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("$KEY_LIST_PREFIX$listName", items.joinToString("\n"))
            .apply()
        return true
    }

    private fun removePathFromAllLists(path: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        for (name in getListNames()) {
            val filtered = getListItems(name).filter { it != path }
            editor.putString("$KEY_LIST_PREFIX$name", filtered.joinToString("\n"))
        }
        editor.apply()
    }
}
