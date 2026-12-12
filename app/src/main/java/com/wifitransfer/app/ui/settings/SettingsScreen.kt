package com.wifitransfer.app.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.wifitransfer.app.BuildConfig
import com.wifitransfer.app.R
import com.wifitransfer.app.data.settings.DuplicatePolicy
import com.wifitransfer.app.data.settings.LanguageMode
import com.wifitransfer.app.data.settings.ThemeMode
import com.wifitransfer.app.data.settings.UserSettings
import com.wifitransfer.app.ui.common.formatBytes
import kotlinx.coroutines.launch

private enum class ActiveSettingsDialog {
    NONE,
    DEVICE_NAME,
    THEME,
    LANGUAGE,
    RECEIVE_FOLDER,
    DUPLICATE_POLICY,
    CONFIRM_RECEIVE_INFO,
    WEBAPP_URL,
    HISTORY_RETENTION,
    CLEAR_HISTORY,
    CLEAR_CACHE,
    APP_INFO,
    USER_GUIDE,
    PRIVACY,
}

@Composable
fun SettingsScreen(
    settings: UserSettings,
    isWifiConnected: Boolean,
    isCustomTreeWritable: Boolean,
    hasNotificationPermission: Boolean,
    hasActiveTransferOrSession: Boolean,
    hasActiveTransferOnly: Boolean,
    historyCount: Int,
    safeCacheSizeBytes: Long,
    onUpdateDeviceName: (String, onError: (String) -> Unit, onSaved: () -> Unit) -> Unit,
    onValidateExecUrl: (String) -> Result<String>,
    onUpdateExecUrl: (String, onError: (String) -> Unit, onSaved: () -> Unit) -> Unit,
    onUpdateThemeMode: (ThemeMode) -> Unit,
    onUpdateLanguageMode: (LanguageMode) -> Unit,
    onUpdateCustomTreeUri: (Uri?) -> Unit,
    onUpdateDuplicatePolicy: (DuplicatePolicy) -> Unit,
    onUpdateNotifyResultEnabled: (Boolean) -> Unit,
    onUpdateBackgroundTransferEnabled: (Boolean) -> Unit,
    onUpdateAutoReconnectEnabled: (Boolean) -> Unit,
    onUpdateVibrateOnComplete: (Boolean) -> Unit,
    onCountHistoryOlderThanDays: suspend (Int) -> Int,
    onUpdateHistoryRetentionDays: (Int?) -> Unit,
    onClearAllHistory: () -> Unit,
    onClearSafeCache: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeDialog by remember { mutableStateOf(ActiveSettingsDialog.NONE) }

    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            onUpdateCustomTreeUri(uri)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onUpdateNotifyResultEnabled(granted)
    }

    val themeLabel = when (settings.themeMode) {
        ThemeMode.SYSTEM -> stringResource(R.string.settings_theme_system)
        ThemeMode.LIGHT -> stringResource(R.string.settings_theme_light)
        ThemeMode.DARK -> stringResource(R.string.settings_theme_dark)
    }
    val languageLabel = when (settings.languageMode) {
        LanguageMode.VI -> stringResource(R.string.settings_language_vi)
        LanguageMode.EN -> stringResource(R.string.settings_language_en)
        LanguageMode.SYSTEM -> stringResource(R.string.settings_language_system)
    }
    val folderLabel = when {
        !isCustomTreeWritable -> stringResource(R.string.settings_receive_folder_revoked)
        settings.customTreeUri.isNullOrBlank() -> stringResource(R.string.settings_receive_folder_default)
        else -> stringResource(R.string.settings_receive_folder_saf)
    }
    val duplicateLabel = when (settings.duplicatePolicy) {
        DuplicatePolicy.RENAME -> stringResource(R.string.settings_duplicate_rename)
        DuplicatePolicy.ASK -> stringResource(R.string.settings_duplicate_ask)
        DuplicatePolicy.SKIP -> stringResource(R.string.settings_duplicate_skip)
    }
    val retentionLabel = settings.historyRetentionDays?.let {
        stringResource(R.string.settings_history_days, it)
    } ?: stringResource(R.string.settings_history_unlimited)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Header: Back + Title + Real Wi-Fi badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.settings_back),
                    )
                }
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            Surface(
                color = (if (isWifiConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error).copy(alpha = 0.14f),
                shape = RoundedCornerShape(999.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (isWifiConnected) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                        contentDescription = null,
                        tint = if (isWifiConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = if (isWifiConnected) stringResource(R.string.settings_wifi_ready) else stringResource(R.string.settings_wifi_off),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isWifiConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        // 1. CHUNG
        SettingsSection(title = stringResource(R.string.settings_section_general)) {
            SettingsRow(
                icon = Icons.Rounded.PhoneAndroid,
                title = stringResource(R.string.settings_device_name),
                value = settings.deviceName,
                onClick = { activeDialog = ActiveSettingsDialog.DEVICE_NAME },
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.DarkMode,
                title = stringResource(R.string.settings_theme),
                value = themeLabel,
                onClick = { activeDialog = ActiveSettingsDialog.THEME },
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.Language,
                title = stringResource(R.string.settings_language),
                value = languageLabel,
                onClick = { activeDialog = ActiveSettingsDialog.LANGUAGE },
            )
        }

        // 2. TRUYỀN NHẬN FILE
        SettingsSection(title = stringResource(R.string.settings_section_transfer)) {
            SettingsRow(
                icon = Icons.Rounded.Folder,
                iconTint = Color(0xFFF59E0B),
                title = stringResource(R.string.settings_receive_folder),
                value = folderLabel,
                valueColor = if (!isCustomTreeWritable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = { activeDialog = ActiveSettingsDialog.RECEIVE_FOLDER },
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.ContentCopy,
                title = stringResource(R.string.settings_duplicate_policy),
                value = duplicateLabel,
                onClick = { activeDialog = ActiveSettingsDialog.DUPLICATE_POLICY },
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.VerifiedUser,
                iconTint = MaterialTheme.colorScheme.secondary,
                title = stringResource(R.string.settings_confirm_receive),
                value = stringResource(R.string.settings_confirm_receive_value),
                badgeText = stringResource(R.string.settings_confirm_receive_badge),
                badgeColor = MaterialTheme.colorScheme.secondary,
                showChevron = false,
                onClick = { activeDialog = ActiveSettingsDialog.CONFIRM_RECEIVE_INFO },
            )
            SettingsDivider()
            val notifyGrantedOnSystem = hasNotificationPermission || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
            SettingsSwitchRow(
                icon = Icons.Rounded.NotificationsActive,
                title = stringResource(R.string.settings_notify_result),
                subtitle = if (!notifyGrantedOnSystem && settings.notifyResultEnabled) {
                    stringResource(R.string.settings_notify_denied)
                } else if (settings.notifyResultEnabled) {
                    stringResource(R.string.settings_notify_granted)
                } else {
                    "Đã tắt thông báo kết quả (thông báo tiến trình nền vẫn chạy khi truyền)"
                },
                subtitleColor = if (!notifyGrantedOnSystem && settings.notifyResultEnabled) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                checked = settings.notifyResultEnabled && notifyGrantedOnSystem,
                onCheckedChange = { wantEnable ->
                    if (!wantEnable) {
                        onUpdateNotifyResultEnabled(false)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        onUpdateNotifyResultEnabled(true)
                    }
                },
                extraAction = if (!notifyGrantedOnSystem) {
                    {
                        TextButton(
                            onClick = onOpenNotificationSettings,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.settings_notify_open_system))
                        }
                    }
                } else {
                    null
                },
            )
            SettingsDivider()
            SettingsSwitchRow(
                icon = Icons.Rounded.Sync,
                title = stringResource(R.string.settings_background_transfer),
                subtitle = if (settings.backgroundTransferEnabled) {
                    stringResource(R.string.settings_background_on)
                } else {
                    stringResource(R.string.settings_background_off)
                },
                checked = settings.backgroundTransferEnabled,
                onCheckedChange = onUpdateBackgroundTransferEnabled,
            )
            SettingsDivider()
            SettingsSwitchRow(
                icon = Icons.Rounded.Vibration,
                title = stringResource(R.string.settings_vibrate),
                subtitle = stringResource(R.string.settings_vibrate_desc),
                checked = settings.vibrateOnComplete,
                onCheckedChange = onUpdateVibrateOnComplete,
            )
        }

        // 3. KẾT NỐI
        SettingsSection(title = stringResource(R.string.settings_section_connection)) {
            SettingsRow(
                icon = Icons.Rounded.Link,
                title = stringResource(R.string.settings_webapp_url),
                value = if (settings.execUrl.isNotBlank()) {
                    stringResource(R.string.settings_webapp_configured)
                } else {
                    stringResource(R.string.settings_webapp_empty)
                },
                valueColor = if (settings.execUrl.isBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = { activeDialog = ActiveSettingsDialog.WEBAPP_URL },
            )
            SettingsDivider()
            SettingsSwitchRow(
                icon = Icons.Rounded.AutoMode,
                title = stringResource(R.string.settings_auto_reconnect),
                subtitle = stringResource(R.string.settings_auto_reconnect_desc),
                checked = settings.autoReconnectEnabled,
                onCheckedChange = onUpdateAutoReconnectEnabled,
            )
        }

        // 4. DỮ LIỆU
        SettingsSection(title = stringResource(R.string.settings_section_data)) {
            SettingsRow(
                icon = Icons.Rounded.History,
                title = stringResource(R.string.settings_history_retention),
                value = retentionLabel,
                onClick = { activeDialog = ActiveSettingsDialog.HISTORY_RETENTION },
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.DeleteSweep,
                iconTint = MaterialTheme.colorScheme.error,
                title = stringResource(R.string.settings_clear_history),
                value = "${stringResource(R.string.settings_clear_history_desc)} • $historyCount bản ghi",
                onClick = { activeDialog = ActiveSettingsDialog.CLEAR_HISTORY },
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.CleaningServices,
                title = stringResource(R.string.settings_clear_cache),
                value = "${stringResource(R.string.settings_clear_cache_desc)} • ${formatBytes(safeCacheSizeBytes)}",
                onClick = { activeDialog = ActiveSettingsDialog.CLEAR_CACHE },
            )
        }

        // 5. GIỚI THIỆU
        SettingsSection(title = stringResource(R.string.settings_section_about)) {
            SettingsRow(
                icon = Icons.Rounded.Info,
                title = stringResource(R.string.settings_app_info),
                value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · WFT/1",
                onClick = { activeDialog = ActiveSettingsDialog.APP_INFO },
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.AutoMirrored.Rounded.HelpOutline,
                title = stringResource(R.string.settings_user_guide),
                value = stringResource(R.string.settings_user_guide_desc),
                onClick = { activeDialog = ActiveSettingsDialog.USER_GUIDE },
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Rounded.Shield,
                iconTint = MaterialTheme.colorScheme.secondary,
                title = stringResource(R.string.settings_privacy),
                value = stringResource(R.string.settings_privacy_desc),
                onClick = { activeDialog = ActiveSettingsDialog.PRIVACY },
            )
        }
    }

    // --- Dialogs (Draft State Isolated; Cancel never commits) ---

    when (activeDialog) {
        ActiveSettingsDialog.DEVICE_NAME -> {
            var draftName by remember(settings.deviceName) { mutableStateOf(settings.deviceName) }
            var errorText by remember { mutableStateOf<String?>(null) }
            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_device_name), fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = draftName,
                            onValueChange = {
                                draftName = it
                                errorText = null
                            },
                            label = { Text("Tên hiển thị (1–40 ký tự)") },
                            singleLine = true,
                            isError = errorText != null,
                            supportingText = {
                                Text(errorText ?: "${draftName.trim().length}/40 · Dùng ở lần ghép nối kế tiếp")
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            onUpdateDeviceName(
                                draftName,
                                { err -> errorText = err },
                                { activeDialog = ActiveSettingsDialog.NONE },
                            )
                        }
                    ) { Text(stringResource(R.string.action_save)) }
                },
                dismissButton = {
                    TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        ActiveSettingsDialog.THEME -> {
            var draftTheme by remember(settings.themeMode) { mutableStateOf(settings.themeMode) }
            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_theme), fontWeight = FontWeight.Bold) },
                text = {
                    Column {
                        listOf(
                            ThemeMode.SYSTEM to stringResource(R.string.settings_theme_system),
                            ThemeMode.LIGHT to stringResource(R.string.settings_theme_light),
                            ThemeMode.DARK to stringResource(R.string.settings_theme_dark),
                        ).forEach { (mode, label) ->
                            SettingsRadioOption(
                                title = label,
                                selected = draftTheme == mode,
                                onClick = {
                                    draftTheme = mode
                                    onUpdateThemeMode(mode)
                                    activeDialog = ActiveSettingsDialog.NONE
                                },
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                        Text(stringResource(R.string.action_close))
                    }
                },
            )
        }

        ActiveSettingsDialog.LANGUAGE -> {
            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_language), fontWeight = FontWeight.Bold) },
                text = {
                    Column {
                        listOf(
                            LanguageMode.VI to stringResource(R.string.settings_language_vi),
                            LanguageMode.EN to stringResource(R.string.settings_language_en),
                            LanguageMode.SYSTEM to stringResource(R.string.settings_language_system),
                        ).forEach { (mode, label) ->
                            SettingsRadioOption(
                                title = label,
                                selected = settings.languageMode == mode,
                                onClick = {
                                    onUpdateLanguageMode(mode)
                                    activeDialog = ActiveSettingsDialog.NONE
                                },
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                        Text(stringResource(R.string.action_close))
                    }
                },
            )
        }

        ActiveSettingsDialog.RECEIVE_FOLDER -> {
            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_receive_folder), fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = if (settings.customTreeUri.isNullOrBlank()) {
                                "Đích hiện tại: Download/WiFiTransfer (MediaStore, hiển thị trong Files/My Files)."
                            } else {
                                "Đích hiện tại: Thư mục SAF đã cấp quyền (${settings.customTreeUri})."
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (!isCustomTreeWritable) {
                            Text(
                                text = "Quyền ghi vào thư mục SAF đã bị thu hồi hoặc thư mục đã bị xóa. Hãy chọn lại thư mục hoặc quay về mặc định.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Text(
                            text = "Thay đổi chỉ áp dụng từ file nhận tiếp theo; không di chuyển file đã nhận.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            activeDialog = ActiveSettingsDialog.NONE
                            folderLauncher.launch(null)
                        }
                    ) { Text("Chọn thư mục khác") }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!settings.customTreeUri.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = {
                                    onUpdateCustomTreeUri(null)
                                    activeDialog = ActiveSettingsDialog.NONE
                                }
                            ) { Text("Mặc định") }
                        }
                        TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                            Text(stringResource(R.string.action_close))
                        }
                    }
                },
            )
        }

        ActiveSettingsDialog.DUPLICATE_POLICY -> {
            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_duplicate_policy), fontWeight = FontWeight.Bold) },
                text = {
                    Column {
                        listOf(
                            Triple(
                                DuplicatePolicy.RENAME,
                                stringResource(R.string.settings_duplicate_rename),
                                "Giữ file cũ, tạo tên file (1).ext, file (2).ext...",
                            ),
                            Triple(
                                DuplicatePolicy.ASK,
                                stringResource(R.string.settings_duplicate_ask),
                                "Hiển thị cảnh báo trùng tên trước khi chấp nhận nhận.",
                            ),
                            Triple(
                                DuplicatePolicy.SKIP,
                                stringResource(R.string.settings_duplicate_skip),
                                "Tự từ chối OFFER khi file trùng tên đã tồn tại.",
                            ),
                        ).forEach { (policy, title, desc) ->
                            SettingsRadioOption(
                                title = title,
                                subtitle = desc,
                                selected = settings.duplicatePolicy == policy,
                                onClick = {
                                    onUpdateDuplicatePolicy(policy)
                                    activeDialog = ActiveSettingsDialog.NONE
                                },
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                        Text(stringResource(R.string.action_close))
                    }
                },
            )
        }

        ActiveSettingsDialog.CONFIRM_RECEIVE_INFO -> {
            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_confirm_receive), fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        text = "Giao thức WFT/1 luôn yêu cầu người dùng xác nhận thủ công mỗi khi nhận OFFER (hiển thị tên thiết bị gửi, tên file, dung lượng và thư mục lưu) nhằm tránh tự động nhận file khi khóa màn hình hoặc ở nền.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                        Text(stringResource(R.string.action_close))
                    }
                },
            )
        }

        ActiveSettingsDialog.WEBAPP_URL -> {
            var draftUrl by remember(settings.execUrl) { mutableStateOf(settings.execUrl) }
            var checkMessage by remember { mutableStateOf<String?>(null) }
            var checkIsError by remember { mutableStateOf(false) }

            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_webapp_url), fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (hasActiveTransferOrSession) {
                            Text(
                                text = "Đang có phiên ghép nối hoặc truyền file. Vui lòng ngắt kết nối trước khi thay đổi địa chỉ Web App.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        OutlinedTextField(
                            value = draftUrl,
                            onValueChange = {
                                draftUrl = it
                                checkMessage = null
                            },
                            label = { Text("URL Google Apps Script (/exec)") },
                            placeholder = { Text("https://script.google.com/macros/s/.../exec") },
                            singleLine = true,
                            isError = checkIsError,
                            enabled = !hasActiveTransferOrSession,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedButton(
                            onClick = {
                                val res = onValidateExecUrl(draftUrl)
                                if (res.isSuccess) {
                                    checkIsError = false
                                    checkMessage = "Cú pháp hợp lệ; cần ghép nối để kiểm tra"
                                } else {
                                    checkIsError = true
                                    checkMessage = res.exceptionOrNull()?.message ?: "Cú pháp URL không hợp lệ"
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.action_check_config))
                        }
                        if (!checkMessage.isNullOrBlank()) {
                            Text(
                                text = checkMessage!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (checkIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !hasActiveTransferOrSession,
                        onClick = {
                            onUpdateExecUrl(
                                draftUrl,
                                { err ->
                                    checkIsError = true
                                    checkMessage = err
                                },
                                { activeDialog = ActiveSettingsDialog.NONE },
                            )
                        }
                    ) { Text(stringResource(R.string.action_save)) }
                },
                dismissButton = {
                    TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        ActiveSettingsDialog.HISTORY_RETENTION -> {
            var pendingDaysToConfirm by remember { mutableStateOf<Int?>(null) }
            var oldRecordCount by remember { mutableStateOf(0) }

            if (pendingDaysToConfirm != null) {
                val days = pendingDaysToConfirm!!
                AlertDialog(
                    onDismissRequest = { pendingDaysToConfirm = null },
                    title = { Text("Xác nhận dọn lịch sử cũ", fontWeight = FontWeight.Bold) },
                    text = {
                        Text("Có $oldRecordCount bản ghi lịch sử cũ hơn $days ngày sẽ bị xóa khỏi danh sách (file gốc trên máy vẫn được giữ nguyên). Tiếp tục?")
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                onUpdateHistoryRetentionDays(days)
                                pendingDaysToConfirm = null
                                activeDialog = ActiveSettingsDialog.NONE
                            }
                        ) { Text(stringResource(R.string.action_confirm)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingDaysToConfirm = null }) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    },
                )
            } else {
                AlertDialog(
                    onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                    title = { Text(stringResource(R.string.settings_history_retention), fontWeight = FontWeight.Bold) },
                    text = {
                        Column {
                            val options = listOf<Pair<Int?, String>>(
                                null to stringResource(R.string.settings_history_unlimited),
                                7 to stringResource(R.string.settings_history_days, 7),
                                30 to stringResource(R.string.settings_history_days, 30),
                                90 to stringResource(R.string.settings_history_days, 90),
                            )
                            options.forEach { (days, label) ->
                                SettingsRadioOption(
                                    title = label,
                                    selected = settings.historyRetentionDays == days,
                                    onClick = {
                                        if (days == null) {
                                            onUpdateHistoryRetentionDays(null)
                                            activeDialog = ActiveSettingsDialog.NONE
                                        } else {
                                            scope.launch {
                                                val affected = onCountHistoryOlderThanDays(days)
                                                if (affected > 0) {
                                                    oldRecordCount = affected
                                                    pendingDaysToConfirm = days
                                                } else {
                                                    onUpdateHistoryRetentionDays(days)
                                                    activeDialog = ActiveSettingsDialog.NONE
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                            Text(stringResource(R.string.action_close))
                        }
                    },
                )
            }
        }

        ActiveSettingsDialog.CLEAR_HISTORY -> {
            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_clear_history), fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        text = if (hasActiveTransferOnly) {
                            "Đang có file truyền trực tiếp — vui lòng hoàn tất hoặc hủy phiên truyền trước khi xóa lịch sử."
                        } else {
                            "Xóa toàn bộ $historyCount bản ghi trong lịch sử cục bộ (Room)? File đã nhận trong bộ nhớ thiết bị vẫn được giữ nguyên."
                        }
                    )
                },
                confirmButton = {
                    Button(
                        enabled = !hasActiveTransferOnly && historyCount > 0,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        onClick = {
                            onClearAllHistory()
                            activeDialog = ActiveSettingsDialog.NONE
                        }
                    ) { Text(stringResource(R.string.action_confirm)) }
                },
                dismissButton = {
                    TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        ActiveSettingsDialog.CLEAR_CACHE -> {
            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_clear_cache), fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        text = if (hasActiveTransferOnly) {
                            "Đang có file truyền trực tiếp — không thể dọn cache trong lúc đang truyền."
                        } else {
                            "Bộ nhớ đệm tạm hiện chiếm ${formatBytes(safeCacheSizeBytes)}. Dọn chỉ xóa các file tạm nội bộ của ứng dụng, không xóa file đã nhận trong Download/WiFiTransfer."
                        }
                    )
                },
                confirmButton = {
                    Button(
                        enabled = !hasActiveTransferOnly,
                        onClick = {
                            onClearSafeCache()
                            activeDialog = ActiveSettingsDialog.NONE
                        }
                    ) { Text(stringResource(R.string.action_confirm)) }
                },
                dismissButton = {
                    TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        ActiveSettingsDialog.APP_INFO -> {
            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_app_info), fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Ứng dụng: ${stringResource(R.string.app_name)}", style = MaterialTheme.typography.bodyMedium)
                        Text("Phiên bản: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodySmall)
                        Text("Giao thức: WFT/1 · WebRTC DataChannel (DTLS)", style = MaterialTheme.typography.bodySmall)
                        Text("Kiểm tra toàn vẹn: SHA-256 streaming (bắt buộc bật)", style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                        Text(stringResource(R.string.action_close))
                    }
                },
            )
        }

        ActiveSettingsDialog.USER_GUIDE -> {
            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_user_guide), fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("1. Đảm bảo điện thoại và laptop dùng chung mạng Wi-Fi (tắt VPN / Guest Wi-Fi).", style = MaterialTheme.typography.bodySmall)
                        Text("2. Mở trang Web Host trên laptop để lấy mã QR hoặc PIN 6 số.", style = MaterialTheme.typography.bodySmall)
                        Text("3. Trên điện thoại vào Ghép nối: quét QR hoặc cấu hình URL /exec rồi nhập PIN.", style = MaterialTheme.typography.bodySmall)
                        Text("4. Chọn file để gửi hoặc nhấn Chấp nhận khi có OFFER đến; file mặc định lưu tại Download/WiFiTransfer.", style = MaterialTheme.typography.bodySmall)
                        Text("5. Nếu mất kết nối P2P: hãy kiểm tra cùng mạng Wi-Fi / AP isolation và tạo phiên ghép mới.", style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                        Text(stringResource(R.string.action_close))
                    }
                },
            )
        }

        ActiveSettingsDialog.PRIVACY -> {
            AlertDialog(
                onDismissRequest = { activeDialog = ActiveSettingsDialog.NONE },
                title = { Text(stringResource(R.string.settings_privacy), fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("• Signaling ghép nối sử dụng HTTPS tới URL Google Apps Script /exec do bạn cấu hình; không gửi tên file hay nội dung file lên server.", style = MaterialTheme.typography.bodySmall)
                        Text("• Dữ liệu file được truyền trực tiếp giữa điện thoại và laptop qua kênh WebRTC DataChannel (mã hóa DTLS) trong mạng Wi-Fi cục bộ.", style = MaterialTheme.typography.bodySmall)
                        Text("• Lịch sử truyền và cài đặt được lưu cục bộ trên máy bằng Room và DataStore; không tự động gửi nhật ký ra ngoài.", style = MaterialTheme.typography.bodySmall)
                        Text("• Lưu ý: cần Internet ban đầu để tải web và trao đổi signaling ghép nối.", style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = ActiveSettingsDialog.NONE }) {
                        Text(stringResource(R.string.action_close))
                    }
                },
            )
        }

        ActiveSettingsDialog.NONE -> Unit
    }
}
