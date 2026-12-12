package com.wifitransfer.app

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wifitransfer.app.core.protocol.AppConnectionState
import com.wifitransfer.app.data.settings.LanguageMode
import com.wifitransfer.app.ui.MainViewModel
import com.wifitransfer.app.ui.connect.ConnectScreen
import com.wifitransfer.app.ui.history.HistoryScreen
import com.wifitransfer.app.ui.home.HomeScreen
import com.wifitransfer.app.ui.receive.ReceiveScreen
import com.wifitransfer.app.ui.received.ReceivedFilesScreen
import com.wifitransfer.app.ui.send.SendScreen
import com.wifitransfer.app.ui.settings.SettingsScreen
import com.wifitransfer.app.ui.theme.WiFiTransferTheme
import com.wifitransfer.app.ui.transfer.TransferProgressScreen
import java.util.Locale

private enum class AppRoute {
    HOME,
    HISTORY,
    RECEIVED_FILES,
    CONNECT,
    SEND,
    RECEIVE,
    PROGRESS,
    SETTINGS,
}

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshRuntimePermissions()
        if (!granted) {
            viewModel.updateNotifyResultEnabled(false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        handleIncomingShareIntent(intent)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val pairingState by viewModel.pairingState.collectAsStateWithLifecycle()
            val history by viewModel.history.collectAsStateWithLifecycle()
            val stagedSendFiles by viewModel.stagedSendFiles.collectAsStateWithLifecycle()
            val sendQueue by viewModel.sendQueue.collectAsStateWithLifecycle()
            val receivedDeviceFiles by viewModel.receivedDeviceFiles.collectAsStateWithLifecycle()
            val customTreeWritable by viewModel.customTreeWritable.collectAsStateWithLifecycle()
            val hasNotificationPermission by viewModel.hasNotificationPermission.collectAsStateWithLifecycle()
            val safeCacheSizeBytes by viewModel.safeCacheSizeBytes.collectAsStateWithLifecycle()
            val outboundProgress by viewModel.outboundProgress.collectAsStateWithLifecycle()
            val inboundProgress by viewModel.inboundProgress.collectAsStateWithLifecycle()
            val pendingOffer by viewModel.pendingReceiveOffer.collectAsStateWithLifecycle()

            var currentRoute by remember { mutableStateOf(AppRoute.HOME) }
            val snackbarHostState = remember { SnackbarHostState() }

            val activityContext = this@MainActivity
            val localizedContext = remember(settings.languageMode) {
                createLocalizedContext(activityContext, settings.languageMode)
            }

            val destinationLabel = remember(settings.customTreeUri) {
                if (settings.customTreeUri.isNullOrBlank()) {
                    "Download/WiFiTransfer"
                } else {
                    "Thư mục đã chọn (SAF)"
                }
            }

            LaunchedEffect(Unit) {
                viewModel.snackbarEvents.collect { msg ->
                    snackbarHostState.showSnackbar(msg)
                }
            }

            LaunchedEffect(pairingState.connectionState) {
                if (pairingState.connectionState == AppConnectionState.CONNECTED &&
                    currentRoute == AppRoute.CONNECT
                ) {
                    currentRoute = AppRoute.HOME
                }
            }

            LaunchedEffect(pendingOffer?.id) {
                if (pendingOffer != null) {
                    currentRoute = AppRoute.RECEIVE
                }
            }

            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedContext.resources.configuration,
                LocalActivityResultRegistryOwner provides activityContext,
            ) {
                WiFiTransferTheme(themeMode = settings.themeMode) {
                    Scaffold(
                        containerColor = MaterialTheme.colorScheme.background,
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        bottomBar = {
                            if (currentRoute in listOf(AppRoute.HOME, AppRoute.HISTORY, AppRoute.RECEIVED_FILES)) {
                                NavigationBar(
                                    containerColor = MaterialTheme.colorScheme.surface,
                                ) {
                                    NavigationBarItem(
                                        selected = currentRoute == AppRoute.HOME,
                                        onClick = { currentRoute = AppRoute.HOME },
                                        icon = { Icon(Icons.Rounded.Home, contentDescription = null) },
                                        label = { Text("Trang chủ") },
                                    )
                                    NavigationBarItem(
                                        selected = currentRoute == AppRoute.HISTORY,
                                        onClick = { currentRoute = AppRoute.HISTORY },
                                        icon = { Icon(Icons.Rounded.History, contentDescription = null) },
                                        label = { Text("Lịch sử") },
                                    )
                                    NavigationBarItem(
                                        selected = currentRoute == AppRoute.RECEIVED_FILES,
                                        onClick = {
                                            viewModel.refreshReceivedFiles()
                                            currentRoute = AppRoute.RECEIVED_FILES
                                        },
                                        icon = { Icon(Icons.Rounded.Folder, contentDescription = null) },
                                        label = { Text("File đã nhận") },
                                    )
                                }
                            }
                        }
                    ) { innerPadding ->
                        when (currentRoute) {
                            AppRoute.HOME -> HomeScreen(
                                pairingState = pairingState,
                                themeMode = settings.themeMode,
                                destinationLabel = destinationLabel,
                                outboundProgress = outboundProgress,
                                inboundProgress = inboundProgress,
                                recentHistory = history,
                                onOpenConnect = {
                                    viewModel.refreshWifiStatus()
                                    currentRoute = AppRoute.CONNECT
                                },
                                onOpenSend = { currentRoute = AppRoute.SEND },
                                onOpenReceive = { currentRoute = AppRoute.RECEIVE },
                                onOpenProgress = { currentRoute = AppRoute.PROGRESS },
                                onOpenHistory = { currentRoute = AppRoute.HISTORY },
                                onOpenSettings = {
                                    viewModel.refreshRuntimePermissions()
                                    currentRoute = AppRoute.SETTINGS
                                },
                                onDisconnect = { viewModel.cancelPairingOrDisconnect() },
                                modifier = Modifier.padding(innerPadding),
                            )
                            AppRoute.HISTORY -> HistoryScreen(
                                items = history,
                                isUriAvailable = viewModel::isHistoryUriAvailable,
                                onOpenFile = viewModel::openHistoryFile,
                                onShareFile = viewModel::shareHistoryFile,
                                onRetrySend = { item ->
                                    viewModel.retryHistorySend(item)
                                    currentRoute = AppRoute.PROGRESS
                                },
                                onDeleteEntry = viewModel::deleteHistoryEntry,
                                onClearAllHistory = viewModel::clearAllHistory,
                                modifier = Modifier.padding(innerPadding),
                            )
                            AppRoute.RECEIVED_FILES -> ReceivedFilesScreen(
                                files = receivedDeviceFiles,
                                folderSubtitle = if (settings.customTreeUri.isNullOrBlank()) {
                                    "Bộ nhớ trong / Download"
                                } else {
                                    "Thư mục SAF tùy chỉnh"
                                },
                                onOpenMyFiles = viewModel::openMyFilesDownloads,
                                onOpenFile = viewModel::openFileUri,
                                onShareFile = viewModel::shareFileUri,
                                onDeletePhysicalFile = viewModel::deleteReceivedPhysicalFile,
                                modifier = Modifier.padding(innerPadding),
                            )
                            AppRoute.CONNECT -> ConnectScreen(
                                initialExecUrl = settings.execUrl,
                                pairingState = pairingState,
                                onJoinByPin = viewModel::joinWithPin,
                                onJoinByQr = viewModel::joinWithQrPayload,
                                onCancel = viewModel::cancelPairingOrDisconnect,
                                onBack = { currentRoute = AppRoute.HOME },
                            )
                            AppRoute.SEND -> SendScreen(
                                peerName = pairingState.peerName,
                                stagedFiles = stagedSendFiles,
                                isConnected = pairingState.connectionState == AppConnectionState.CONNECTED,
                                onFilesPicked = viewModel::stageFilesFromPicker,
                                onRemoveFile = viewModel::removeStagedFile,
                                onClearAll = viewModel::clearStagedFiles,
                                onSendFiles = {
                                    if (viewModel.confirmSendStagedFiles()) {
                                        currentRoute = AppRoute.PROGRESS
                                    }
                                },
                                onBack = { currentRoute = AppRoute.HOME },
                            )
                            AppRoute.RECEIVE -> ReceiveScreen(
                                deviceName = settings.deviceName,
                                destinationLabel = destinationLabel,
                                isCustomTreeWritable = customTreeWritable,
                                pendingOffer = pendingOffer,
                                onChangeFolder = viewModel::updateCustomTreeUri,
                                onAccept = {
                                    viewModel.respondToIncomingOffer(true)
                                    currentRoute = AppRoute.PROGRESS
                                },
                                onReject = {
                                    viewModel.respondToIncomingOffer(false)
                                    currentRoute = AppRoute.HOME
                                },
                                onBack = { currentRoute = AppRoute.HOME },
                            )
                            AppRoute.PROGRESS -> TransferProgressScreen(
                                outboundProgress = outboundProgress,
                                inboundProgress = inboundProgress,
                                sendQueue = sendQueue,
                                onCancelOutbound = viewModel::cancelOutbound,
                                onCancelInbound = viewModel::cancelInbound,
                                onOpenSavedFile = viewModel::openFileUri,
                                onBack = { currentRoute = AppRoute.HOME },
                            )
                            AppRoute.SETTINGS -> SettingsScreen(
                                settings = settings,
                                isWifiConnected = pairingState.isWifiConnected,
                                isCustomTreeWritable = customTreeWritable,
                                hasNotificationPermission = hasNotificationPermission,
                                hasActiveTransferOrSession = viewModel.hasActiveTransferOrSession(),
                                hasActiveTransferOnly = viewModel.hasActiveTransferOnly(),
                                historyCount = history.size,
                                safeCacheSizeBytes = safeCacheSizeBytes,
                                onUpdateDeviceName = viewModel::updateDeviceName,
                                onValidateExecUrl = viewModel::validateExecUrlDraft,
                                onUpdateExecUrl = viewModel::updateExecUrl,
                                onUpdateThemeMode = viewModel::updateThemeMode,
                                onUpdateLanguageMode = viewModel::updateLanguageMode,
                                onUpdateCustomTreeUri = viewModel::updateCustomTreeUri,
                                onUpdateDuplicatePolicy = viewModel::updateDuplicatePolicy,
                                onUpdateNotifyResultEnabled = viewModel::updateNotifyResultEnabled,
                                onUpdateBackgroundTransferEnabled = viewModel::updateBackgroundTransferEnabled,
                                onUpdateAutoReconnectEnabled = viewModel::updateAutoReconnectEnabled,
                                onUpdateVibrateOnComplete = viewModel::updateVibrateOnComplete,
                                onCountHistoryOlderThanDays = viewModel::countHistoryOlderThanDays,
                                onUpdateHistoryRetentionDays = viewModel::updateHistoryRetentionDays,
                                onClearAllHistory = viewModel::clearAllHistory,
                                onClearSafeCache = viewModel::clearSafeCache,
                                onOpenNotificationSettings = viewModel::openAppNotificationSettings,
                                onBack = { currentRoute = AppRoute.HOME },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshRuntimePermissions()
    }

    override fun onStop() {
        viewModel.onAppMovedToBackground(isChangingConfigurations)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun createLocalizedContext(base: Context, mode: LanguageMode): Context {
        val locales = base.resources.configuration.locales
        val systemLocale = if (!locales.isEmpty) locales[0] else Locale.getDefault()
        val locale = when (mode) {
            LanguageMode.VI -> Locale("vi", "VN")
            LanguageMode.EN -> Locale.ENGLISH
            LanguageMode.SYSTEM -> systemLocale
        }
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        val configContext = base.createConfigurationContext(config)
        return LocalizedContextWrapper(base, configContext.resources)
    }

    private class LocalizedContextWrapper(
        base: Context,
        private val localizedResources: Resources,
    ) : ContextWrapper(base) {
        override fun getResources(): Resources = localizedResources
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        val uris = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (uri != null) uris.add(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val list = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                if (list != null) uris.addAll(list)
            }
        }
        if (uris.isNotEmpty()) {
            viewModel.enqueueFiles(uris)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
