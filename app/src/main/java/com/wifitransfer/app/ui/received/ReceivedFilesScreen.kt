package com.wifitransfer.app.ui.received

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wifitransfer.app.data.storage.ReceivedDeviceFile
import com.wifitransfer.app.ui.common.formatBytes
import com.wifitransfer.app.ui.common.mimeCategoryIcon
import java.util.Locale

private enum class ReceivedCategory(val label: String, val icon: ImageVector, val tint: Color) {
    IMAGE("Ảnh", Icons.Rounded.Image, Color(0xFF3DDC9B)),
    VIDEO("Video", Icons.Rounded.Movie, Color(0xFFA78BFA)),
    DOC("Tài liệu", Icons.Rounded.Description, Color(0xFFF59E0B)),
    OTHER("Khác", Icons.Rounded.Inventory2, Color(0xFF60A5FA)),
}

private fun classifyReceivedFile(file: ReceivedDeviceFile): ReceivedCategory {
    val m = file.mimeType.lowercase(Locale.ROOT)
    val n = file.name.lowercase(Locale.ROOT)
    return when {
        m.startsWith("image/") || n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp") ->
            ReceivedCategory.IMAGE
        m.startsWith("video/") || n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".mov") ->
            ReceivedCategory.VIDEO
        m.startsWith("text/") || m == "application/pdf" || n.endsWith(".pdf") || n.endsWith(".docx") || n.endsWith(".xlsx") ->
            ReceivedCategory.DOC
        else -> ReceivedCategory.OTHER
    }
}

@Composable
fun ReceivedFilesScreen(
    files: List<ReceivedDeviceFile>,
    folderSubtitle: String,
    onOpenMyFiles: () -> Unit,
    onOpenFile: (Uri, String) -> Unit,
    onShareFile: (Uri, String, String) -> Unit,
    onDeletePhysicalFile: (ReceivedDeviceFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<ReceivedCategory?>(null) }
    var sortBySize by remember { mutableStateOf(false) }
    var confirmDeleteTarget by remember { mutableStateOf<ReceivedDeviceFile?>(null) }

    val counts = remember(files) {
        ReceivedCategory.entries.associateWith { cat ->
            files.count { classifyReceivedFile(it) == cat }
        }
    }

    val displayedFiles = remember(files, searchQuery, selectedCategory, sortBySize) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        val filtered = files.filter { file ->
            val matchCat = selectedCategory == null || classifyReceivedFile(file) == selectedCategory
            val matchQuery = q.isEmpty() || file.name.lowercase(Locale.ROOT).contains(q)
            matchCat && matchQuery
        }
        if (sortBySize) filtered.sortedByDescending { it.sizeBytes } else filtered.sortedByDescending { it.dateModifiedMs }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("File đã nhận", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            IconButton(onClick = { showSearch = !showSearch }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.Search, contentDescription = "Tìm file đã nhận")
            }
        }

        if (showSearch) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Tìm trong file đã nhận...") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // WiFiTransfer Storage Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = Color(0xFFF59E0B))
                    }
                    Column {
                        Text("WiFiTransfer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = folderSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(
                    onClick = onOpenMyFiles,
                    modifier = Modifier.heightIn(min = 44.dp),
                ) {
                    Text("Mở trong My Files")
                }
            }
        }

        // 2x2 Category Grid with real counts
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ReceivedCategory.entries.chunked(2).forEach { rowCats ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowCats.forEach { cat ->
                        val isSelected = selectedCategory == cat
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    selectedCategory = if (isSelected) null else cat
                                },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            ),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(cat.tint.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(cat.icon, contentDescription = null, tint = cat.tint, modifier = Modifier.size(18.dp))
                                }
                                Text(cat.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "${counts[cat] ?: 0} file",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (selectedCategory == null) "FILE MỚI NHẤT" else "NHÓM: ${selectedCategory?.label?.uppercase(Locale.ROOT)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = { sortBySize = !sortBySize }) {
                Icon(Icons.Rounded.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (sortBySize) "Theo dung lượng" else "Mới nhất", style = MaterialTheme.typography.labelMedium)
            }
        }

        if (displayedFiles.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = MaterialTheme.shapes.medium,
            ) {
                Text(
                    text = "Chưa có file nào được lưu trong thư mục nhận.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(displayedFiles, key = { it.uri.toString() }) { file ->
                    var menuOpen by remember { mutableStateOf(false) }
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenFile(file.uri, file.mimeType) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = mimeCategoryIcon(file.mimeType, file.name),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = formatBytes(file.sizeBytes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Rounded.MoreVert, contentDescription = "Tùy chọn file")
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Mở file") },
                                        onClick = {
                                            menuOpen = false
                                            onOpenFile(file.uri, file.mimeType)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Chia sẻ") },
                                        onClick = {
                                            menuOpen = false
                                            onShareFile(file.uri, file.mimeType, file.name)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Xóa file vật lý") },
                                        onClick = {
                                            menuOpen = false
                                            confirmDeleteTarget = file
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmDeleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDeleteTarget = null },
            title = { Text("Xóa file trên thiết bị?") },
            text = { Text("File \"${target.name}\" sẽ bị xóa vĩnh viễn khỏi bộ nhớ. Hành động này không thể hoàn tác.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteTarget = null
                        onDeletePhysicalFile(target)
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Xóa vĩnh viễn")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { confirmDeleteTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Hủy")
                }
            },
        )
    }
}
