package com.wifitransfer.app.data.storage

import android.app.DownloadManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.wifitransfer.app.core.protocol.WftProtocolParser
import com.wifitransfer.app.core.transfer.QueuedSendFile
import com.wifitransfer.app.data.settings.DuplicatePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream

data class ReceiveTarget(
    val uri: Uri,
    val outputStream: OutputStream,
    val isMediaStore: Boolean,
    val documentFile: DocumentFile? = null,
    val finalDisplayName: String = "",
)

data class ReceivedDeviceFile(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val dateModifiedMs: Long,
)

class DuplicateFileSkippedException(message: String) : IllegalStateException(message)

class FileStorageRepository(
    private val context: Context,
) {
    private val resolver = context.contentResolver

    suspend fun inspectSelectedUris(uris: List<Uri>): List<QueuedSendFile> = withContext(Dispatchers.IO) {
        uris.mapNotNull { uri ->
            runCatching {
                runCatching {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                var name = "file_${System.currentTimeMillis()}"
                var size = -1L
                resolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            name = WftProtocolParser.sanitizeDisplayFileName(cursor.getString(nameIdx))
                        }
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            size = cursor.getLong(sizeIdx)
                        }
                    }
                }
                val finalUri: Uri
                val finalSize: Long
                if (size < 0L) {
                    val tempFile = File(context.cacheDir, "measure_${System.currentTimeMillis()}_$name")
                    resolver.openInputStream(uri)?.use { input ->
                        tempFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    } ?: throw IllegalStateException("Không mở được stream file")
                    finalUri = Uri.fromFile(tempFile)
                    finalSize = tempFile.length()
                } else {
                    finalUri = uri
                    finalSize = size
                }
                val mime = resolver.getType(uri) ?: "application/octet-stream"
                QueuedSendFile(
                    uri = finalUri,
                    name = name,
                    size = finalSize,
                    mime = mime,
                )
            }.getOrNull()
        }
    }

    fun openInputStream(uri: Uri): InputStream {
        return resolver.openInputStream(uri)
            ?: throw IllegalStateException("Không thể đọc nội dung URI: $uri")
    }

    fun isUriReadable(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        return runCatching {
            val uri = Uri.parse(uriString)
            resolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    fun canWriteCustomTree(customTreeUri: Uri?): Boolean {
        if (customTreeUri == null) return true
        return runCatching {
            val doc = DocumentFile.fromTreeUri(context, customTreeUri)
            doc != null && doc.exists() && doc.canWrite()
        }.getOrDefault(false)
    }

    fun hasEnoughAvailableSpace(requiredBytes: Long): Boolean {
        if (requiredBytes <= 0L) return true
        return runCatching {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir
            val stat = StatFs(dir.path)
            stat.availableBytes > requiredBytes + (1024L * 1024L)
        }.getOrDefault(true)
    }

    suspend fun fileExistsInTarget(displayName: String, customTreeUri: Uri?): Boolean = withContext(Dispatchers.IO) {
        val safeName = WftProtocolParser.sanitizeDisplayFileName(displayName)
        runCatching {
            if (customTreeUri != null) {
                val treeDir = DocumentFile.fromTreeUri(context, customTreeUri)
                treeDir?.findFile(safeName) != null
            } else {
                existsInMediaStoreDownloads(safeName)
            }
        }.getOrDefault(false)
    }

    suspend fun suggestUniqueName(displayName: String, customTreeUri: Uri?): String = withContext(Dispatchers.IO) {
        val safeName = WftProtocolParser.sanitizeDisplayFileName(displayName)
        if (customTreeUri != null) {
            val treeDir = DocumentFile.fromTreeUri(context, customTreeUri)
            if (treeDir != null) {
                return@withContext resolveUniqueName(safeName) { candidate ->
                    treeDir.findFile(candidate) != null
                }
            }
        }
        resolveUniqueName(safeName) { candidate ->
            existsInMediaStoreDownloads(candidate)
        }
    }

    suspend fun listReceivedFiles(customTreeUri: Uri?): List<ReceivedDeviceFile> = withContext(Dispatchers.IO) {
        val items = mutableListOf<ReceivedDeviceFile>()
        runCatching {
            if (customTreeUri != null) {
                val treeDir = DocumentFile.fromTreeUri(context, customTreeUri)
                if (treeDir != null && treeDir.canRead()) {
                    treeDir.listFiles().filter { it.isFile }.forEach { doc ->
                        items.add(
                            ReceivedDeviceFile(
                                uri = doc.uri,
                                name = doc.name ?: "file",
                                sizeBytes = doc.length(),
                                mimeType = doc.type ?: "application/octet-stream",
                                dateModifiedMs = doc.lastModified(),
                            )
                        )
                    }
                }
            } else {
                val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val projection = arrayOf(
                    MediaStore.Downloads._ID,
                    MediaStore.Downloads.DISPLAY_NAME,
                    MediaStore.Downloads.SIZE,
                    MediaStore.Downloads.MIME_TYPE,
                    MediaStore.Downloads.DATE_MODIFIED,
                )
                val selection = "${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.IS_PENDING} = 0"
                val args = arrayOf("%WiFiTransfer%")
                val sortOrder = "${MediaStore.Downloads.DATE_MODIFIED} DESC"
                resolver.query(collection, projection, selection, args, sortOrder)?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val itemUri = ContentUris.withAppendedId(collection, id)
                        items.add(
                            ReceivedDeviceFile(
                                uri = itemUri,
                                name = cursor.getString(nameCol) ?: "file",
                                sizeBytes = cursor.getLong(sizeCol),
                                mimeType = cursor.getString(mimeCol) ?: "application/octet-stream",
                                dateModifiedMs = cursor.getLong(dateCol) * 1000L,
                            )
                        )
                    }
                }
            }
        }
        items.sortedByDescending { it.dateModifiedMs }
    }

    suspend fun deletePhysicalFile(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val doc = DocumentFile.fromSingleUri(context, uri)
            if (doc != null && doc.exists() && doc.delete()) {
                return@runCatching true
            }
            resolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
    }

    suspend fun prepareReceiveTarget(
        displayName: String,
        mimeType: String,
        customTreeUri: Uri?,
        duplicatePolicy: DuplicatePolicy = DuplicatePolicy.RENAME,
    ): Result<ReceiveTarget> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = WftProtocolParser.sanitizeDisplayFileName(displayName)
            val safeMime = mimeType.ifBlank { "application/octet-stream" }

            if (customTreeUri != null) {
                val treeDir = DocumentFile.fromTreeUri(context, customTreeUri)
                    ?: throw IllegalStateException("Không truy cập được thư mục SAF đã chọn")
                require(treeDir.exists() && treeDir.canWrite()) { "Quyền ghi vào thư mục SAF đã bị thu hồi hoặc thư mục không còn tồn tại" }
                if (duplicatePolicy == DuplicatePolicy.SKIP && treeDir.findFile(safeName) != null) {
                    throw DuplicateFileSkippedException("Bỏ qua file trùng tên: $safeName")
                }
                val uniqueName = resolveUniqueName(safeName) { candidate ->
                    treeDir.findFile(candidate) != null
                }
                val created = treeDir.createFile(safeMime, uniqueName)
                    ?: throw IllegalStateException("Không thể tạo file trong thư mục SAF")
                val out = resolver.openOutputStream(created.uri)
                    ?: throw IllegalStateException("Không mở được OutputStream cho file SAF")
                ReceiveTarget(
                    uri = created.uri,
                    outputStream = out,
                    isMediaStore = false,
                    documentFile = created,
                    finalDisplayName = uniqueName,
                )
            } else {
                if (duplicatePolicy == DuplicatePolicy.SKIP && existsInMediaStoreDownloads(safeName)) {
                    throw DuplicateFileSkippedException("Bỏ qua file trùng tên: $safeName")
                }
                val uniqueName = resolveUniqueName(safeName) { candidate ->
                    existsInMediaStoreDownloads(candidate)
                }
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, uniqueName)
                    put(MediaStore.Downloads.MIME_TYPE, safeMime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/WiFiTransfer")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val itemUri = resolver.insert(collection, values)
                    ?: throw IllegalStateException("Không thể tạo mục MediaStore.Downloads")
                val out = resolver.openOutputStream(itemUri)
                if (out == null) {
                    resolver.delete(itemUri, null, null)
                    throw IllegalStateException("Không mở được OutputStream MediaStore")
                }
                ReceiveTarget(
                    uri = itemUri,
                    outputStream = out,
                    isMediaStore = true,
                    finalDisplayName = uniqueName,
                )
            }
        }
    }

    suspend fun commitReceiveTarget(target: ReceiveTarget): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            runCatching { target.outputStream.flush() }
            runCatching { target.outputStream.close() }
            if (target.isMediaStore) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(target.uri, values, null, null)
            }
            Unit
        }
    }

    fun abortReceiveTarget(target: ReceiveTarget) {
        runCatching { target.outputStream.close() }
        if (target.isMediaStore) {
            runCatching { resolver.delete(target.uri, null, null) }
        } else {
            runCatching { target.documentFile?.delete() }
        }
    }

    suspend fun cleanupOrphanPendingTransfers() = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val selection = "${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.IS_PENDING} = 1"
                val args = arrayOf("%WiFiTransfer%")
                resolver.query(collection, arrayOf(MediaStore.Downloads._ID), selection, args, null)?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val uri = ContentUris.withAppendedId(collection, id)
                        resolver.delete(uri, null, null)
                    }
                }
            }
            context.cacheDir.listFiles()?.filter { it.name.startsWith("measure_") }?.forEach { it.delete() }
        }
    }

    suspend fun getSafeCacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        runCatching {
            calculateDirectorySize(context.cacheDir)
        }.getOrDefault(0L)
    }

    suspend fun clearSafeCache(activeTransferInProgress: Boolean): Long = withContext(Dispatchers.IO) {
        if (activeTransferInProgress) {
            return@withContext 0L
        }
        var freed = 0L
        runCatching {
            context.cacheDir.listFiles()?.forEach { child ->
                // Chỉ xóa các file tạm nội bộ trong cacheDir; không động chạm MediaStore/Download.
                val size = calculateDirectorySize(child)
                if (child.deleteRecursively()) {
                    freed += size
                }
            }
        }
        freed
    }

    private fun calculateDirectorySize(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { calculateDirectorySize(it) } ?: 0L
    }

    fun openFileIntent(uri: Uri, mimeType: String): Intent {
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun shareFileIntent(uri: Uri, mimeType: String, displayName: String): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, displayName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Chia sẻ $displayName").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun openDownloadsFolderIntent(): Intent {
        return Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun existsInMediaStoreDownloads(name: String): Boolean {
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(name, "%WiFiTransfer%")
        resolver.query(collection, arrayOf(MediaStore.Downloads._ID), selection, args, null)?.use { cursor ->
            return cursor.count > 0
        }
        return false
    }

    companion object {
        fun resolveUniqueName(originalName: String, exists: (String) -> Boolean): String {
            if (!exists(originalName)) return originalName
            val dotIdx = originalName.lastIndexOf('.')
            val base = if (dotIdx > 0) originalName.substring(0, dotIdx) else originalName
            val ext = if (dotIdx > 0) originalName.substring(dotIdx) else ""
            var index = 1
            while (index < 10_000) {
                val candidate = "$base ($index)$ext"
                if (!exists(candidate)) return candidate
                index++
            }
            return "${base}_${System.currentTimeMillis()}$ext"
        }
    }
}
