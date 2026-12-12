package com.wifitransfer.app.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wifitransfer.app.AppContainer
import com.wifitransfer.app.WiFiTransferApp
import com.wifitransfer.app.core.protocol.AppConnectionState
import com.wifitransfer.app.core.protocol.RoomState
import com.wifitransfer.app.core.protocol.WftConstants
import com.wifitransfer.app.core.protocol.WftProtocolParser
import com.wifitransfer.app.core.transfer.PendingReceiveOffer
import com.wifitransfer.app.core.transfer.QueuedSendFile
import com.wifitransfer.app.core.transfer.TransferProgressState
import com.wifitransfer.app.core.webrtc.WebRtcChannelState
import com.wifitransfer.app.data.history.TransferHistoryEntity
import com.wifitransfer.app.data.settings.DuplicatePolicy
import com.wifitransfer.app.data.settings.LanguageMode
import com.wifitransfer.app.data.settings.SettingsValidator
import com.wifitransfer.app.data.settings.ThemeMode
import com.wifitransfer.app.data.settings.UserSettings
import com.wifitransfer.app.data.signaling.SignalingException
import com.wifitransfer.app.data.storage.ReceivedDeviceFile
import com.wifitransfer.app.service.TransferService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PairingUiState(
    val connectionState: AppConnectionState = AppConnectionState.IDLE,
    val isWifiConnected: Boolean = true,
    val peerName: String? = null,
    val roomId: String? = null,
    val statusDetail: String = "Chưa ghép nối với laptop",
    val errorActionMessage: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val container: AppContainer = (application as WiFiTransferApp).container

    val settings: StateFlow<UserSettings> = container.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    val history: StateFlow<List<TransferHistoryEntity>> = container.historyRepository.historyFlow
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val sendQueue: StateFlow<List<QueuedSendFile>> = container.transferEngine.sendQueue
    val outboundProgress: StateFlow<TransferProgressState?> = container.transferEngine.outboundProgress
    val inboundProgress: StateFlow<TransferProgressState?> = container.transferEngine.inboundProgress
    val pendingReceiveOffer: StateFlow<PendingReceiveOffer?> = container.transferEngine.pendingReceiveOffer

    private val _stagedSendFiles = MutableStateFlow<List<QueuedSendFile>>(emptyList())
    val stagedSendFiles: StateFlow<List<QueuedSendFile>> = _stagedSendFiles.asStateFlow()

    private val _receivedDeviceFiles = MutableStateFlow<List<ReceivedDeviceFile>>(emptyList())
    val receivedDeviceFiles: StateFlow<List<ReceivedDeviceFile>> = _receivedDeviceFiles.asStateFlow()

    private val _customTreeWritable = MutableStateFlow(true)
    val customTreeWritable: StateFlow<Boolean> = _customTreeWritable.asStateFlow()

    private val _hasNotificationPermission = MutableStateFlow(
        TransferService.hasNotificationPermission(application)
    )
    val hasNotificationPermission: StateFlow<Boolean> = _hasNotificationPermission.asStateFlow()

    private val _safeCacheSizeBytes = MutableStateFlow(0L)
    val safeCacheSizeBytes: StateFlow<Long> = _safeCacheSizeBytes.asStateFlow()

    private val _pairingState = MutableStateFlow(
        PairingUiState(isWifiConnected = container.webRtcClient.isWifiConnected())
    )
    val pairingState: StateFlow<PairingUiState> = _pairingState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>()
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    private var activeExecUrl: String? = null
    private var activeRoomId: String? = null
    private var activeGuestToken: String? = null
    private var pollingJob: Job? = null
    private var manualDisconnectRequested = false

    private var lastNotificationUpdateMs = 0L
    private var lastNotifiedOutboundFinishId: String? = null
    private var lastNotifiedInboundFinishId: String? = null
    private var activeTransferAllowsBackground = true

    init {
        viewModelScope.launch {
            container.webRtcClient.channelState.collect { channelState ->
                when (channelState) {
                    WebRtcChannelState.OPEN -> {
                        pollingJob?.cancel()
                        manualDisconnectRequested = false
                        _pairingState.value = _pairingState.value.copy(
                            connectionState = AppConnectionState.CONNECTED,
                            statusDetail = "Đã kết nối P2P nội mạng",
                            errorActionMessage = null,
                        )
                        val currentSettings = settings.value
                        val customTree = currentSettings.customTreeUri?.let { Uri.parse(it) }
                        container.transferEngine.startSession(
                            deviceName = currentSettings.deviceName,
                            customTreeUri = customTree,
                            duplicatePolicy = currentSettings.duplicatePolicy,
                        )
                    }
                    WebRtcChannelState.FAILED -> {
                        pollingJob?.cancel()
                        TransferService.stop(getApplication())
                        val reconnectNote = if (!manualDisconnectRequested && settings.value.autoReconnectEnabled) {
                            " Mất kết nối P2P; giao thức WFT/1 chưa hỗ trợ tự nối lại phiên cũ — vui lòng tạo mã ghép mới."
                        } else {
                            ""
                        }
                        _pairingState.value = _pairingState.value.copy(
                            connectionState = AppConnectionState.DISCONNECTED,
                            statusDetail = "Lỗi kết nối P2P",
                            errorActionMessage = (container.webRtcClient.lastError.value
                                ?: "Không thể thiết lập kênh WebRTC nội mạng. Kiểm tra cùng Wi-Fi, tắt VPN hoặc AP isolation.") + reconnectNote,
                        )
                    }
                    WebRtcChannelState.CLOSED -> {
                        if (_pairingState.value.connectionState == AppConnectionState.CONNECTED) {
                            TransferService.stop(getApplication())
                            container.transferEngine.stopSession()
                            val msg = if (!manualDisconnectRequested && settings.value.autoReconnectEnabled) {
                                "Phiên WebRTC đã đóng. Giao thức WFT/1 không hỗ trợ tự phát lại phiên cũ — hãy tạo mã mới để tiếp tục."
                            } else {
                                null
                            }
                            _pairingState.value = _pairingState.value.copy(
                                connectionState = AppConnectionState.DISCONNECTED,
                                statusDetail = "Kết nối đã đóng",
                                errorActionMessage = msg,
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }

        viewModelScope.launch {
            outboundProgress.collect { progress ->
                updateForegroundNotification(progress, inboundProgress.value)
                if (progress?.isFinished == true && progress.id != lastNotifiedOutboundFinishId) {
                    lastNotifiedOutboundFinishId = progress.id
                    notifyTransferCompletion(progress, isOutbound = true)
                    refreshCacheSize()
                }
            }
        }

        viewModelScope.launch {
            inboundProgress.collect { progress ->
                updateForegroundNotification(outboundProgress.value, progress)
                if (progress?.isFinished == true && progress.id != lastNotifiedInboundFinishId) {
                    lastNotifiedInboundFinishId = progress.id
                    notifyTransferCompletion(progress, isOutbound = false)
                    if (progress.isSuccess) {
                        refreshReceivedFiles()
                    }
                    refreshCacheSize()
                }
            }
        }

        viewModelScope.launch {
            settings.collect { latest ->
                val treeUri = latest.customTreeUri?.let { Uri.parse(it) }
                container.transferEngine.updateReceivePolicy(treeUri, latest.duplicatePolicy)
                refreshReceivedFiles()
                latest.historyRetentionDays?.let { days ->
                    pruneHistoryOlderThan(days, showNotice = false)
                }
            }
        }

        refreshCacheSize()
    }

    private fun updateForegroundNotification(
        outbound: TransferProgressState?,
        inbound: TransferProgressState?,
    ) {
        val active = listOfNotNull(outbound, inbound).firstOrNull { !it.isFinished }
        val appContext = getApplication<Application>()
        if (active != null) {
            val now = System.currentTimeMillis()
            if (now - lastNotificationUpdateMs >= 900L || active.ackedBytes == 0L) {
                lastNotificationUpdateMs = now
                val pct = if (active.totalBytes > 0) {
                    ((active.ackedBytes * 100L) / active.totalBytes).toInt().coerceIn(0, 100)
                } else 100
                TransferService.updateProgress(appContext, "${active.fileName} ($pct%)", pct)
            }
        } else if (outbound?.isFinished == true || inbound?.isFinished == true) {
            TransferService.stop(appContext)
        }
    }

    private fun notifyTransferCompletion(progress: TransferProgressState, isOutbound: Boolean) {
        val currentSettings = settings.value
        val app = getApplication<Application>()
        if (currentSettings.notifyResultEnabled) {
            val title = when {
                progress.isSuccess && isOutbound -> "Đã gửi file thành công"
                progress.isSuccess -> "Đã nhận file thành công"
                else -> "Truyền file không hoàn tất"
            }
            val body = if (progress.isSuccess) {
                "${progress.fileName} · ${progress.statusText}"
            } else {
                "${progress.fileName}: ${progress.errorMessage ?: progress.statusText}"
            }
            TransferService.postResultNotification(
                context = app,
                title = title,
                message = body,
                isSuccess = progress.isSuccess,
            )
        }
        if (currentSettings.vibrateOnComplete) {
            triggerCompletionVibration(app)
        }
    }

    private fun triggerCompletionVibration(context: Context) {
        runCatching {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (audioManager != null && audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT) {
                return
            }
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                vibrator.vibrate(VibrationEffect.createOneShot(90L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    fun hasActiveTransferOrSession(): Boolean {
        val state = _pairingState.value.connectionState
        val activeOut = outboundProgress.value?.let { !it.isFinished } == true
        val activeIn = inboundProgress.value?.let { !it.isFinished } == true
        return state in listOf(
            AppConnectionState.PAIRING,
            AppConnectionState.CONNECTING,
            AppConnectionState.CONNECTED,
        ) || activeOut || activeIn
    }

    fun hasActiveTransferOnly(): Boolean {
        val activeOut = outboundProgress.value?.let { !it.isFinished } == true
        val activeIn = inboundProgress.value?.let { !it.isFinished } == true
        return activeOut || activeIn
    }

    fun onAppMovedToBackground(isChangingConfigurations: Boolean) {
        if (isChangingConfigurations) return
        if (hasActiveTransferOnly() && !activeTransferAllowsBackground) {
            container.transferEngine.cancelOutbound()
            container.transferEngine.cancelInbound()
            TransferService.stop(getApplication())
            viewModelScope.launch {
                _snackbarEvents.emit("Đã hủy truyền file vì cài đặt chạy nền đang tắt")
            }
        }
    }

    fun refreshRuntimePermissions() {
        refreshWifiStatus()
        _hasNotificationPermission.value = TransferService.hasNotificationPermission(getApplication())
        refreshReceivedFiles()
        refreshCacheSize()
    }

    fun refreshWifiStatus() {
        val ok = container.webRtcClient.isWifiConnected()
        _pairingState.value = _pairingState.value.copy(isWifiConnected = ok)
    }

    fun refreshReceivedFiles() {
        viewModelScope.launch {
            val treeUri = settings.value.customTreeUri?.let { Uri.parse(it) }
            _customTreeWritable.value = container.storageRepository.canWriteCustomTree(treeUri)
            _receivedDeviceFiles.value = container.storageRepository.listReceivedFiles(treeUri)
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch {
            _safeCacheSizeBytes.value = container.storageRepository.getSafeCacheSizeBytes()
        }
    }

    fun isHistoryUriAvailable(uriString: String?): Boolean {
        return container.storageRepository.isUriReadable(uriString)
    }

    fun joinWithPin(execUrl: String, pin: String) {
        manualDisconnectRequested = false
        if (!container.webRtcClient.isWifiConnected()) {
            _pairingState.value = _pairingState.value.copy(
                isWifiConnected = false,
                errorActionMessage = "Thiết bị chưa bật Wi-Fi. Hãy kết nối cùng mạng Wi-Fi với laptop.",
            )
            return
        }
        val urlValidation = SettingsValidator.validateExecUrl(execUrl)
        if (urlValidation.isFailure) {
            _pairingState.value = _pairingState.value.copy(
                errorActionMessage = urlValidation.exceptionOrNull()?.message
                    ?: "Vui lòng cấu hình URL Apps Script (/exec) hợp lệ.",
            )
            return
        }
        if (!WftProtocolParser.isValidPin(pin)) {
            _pairingState.value = _pairingState.value.copy(
                errorActionMessage = "Mã PIN phải gồm đúng 6 chữ số.",
            )
            return
        }
        val cleanUrl = urlValidation.getOrThrow()
        viewModelScope.launch {
            container.settingsRepository.updateExecUrl(cleanUrl)
            startJoinFlow(execUrl = cleanUrl, pin = pin.trim(), roomId = null, joinSecret = null)
        }
    }

    fun joinWithQrPayload(rawQr: String) {
        manualDisconnectRequested = false
        if (!container.webRtcClient.isWifiConnected()) {
            _pairingState.value = _pairingState.value.copy(
                isWifiConnected = false,
                errorActionMessage = "Thiết bị chưa bật Wi-Fi. Hãy kết nối cùng mạng Wi-Fi với laptop.",
            )
            return
        }
        val parsed = WftProtocolParser.parseQrPayload(rawQr, settings.value.execUrl).getOrElse { err ->
            _pairingState.value = _pairingState.value.copy(
                errorActionMessage = err.message ?: "Mã QR không hợp lệ",
            )
            return
        }
        viewModelScope.launch {
            container.settingsRepository.updateExecUrl(parsed.url)
            startJoinFlow(
                execUrl = parsed.url,
                pin = null,
                roomId = parsed.roomId,
                joinSecret = parsed.joinSecret,
            )
        }
    }

    private suspend fun startJoinFlow(
        execUrl: String,
        pin: String?,
        roomId: String?,
        joinSecret: String?,
    ) {
        pollingJob?.cancel()
        val guestToken = WftProtocolParser.generateSecureTokenBase64Url(24)
        activeExecUrl = execUrl
        activeGuestToken = guestToken

        _pairingState.value = _pairingState.value.copy(
            connectionState = AppConnectionState.PAIRING,
            isWifiConnected = true,
            statusDetail = "Đang gửi yêu cầu ghép nối...",
            errorActionMessage = null,
        )

        val deviceName = settings.value.deviceName
        val joinResult = if (roomId != null && joinSecret != null) {
            container.signalingClient.joinByQr(execUrl, roomId, joinSecret, guestToken, deviceName)
        } else {
            container.signalingClient.joinByPin(execUrl, pin.orEmpty(), guestToken, deviceName)
        }

        val joined = joinResult.getOrElse { err ->
            val friendly = mapSignalingError(err)
            _pairingState.value = _pairingState.value.copy(
                connectionState = AppConnectionState.DISCONNECTED,
                statusDetail = "Ghép nối thất bại",
                errorActionMessage = friendly,
            )
            return
        }

        activeRoomId = joined.roomId
        _pairingState.value = _pairingState.value.copy(
            connectionState = AppConnectionState.PAIRING,
            roomId = joined.roomId,
            statusDetail = "Đang đợi laptop chấp thuận ghép nối...",
        )

        startPollingLoop(execUrl, joined.roomId, guestToken)
    }

    private fun startPollingLoop(execUrl: String, roomId: String, guestToken: String) {
        pollingJob = viewModelScope.launch {
            var afterSeq = 0
            var backoffMs = WftConstants.POLL_BASE_INTERVAL_MS
            var answerSent = false

            while (true) {
                if (!container.webRtcClient.isWifiConnected()) {
                    _pairingState.value = _pairingState.value.copy(isWifiConnected = false)
                    if (!settings.value.autoReconnectEnabled) {
                        _pairingState.value = _pairingState.value.copy(
                            connectionState = AppConnectionState.DISCONNECTED,
                            statusDetail = "Mất Wi-Fi khi đang ghép nối",
                            errorActionMessage = "Kết nối Wi-Fi bị ngắt. Hãy kết nối lại Wi-Fi và tạo mã mới.",
                        )
                        break
                    }
                    _pairingState.value = _pairingState.value.copy(
                        statusDetail = "Mất Wi-Fi tạm thời — đang thử nối lại khi phiên còn hạn...",
                    )
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(WftConstants.POLL_MAX_BACKOFF_MS)
                    continue
                }
                _pairingState.value = _pairingState.value.copy(isWifiConnected = true)

                val res = container.signalingClient.poll(execUrl, roomId, guestToken, afterSeq)
                if (res.isFailure) {
                    val err = res.exceptionOrNull()
                    if (err is SignalingException && err.code in listOf("EXPIRED", "UNAUTHORIZED", "INVALID_STATE")) {
                        _pairingState.value = _pairingState.value.copy(
                            connectionState = AppConnectionState.DISCONNECTED,
                            statusDetail = "Phòng đã hết hạn hoặc bị đóng",
                            errorActionMessage = mapSignalingError(err),
                        )
                        break
                    }
                    if (!settings.value.autoReconnectEnabled) {
                        _pairingState.value = _pairingState.value.copy(
                            connectionState = AppConnectionState.DISCONNECTED,
                            statusDetail = "Mất kết nối signaling",
                            errorActionMessage = err?.message ?: "Không thể kết nối lại vì Tự động kết nối lại đang tắt.",
                        )
                        break
                    }
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(WftConstants.POLL_MAX_BACKOFF_MS)
                    continue
                }

                backoffMs = WftConstants.POLL_BASE_INTERVAL_MS
                val poll = res.getOrThrow()

                when (poll.state) {
                    RoomState.REJECTED, RoomState.EXPIRED, RoomState.CLOSED -> {
                        _pairingState.value = _pairingState.value.copy(
                            connectionState = AppConnectionState.DISCONNECTED,
                            statusDetail = when (poll.state) {
                                RoomState.REJECTED -> "Laptop đã từ chối ghép nối"
                                RoomState.EXPIRED -> "Mã ghép nối đã hết hạn"
                                else -> "Phòng ghép nối đã đóng"
                            },
                            errorActionMessage = "Vui lòng tạo phiên mới trên laptop và thử lại.",
                        )
                        break
                    }
                    RoomState.APPROVED -> {
                        _pairingState.value = _pairingState.value.copy(
                            connectionState = AppConnectionState.CONNECTING,
                            peerName = poll.peerName ?: "Laptop",
                            statusDetail = "Laptop đã xác nhận, đang kết nối WebRTC...",
                        )
                    }
                    else -> Unit
                }

                for (signal in poll.signals) {
                    if (signal.seq > afterSeq) {
                        if (signal.type == "offer" && !answerSent) {
                            val answerRes = container.webRtcClient.acceptOfferAndCreateAnswer(signal.sdp)
                            if (answerRes.isFailure) {
                                _pairingState.value = _pairingState.value.copy(
                                    connectionState = AppConnectionState.DISCONNECTED,
                                    statusDetail = "Không tạo được kết nối P2P",
                                    errorActionMessage = answerRes.exceptionOrNull()?.message,
                                )
                                return@launch
                            }
                            val answerSdp = answerRes.getOrThrow()
                            val sendRes = container.signalingClient.sendAnswer(
                                execUrl,
                                roomId,
                                guestToken,
                                answerSdp
                            )
                            if (sendRes.isFailure) {
                                _pairingState.value = _pairingState.value.copy(
                                    connectionState = AppConnectionState.DISCONNECTED,
                                    statusDetail = "Gửi SDP answer thất bại",
                                    errorActionMessage = mapSignalingError(sendRes.exceptionOrNull()!!),
                                )
                                return@launch
                            }
                            answerSent = true
                            afterSeq = signal.seq

                            val opened = container.webRtcClient.awaitDataChannelOpen()
                            if (!opened) {
                                _pairingState.value = _pairingState.value.copy(
                                    connectionState = AppConnectionState.DISCONNECTED,
                                    statusDetail = "Quá thời gian mở DataChannel (30s)",
                                    errorActionMessage = "Hai thiết bị không nối được P2P trực tiếp. Hãy kiểm tra cùng Wi-Fi, tắt VPN hoặc Guest Wi-Fi/AP isolation.",
                                )
                            }
                            return@launch
                        }
                        afterSeq = signal.seq
                    }
                }

                delay(WftConstants.POLL_BASE_INTERVAL_MS)
            }
        }
    }

    fun cancelPairingOrDisconnect() {
        manualDisconnectRequested = true
        pollingJob?.cancel()
        val url = activeExecUrl
        val roomId = activeRoomId
        val token = activeGuestToken
        if (url != null && roomId != null && token != null) {
            viewModelScope.launch {
                container.signalingClient.closeRoom(url, roomId, token)
            }
        }
        container.transferEngine.stopSession()
        container.webRtcClient.closeConnectionOnly()
        TransferService.stop(getApplication())
        _pairingState.value = PairingUiState(
            connectionState = AppConnectionState.IDLE,
            isWifiConnected = container.webRtcClient.isWifiConnected(),
            statusDetail = "Đã ngắt kết nối",
        )
    }

    fun stageFilesFromPicker(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val inspected = container.storageRepository.inspectSelectedUris(uris)
            if (inspected.isEmpty()) {
                _snackbarEvents.emit("Không đọc được file đã chọn")
                return@launch
            }
            _stagedSendFiles.update { current ->
                val existingUris = current.map { it.uri.toString() }.toSet()
                current + inspected.filterNot { it.uri.toString() in existingUris }
            }
        }
    }

    fun removeStagedFile(id: String) {
        _stagedSendFiles.update { list -> list.filterNot { it.id == id } }
    }

    fun clearStagedFiles() {
        _stagedSendFiles.value = emptyList()
    }

    fun confirmSendStagedFiles(): Boolean {
        val toSend = _stagedSendFiles.value
        if (toSend.isEmpty() || _pairingState.value.connectionState != AppConnectionState.CONNECTED) {
            return false
        }
        activeTransferAllowsBackground = settings.value.backgroundTransferEnabled
        _stagedSendFiles.value = emptyList()
        container.transferEngine.enqueueSendFiles(toSend)
        return true
    }

    fun enqueueFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val inspected = container.storageRepository.inspectSelectedUris(uris)
            if (inspected.isEmpty()) {
                _snackbarEvents.emit("Không đọc được file đã chọn")
                return@launch
            }
            if (_pairingState.value.connectionState == AppConnectionState.CONNECTED) {
                activeTransferAllowsBackground = settings.value.backgroundTransferEnabled
                container.transferEngine.enqueueSendFiles(inspected)
                _snackbarEvents.emit("Đã thêm ${inspected.size} file vào hàng đợi gửi")
            } else {
                _stagedSendFiles.update { it + inspected }
                _snackbarEvents.emit("Đã chọn ${inspected.size} file (chờ kết nối để gửi)")
            }
        }
    }

    fun removeQueuedFile(id: String) = container.transferEngine.removeQueuedFile(id)

    fun respondToIncomingOffer(accept: Boolean) {
        if (accept) {
            activeTransferAllowsBackground = settings.value.backgroundTransferEnabled
        }
        container.transferEngine.respondToIncomingOffer(accept)
    }

    fun cancelOutbound() = container.transferEngine.cancelOutbound()
    fun cancelInbound() = container.transferEngine.cancelInbound()

    fun openFileUri(uri: Uri, mimeType: String) {
        val intent = container.storageRepository.openFileIntent(uri, mimeType)
        runCatching { getApplication<Application>().startActivity(intent) }
            .onFailure {
                viewModelScope.launch { _snackbarEvents.emit("Không tìm thấy ứng dụng để mở file này") }
            }
    }

    fun shareFileUri(uri: Uri, mimeType: String, fileName: String) {
        val intent = container.storageRepository.shareFileIntent(uri, mimeType, fileName)
        runCatching { getApplication<Application>().startActivity(intent) }
            .onFailure {
                viewModelScope.launch { _snackbarEvents.emit("Không thể chia sẻ file này") }
            }
    }

    fun openMyFilesDownloads() {
        val app = getApplication<Application>()
        val downloadsIntent = container.storageRepository.openDownloadsFolderIntent()
        val opened = runCatching { app.startActivity(downloadsIntent) }.isSuccess
        if (!opened) {
            val firstFile = _receivedDeviceFiles.value.firstOrNull()
            if (firstFile != null) {
                openFileUri(firstFile.uri, firstFile.mimeType)
            } else {
                viewModelScope.launch { _snackbarEvents.emit("Chưa có file trong Download/WiFiTransfer") }
            }
        }
    }

    fun openAppNotificationSettings() {
        val app = getApplication<Application>()
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(intent) }
    }

    fun openHistoryFile(item: TransferHistoryEntity) {
        val uriStr = item.savedUri ?: return
        if (!isHistoryUriAvailable(uriStr)) {
            viewModelScope.launch { _snackbarEvents.emit("File gốc đã bị xóa hoặc quyền URI đã hết hạn") }
            return
        }
        openFileUri(Uri.parse(uriStr), item.mimeType)
    }

    fun shareHistoryFile(item: TransferHistoryEntity) {
        val uriStr = item.savedUri ?: return
        if (!isHistoryUriAvailable(uriStr)) {
            viewModelScope.launch { _snackbarEvents.emit("File gốc không còn khả dụng để chia sẻ") }
            return
        }
        shareFileUri(Uri.parse(uriStr), item.mimeType, item.fileName)
    }

    fun retryHistorySend(item: TransferHistoryEntity) {
        val uriStr = item.savedUri ?: return
        if (_pairingState.value.connectionState != AppConnectionState.CONNECTED) {
            viewModelScope.launch { _snackbarEvents.emit("Cần kết nối với laptop để gửi lại") }
            return
        }
        if (!isHistoryUriAvailable(uriStr)) {
            viewModelScope.launch { _snackbarEvents.emit("File gốc không còn khả dụng") }
            return
        }
        enqueueFiles(listOf(Uri.parse(uriStr)))
    }

    fun deleteHistoryEntry(id: String) {
        viewModelScope.launch {
            container.historyRepository.deleteEntry(id)
            _snackbarEvents.emit("Đã xóa mục khỏi lịch sử (file gốc vẫn được giữ)")
        }
    }

    fun clearAllHistory() {
        if (hasActiveTransferOnly()) {
            viewModelScope.launch { _snackbarEvents.emit("Không thể xóa lịch sử khi đang có phiên truyền") }
            return
        }
        viewModelScope.launch {
            container.historyRepository.clearHistory()
            _snackbarEvents.emit("Đã xóa toàn bộ bản ghi lịch sử (file gốc vẫn được giữ)")
        }
    }

    suspend fun countHistoryOlderThanDays(days: Int): Int {
        val cutoff = System.currentTimeMillis() - (days.toLong() * 24L * 60L * 60L * 1000L)
        return container.historyRepository.countOlderThan(cutoff)
    }

    fun updateHistoryRetentionDays(days: Int?) {
        viewModelScope.launch {
            container.settingsRepository.updateHistoryRetentionDays(days)
            if (days != null) {
                pruneHistoryOlderThan(days, showNotice = true)
            } else {
                _snackbarEvents.emit("Đã đặt lưu lịch sử không giới hạn")
            }
        }
    }

    private suspend fun pruneHistoryOlderThan(days: Int, showNotice: Boolean) {
        val cutoff = System.currentTimeMillis() - (days.toLong() * 24L * 60L * 60L * 1000L)
        val deleted = container.historyRepository.deleteOlderThan(cutoff)
        if (showNotice && deleted > 0) {
            _snackbarEvents.emit("Đã dọn $deleted bản ghi lịch sử cũ hơn $days ngày")
        }
    }

    fun clearSafeCache() {
        if (hasActiveTransferOnly()) {
            viewModelScope.launch { _snackbarEvents.emit("Đang truyền file — chưa thể dọn bộ nhớ đệm") }
            return
        }
        viewModelScope.launch {
            container.storageRepository.clearSafeCache(activeTransferInProgress = false)
            refreshCacheSize()
            _snackbarEvents.emit("Đã dọn dữ liệu tạm trong bộ nhớ đệm")
        }
    }

    fun deleteReceivedPhysicalFile(file: ReceivedDeviceFile) {
        viewModelScope.launch {
            val ok = container.storageRepository.deletePhysicalFile(file.uri)
            refreshReceivedFiles()
            _snackbarEvents.emit(if (ok) "Đã xóa file ${file.name}" else "Không thể xóa file này")
        }
    }

    fun updateDeviceName(name: String, onValidationError: (String) -> Unit = {}, onSaved: () -> Unit = {}) {
        val validated = SettingsValidator.validateDeviceName(name)
        if (validated.isFailure) {
            onValidationError(validated.exceptionOrNull()?.message ?: "Tên thiết bị không hợp lệ")
            return
        }
        viewModelScope.launch {
            container.settingsRepository.updateDeviceName(validated.getOrThrow())
            _snackbarEvents.emit("Đã lưu tên thiết bị (áp dụng ở lần ghép nối kế tiếp)")
            onSaved()
        }
    }

    fun validateExecUrlDraft(url: String): Result<String> {
        return SettingsValidator.validateExecUrl(url)
    }

    fun updateExecUrl(url: String, onValidationError: (String) -> Unit = {}, onSaved: () -> Unit = {}) {
        if (hasActiveTransferOrSession()) {
            onValidationError("Vui lòng ngắt kết nối hoặc hoàn tất phiên truyền trước khi đổi địa chỉ Web App.")
            return
        }
        val validated = SettingsValidator.validateExecUrl(url)
        if (validated.isFailure) {
            onValidationError(validated.exceptionOrNull()?.message ?: "URL không hợp lệ")
            return
        }
        viewModelScope.launch {
            container.settingsRepository.updateExecUrl(validated.getOrThrow())
            _snackbarEvents.emit("Đã lưu địa chỉ Web App (/exec)")
            onSaved()
        }
    }

    fun updateThemeMode(mode: ThemeMode) {
        viewModelScope.launch { container.settingsRepository.updateThemeMode(mode) }
    }

    fun updateLanguageMode(mode: LanguageMode) {
        viewModelScope.launch { container.settingsRepository.updateLanguageMode(mode) }
    }

    fun updateDuplicatePolicy(policy: DuplicatePolicy) {
        viewModelScope.launch {
            container.settingsRepository.updateDuplicatePolicy(policy)
            _snackbarEvents.emit("Đã cập nhật xử lý file trùng tên (áp dụng từ file kế tiếp)")
        }
    }

    fun updateNotifyResultEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.updateNotifyResultEnabled(enabled)
            _hasNotificationPermission.value = TransferService.hasNotificationPermission(getApplication())
        }
    }

    fun updateBackgroundTransferEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.updateBackgroundTransferEnabled(enabled)
            _snackbarEvents.emit(
                if (enabled) "Truyền nền sẽ bật từ phiên kế tiếp" else "Từ phiên sau, truyền sẽ dừng nếu thoát app"
            )
        }
    }

    fun updateAutoReconnectEnabled(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.updateAutoReconnectEnabled(enabled) }
    }

    fun updateVibrateOnComplete(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.updateVibrateOnComplete(enabled) }
    }

    fun updateCustomTreeUri(uri: Uri?) {
        val app = getApplication<Application>()
        if (uri != null) {
            val granted = runCatching {
                app.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }.isSuccess
            val writable = container.storageRepository.canWriteCustomTree(uri)
            if (!granted && !writable) {
                viewModelScope.launch {
                    _snackbarEvents.emit("Thư mục không hỗ trợ quyền ghi bền vững; giữ nguyên thư mục cũ")
                }
                return
            }
        }
        viewModelScope.launch {
            container.settingsRepository.updateCustomTreeUri(uri?.toString())
            refreshReceivedFiles()
            _snackbarEvents.emit(
                if (uri != null) "Đã chọn thư mục lưu tùy chỉnh (áp dụng từ file tiếp theo)"
                else "Đã đặt lại lưu về Download/WiFiTransfer"
            )
        }
    }

    private fun mapSignalingError(err: Throwable): String {
        if (err !is SignalingException) return err.message ?: "Lỗi kết nối mạng"
        return when (err.code) {
            "INVALID_PAIRING" -> "Mã PIN hoặc QR không đúng."
            "EXPIRED" -> "Mã ghép nối đã hết hạn (quá 10 phút)."
            "ROOM_BUSY" -> "Phòng này đã có thiết bị Android khác tham gia."
            "RATE_LIMIT" -> "Nhập sai quá 5 lần. Vui lòng tạo phiên mới trên laptop."
            "VERSION_MISMATCH" -> "Phiên bản giao thức WFT/1 không khớp."
            else -> "${err.code}: ${err.message}"
        }
    }
}
