package com.wifitransfer.app.ui.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wifitransfer.app.data.history.TransferHistoryEntity
import com.wifitransfer.app.ui.common.formatBytes
import com.wifitransfer.app.ui.common.mimeCategoryIcon
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private enum class HistoryDirectionFilter(val label: String) {
    ALL("Tất cả"),
    SEND("Đã gửi"),
    RECEIVE("Đã nhận"),
}

@Composable
fun HistoryScreen(
    items: List<TransferHistoryEntity>,
    isUriAvailable: (String?) -> Boolean,
    onOpenFile: (TransferHistoryEntity) -> Unit,
    onShareFile: (TransferHistoryEntity) -> Unit,
    onRetrySend: (TransferHistoryEntity) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onClearAllHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(HistoryDirectionFilter.ALL) }
    var showClearDialog by remember { mutableStateOf(false) }
    var detailItem by remember { mutableStateOf<TransferHistoryEntity?>(null) }

    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val fullFormatter = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()) }

    val todayStartMs = remember {
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    val filtered = remember(items, searchQuery, filter) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        items.filter { item ->
            val matchDir = when (filter) {
                HistoryDirectionFilter.ALL -> true
                HistoryDirectionFilter.SEND -> item.direction == "SEND"
                HistoryDirectionFilter.RECEIVE -> item.direction == "RECEIVE"
            }
            val matchQuery = q.isEmpty() || item.fileName.lowercase(Locale.ROOT).contains(q)
            matchDir && matchQuery
        }
    }

    val todayItems = remember(filtered, todayStartMs) { filtered.filter { it.timestampMs >= todayStartMs } }
    val earlierItems = remember(filtered, todayStartMs) { filtered.filter { it.timestampMs < todayStartMs } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Lịch sử", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (items.isNotEmpty()) {
                IconButton(onClick = { showClearDialog = true }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Xóa toàn bộ lịch sử",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Tìm kiếm file...") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryDirectionFilter.entries.forEach { tab ->
                FilterChip(
                    selected = filter == tab,
                    onClick = { filter = tab },
                    label = { Text(tab.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                )
            }
        }

        if (filtered.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = MaterialTheme.shapes.medium,
            ) {
                Text(
                    text = if (items.isEmpty()) {
                        "Chưa có sự kiện truyền file nào trên thiết bị này."
                    } else {
                        "Không tìm thấy bản ghi phù hợp với bộ lọc."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp),
                )
            }
            return@Column
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (todayItems.isNotEmpty()) {
                item {
                    Text(
                        text = "HÔM NAY",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(todayItems, key = { it.id }) { item ->
                    HistoryRowCard(
                        item = item,
                        timeText = timeFormatter.format(Date(item.timestampMs)),
                        uriReadable = isUriAvailable(item.savedUri),
                        onOpen = { onOpenFile(item) },
                        onShare = { onShareFile(item) },
                        onDetails = { detailItem = item },
                        onRetry = { onRetrySend(item) },
                        onDelete = { onDeleteEntry(item.id) },
                    )
                }
            }

            if (earlierItems.isNotEmpty()) {
                item {
                    Text(
                        text = "TRƯỚC ĐÓ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                items(earlierItems, key = { it.id }) { item ->
                    HistoryRowCard(
                        item = item,
                        timeText = fullFormatter.format(Date(item.timestampMs)),
                        uriReadable = isUriAvailable(item.savedUri),
                        onOpen = { onOpenFile(item) },
                        onShare = { onShareFile(item) },
                        onDetails = { detailItem = item },
                        onRetry = { onRetrySend(item) },
                        onDelete = { onDeleteEntry(item.id) },
                    )
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Xóa lịch sử truyền?") },
            text = { Text("Chỉ xóa các bản ghi lịch sử cục bộ. File vật lý đã nhận hoặc gửi trên máy vẫn được giữ nguyên.") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearDialog = false
                        onClearAllHistory()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Xóa lịch sử")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showClearDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Hủy")
                }
            },
        )
    }

    detailItem?.let { item ->
        AlertDialog(
            onDismissRequest = { detailItem = null },
            title = { Text("Chi tiết bản ghi") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Tên file: ${item.fileName}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text("Chiều: ${if (item.direction == "SEND") "Gửi đi" else "Nhận về"}", style = MaterialTheme.typography.bodySmall)
                    Text("Dung lượng: ${formatBytes(item.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
                    Text("Thiết bị đối diện: ${item.peerName}", style = MaterialTheme.typography.bodySmall)
                    Text("Thời điểm: ${fullFormatter.format(Date(item.timestampMs))}", style = MaterialTheme.typography.bodySmall)
                    Text("Trạng thái: ${item.status}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = { detailItem = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Đóng")
                }
            },
        )
    }
}

@Composable
private fun HistoryRowCard(
    item: TransferHistoryEntity,
    timeText: String,
    uriReadable: Boolean,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDetails: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val isSend = item.direction == "SEND"
    val isOk = item.status == "SUCCESS"

    Card(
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
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = mimeCategoryIcon(item.mimeType, item.fileName),
                    contentDescription = null,
                    tint = if (isSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${formatBytes(item.sizeBytes)} • $timeText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val statusLabel = when {
                    !isOk -> "Thất bại"
                    !uriReadable -> "${if (isSend) "Đã gửi" else "Đã nhận"} · File không còn khả dụng"
                    isSend -> "Đã gửi"
                    else -> "Đã nhận"
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = when {
                        !isOk -> MaterialTheme.colorScheme.error
                        !uriReadable -> MaterialTheme.colorScheme.onSurfaceVariant
                        isSend -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.secondary
                    },
                )
            }

            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "Tùy chọn")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    if (!isSend && isOk && uriReadable) {
                        DropdownMenuItem(
                            text = { Text("Mở file") },
                            onClick = {
                                menuExpanded = false
                                onOpen()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Chia sẻ") },
                            onClick = {
                                menuExpanded = false
                                onShare()
                            },
                        )
                    }
                    if (isSend && !isOk && uriReadable) {
                        DropdownMenuItem(
                            text = { Text("Thử gửi lại") },
                            onClick = {
                                menuExpanded = false
                                onRetry()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Xem chi tiết") },
                        onClick = {
                            menuExpanded = false
                            onDetails()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Xóa khỏi lịch sử") },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}
