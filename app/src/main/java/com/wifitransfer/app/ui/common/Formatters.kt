package com.wifitransfer.app.ui.common

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.ui.graphics.vector.ImageVector
import java.util.Locale

fun formatBytes(bytes: Long): String {
    if (bytes < 1000) return "$bytes B"
    val kb = bytes / 1000.0
    if (kb < 1000) return String.format(Locale("vi", "VN"), "%.1f KB", kb)
    val mb = kb / 1000.0
    if (mb < 1000) return String.format(Locale("vi", "VN"), "%.1f MB", mb)
    val gb = mb / 1000.0
    return String.format(Locale("vi", "VN"), "%.2f GB", gb)
}

fun mimeCategoryIcon(mime: String, fileName: String): ImageVector {
    val m = mime.lowercase(Locale.ROOT)
    val n = fileName.lowercase(Locale.ROOT)
    return when {
        m.startsWith("image/") || n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp") ->
            Icons.Rounded.Image
        m.startsWith("video/") || n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".mov") ->
            Icons.Rounded.Movie
        m.startsWith("audio/") || n.endsWith(".mp3") || n.endsWith(".wav") || n.endsWith(".m4a") ->
            Icons.Rounded.MusicNote
        n.endsWith(".apk") || m == "application/vnd.android.package-archive" ->
            Icons.Rounded.Android
        n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z") ->
            Icons.Rounded.FolderZip
        m.startsWith("text/") || m == "application/pdf" || n.endsWith(".pdf") || n.endsWith(".docx") || n.endsWith(".xlsx") ->
            Icons.Rounded.Description
        else -> Icons.Rounded.InsertDriveFile
    }
}
