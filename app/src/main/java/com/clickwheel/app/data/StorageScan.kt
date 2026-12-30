package com.clickwheel.app.data

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One file the phone's media index knows about. */
class StoredFile(val folder: String, val name: String, val bytes: Long, val kind: String)

/** A folder's total, including everything inside it. */
class FolderSize(val path: String, val name: String, val bytes: Long, val files: Int)

/** What's taking up the space: every music, video (and, if allowed, photo) file, added up by folder. */
class StorageScan(private val context: Context) {

    @Suppress("DEPRECATION")
    suspend fun scan(): List<StoredFile> = withContext(Dispatchers.IO) {
        val out = ArrayList<StoredFile>()
        val hasRel = Build.VERSION.SDK_INT >= 29
        val cols = mutableListOf(MediaStore.Files.FileColumns.DISPLAY_NAME, MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.Files.FileColumns.DATA)
        if (hasRel) cols += MediaStore.Files.FileColumns.RELATIVE_PATH
        runCatching {
            context.contentResolver.query(MediaStore.Files.getContentUri("external"), cols.toTypedArray(), null, null, null)?.use { c ->
                val iName = c.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val iSize = c.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                val iType = c.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val iData = c.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                val iRel = if (hasRel) c.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH) else -1
                while (c.moveToNext()) {
                    val size = if (iSize >= 0) c.getLong(iSize) else 0L
                    if (size <= 0) continue
                    val data = if (iData >= 0) c.getString(iData) else null
                    val rel = if (iRel >= 0) c.getString(iRel).orEmpty() else ""
                    val folder = rel.ifBlank {
                        data?.substringBeforeLast('/')?.replace(Regex("^/storage/emulated/\\d+/"), "")?.replace(Regex("^/storage/[^/]+/"), "").orEmpty()
                    }.let { if (it.isEmpty() || it.endsWith("/")) it else "$it/" }
                    val kind = when (if (iType >= 0) c.getInt(iType) else 0) {
                        MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> "audio"
                        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> "video"
                        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> "photo"
                        else -> "file"
                    }
                    val name = (if (iName >= 0) c.getString(iName) else null) ?: data?.substringAfterLast('/') ?: "?"
                    out += StoredFile(folder, name, size, kind)
                }
            }
        }
        out
    }

    /** (used, total) bytes of the phone's own storage. */
    fun phone(): Pair<Long, Long> = runCatching {
        val st = StatFs(Environment.getExternalStorageDirectory().path)
        (st.totalBytes - st.availableBytes) to st.totalBytes
    }.getOrDefault(0L to 0L)

    companion object {
        /** The folders directly inside [path] ("" = the top), biggest first, with everything below them added up. */
        fun children(files: List<StoredFile>, path: String): List<FolderSize> =
            files.filter { it.folder.startsWith(path) && it.folder.length > path.length }
                .groupBy { it.folder.substring(path.length).substringBefore('/') }
                .map { (seg, fs) -> FolderSize("$path$seg/", seg, fs.sumOf { it.bytes }, fs.size) }
                .sortedByDescending { it.bytes }

        /** Files sitting directly in [path], biggest first. */
        fun filesIn(files: List<StoredFile>, path: String): List<StoredFile> =
            files.filter { it.folder == path }.sortedByDescending { it.bytes }

        fun size(b: Long): String = when {
            b >= 1L shl 30 -> "%.1f GB".format(b / 1073741824.0)
            b >= 1L shl 20 -> "%.0f MB".format(b / 1048576.0)
            b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
            else -> "$b bytes"
        }
    }
}
