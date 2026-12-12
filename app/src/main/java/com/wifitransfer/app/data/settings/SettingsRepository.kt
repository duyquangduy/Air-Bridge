package com.wifitransfer.app.data.settings

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.net.URI

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "wft_settings")

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class ReceiveStorageMode {
    DEFAULT,
    SAF,
}

enum class DuplicatePolicy {
    RENAME,
    ASK,
    SKIP,
}

enum class LanguageMode {
    VI,
    EN,
    SYSTEM,
}

data class UserSettings(
    val deviceName: String = Build.MODEL.ifBlank { "Android Device" },
    val execUrl: String = "",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val customTreeUri: String? = null,
    val duplicatePolicy: DuplicatePolicy = DuplicatePolicy.RENAME,
    val notifyResultEnabled: Boolean = true,
    val backgroundTransferEnabled: Boolean = true,
    val autoReconnectEnabled: Boolean = true,
    val languageMode: LanguageMode = LanguageMode.VI,
    val vibrateOnComplete: Boolean = false,
    val historyRetentionDays: Int? = null,
) {
    val receiveStorageMode: ReceiveStorageMode
        get() = if (customTreeUri.isNullOrBlank()) ReceiveStorageMode.DEFAULT else ReceiveStorageMode.SAF

    // WFT/1 luôn yêu cầu xác nhận trước khi nhận file.
    val confirmReceive: Boolean
        get() = true
}

object SettingsValidator {
    fun validateDeviceName(raw: String): Result<String> {
        if (raw.any { it == '\n' || it == '\r' || it.code < 32 }) {
            return Result.failure(IllegalArgumentException("Tên thiết bị không được chứa ký tự điều khiển hoặc xuống dòng"))
        }
        val clean = raw.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("Tên thiết bị không được để trống"))
        }
        if (clean.length > 40) {
            return Result.failure(IllegalArgumentException("Tên thiết bị tối đa 40 ký tự"))
        }
        return Result.success(clean)
    }

    fun validateExecUrl(raw: String): Result<String> {
        val clean = raw.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("Vui lòng nhập URL Google Apps Script (/exec)"))
        }
        val uri = runCatching { URI(clean) }.getOrElse {
            return Result.failure(IllegalArgumentException("Cú pháp URL không hợp lệ"))
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("URL bắt buộc dùng HTTPS"))
        }
        if (!uri.userInfo.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("URL không được chứa thông tin đăng nhập"))
        }
        val host = uri.host?.lowercase().orEmpty()
        if (host != "script.google.com") {
            return Result.failure(IllegalArgumentException("Chỉ hỗ trợ host Google Apps Script (script.google.com)"))
        }
        val path = uri.path.orEmpty()
        if (path.endsWith("/dev") || !path.startsWith("/macros/") || !path.endsWith("/exec")) {
            return Result.failure(IllegalArgumentException("Đường dẫn phải là deployment Apps Script kết thúc bằng /exec (không dùng /dev)"))
        }
        val query = uri.rawQuery.orEmpty().lowercase()
        val fragment = uri.rawFragment.orEmpty().lowercase()
        if (query.contains("token=") || query.contains("pin=") || fragment.contains("token=") || fragment.contains("pin=")) {
            return Result.failure(IllegalArgumentException("Không lưu token hoặc PIN trong URL"))
        }
        return Result.success(clean)
    }
}

class SettingsRepository(private val context: Context) {
    private object Keys {
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val EXEC_URL = stringPreferencesKey("exec_url")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val CUSTOM_TREE_URI = stringPreferencesKey("custom_tree_uri")
        val DUPLICATE_POLICY = stringPreferencesKey("duplicate_policy")
        val NOTIFY_RESULT_ENABLED = booleanPreferencesKey("notify_result_enabled")
        val BACKGROUND_TRANSFER_ENABLED = booleanPreferencesKey("background_transfer_enabled")
        val AUTO_RECONNECT_ENABLED = booleanPreferencesKey("auto_reconnect_enabled")
        val LANGUAGE_MODE = stringPreferencesKey("language_mode")
        val VIBRATE_ON_COMPLETE = booleanPreferencesKey("vibrate_on_complete")
        val HISTORY_RETENTION_DAYS = intPreferencesKey("history_retention_days")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data
        .catch { err ->
            if (err is IOException) {
                emit(emptyPreferences())
            } else {
                throw err
            }
        }
        .map { prefs ->
            val defaultName = Build.MODEL.ifBlank { "Android Device" }
            val theme = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM)
            val duplicate = runCatching {
                DuplicatePolicy.valueOf(prefs[Keys.DUPLICATE_POLICY] ?: DuplicatePolicy.RENAME.name)
            }.getOrDefault(DuplicatePolicy.RENAME)
            val language = runCatching {
                LanguageMode.valueOf(prefs[Keys.LANGUAGE_MODE] ?: LanguageMode.VI.name)
            }.getOrDefault(LanguageMode.VI)
            val retention = prefs[Keys.HISTORY_RETENTION_DAYS]?.takeIf { it in listOf(7, 30, 90) }

            UserSettings(
                deviceName = prefs[Keys.DEVICE_NAME] ?: defaultName,
                execUrl = prefs[Keys.EXEC_URL] ?: "",
                themeMode = theme,
                customTreeUri = prefs[Keys.CUSTOM_TREE_URI],
                duplicatePolicy = duplicate,
                notifyResultEnabled = prefs[Keys.NOTIFY_RESULT_ENABLED] ?: true,
                backgroundTransferEnabled = prefs[Keys.BACKGROUND_TRANSFER_ENABLED] ?: true,
                autoReconnectEnabled = prefs[Keys.AUTO_RECONNECT_ENABLED] ?: true,
                languageMode = language,
                vibrateOnComplete = prefs[Keys.VIBRATE_ON_COMPLETE] ?: false,
                historyRetentionDays = retention,
            )
        }

    suspend fun updateDeviceName(name: String): Result<String> {
        val validated = SettingsValidator.validateDeviceName(name)
        validated.onSuccess { clean ->
            context.dataStore.edit { it[Keys.DEVICE_NAME] = clean }
        }
        return validated
    }

    suspend fun updateExecUrl(url: String) {
        context.dataStore.edit { it[Keys.EXEC_URL] = url.trim() }
    }

    suspend fun updateThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun updateCustomTreeUri(uriString: String?) {
        context.dataStore.edit { prefs ->
            if (uriString.isNullOrBlank()) {
                prefs.remove(Keys.CUSTOM_TREE_URI)
            } else {
                prefs[Keys.CUSTOM_TREE_URI] = uriString
            }
        }
    }

    suspend fun updateDuplicatePolicy(policy: DuplicatePolicy) {
        context.dataStore.edit { it[Keys.DUPLICATE_POLICY] = policy.name }
    }

    suspend fun updateNotifyResultEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NOTIFY_RESULT_ENABLED] = enabled }
    }

    suspend fun updateBackgroundTransferEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BACKGROUND_TRANSFER_ENABLED] = enabled }
    }

    suspend fun updateAutoReconnectEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_RECONNECT_ENABLED] = enabled }
    }

    suspend fun updateLanguageMode(mode: LanguageMode) {
        context.dataStore.edit { it[Keys.LANGUAGE_MODE] = mode.name }
    }

    suspend fun updateVibrateOnComplete(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VIBRATE_ON_COMPLETE] = enabled }
    }

    suspend fun updateHistoryRetentionDays(days: Int?) {
        context.dataStore.edit { prefs ->
            if (days == null) {
                prefs.remove(Keys.HISTORY_RETENTION_DAYS)
            } else {
                prefs[Keys.HISTORY_RETENTION_DAYS] = days
            }
        }
    }
}
