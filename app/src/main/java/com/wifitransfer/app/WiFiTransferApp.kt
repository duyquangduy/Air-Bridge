package com.wifitransfer.app

import android.app.Application
import android.content.Context
import com.wifitransfer.app.core.transfer.TransferEngine
import com.wifitransfer.app.core.webrtc.WebRtcClient
import com.wifitransfer.app.data.history.TransferHistoryDatabase
import com.wifitransfer.app.data.history.TransferHistoryEntity
import com.wifitransfer.app.data.history.TransferHistoryRepository
import com.wifitransfer.app.data.settings.SettingsRepository
import com.wifitransfer.app.data.signaling.SignalingClient
import com.wifitransfer.app.data.storage.FileStorageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settingsRepository = SettingsRepository(context)
    val storageRepository = FileStorageRepository(context)
    val signalingClient = SignalingClient()
    val webRtcClient = WebRtcClient(context)

    private val database = TransferHistoryDatabase.create(context)
    val historyRepository = TransferHistoryRepository(database.historyDao())

    val transferEngine = TransferEngine(
        webRtcClient = webRtcClient,
        storageRepository = storageRepository,
        onRecordHistory = { event ->
            appScope.launch {
                historyRepository.record(
                    TransferHistoryEntity(
                        id = event.id,
                        direction = event.direction.name,
                        fileName = event.fileName,
                        sizeBytes = event.sizeBytes,
                        mimeType = event.mime,
                        peerName = event.peerName,
                        status = event.status,
                        savedUri = event.savedUriString,
                        timestampMs = event.timestampMs,
                    )
                )
            }
        }
    )

    init {
        appScope.launch {
            storageRepository.cleanupOrphanPendingTransfers()
        }
    }
}

class WiFiTransferApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
