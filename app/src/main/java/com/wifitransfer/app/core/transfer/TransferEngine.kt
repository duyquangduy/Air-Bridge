package com.wifitransfer.app.core.transfer

import android.net.Uri
import com.wifitransfer.app.core.protocol.ControlMessage
import com.wifitransfer.app.core.protocol.TransferErrorCode
import com.wifitransfer.app.core.protocol.WftConstants
import com.wifitransfer.app.core.protocol.WftProtocolParser
import com.wifitransfer.app.core.webrtc.DataChannelFrame
import com.wifitransfer.app.core.webrtc.WebRtcClient
import com.wifitransfer.app.data.settings.DuplicatePolicy
import com.wifitransfer.app.data.storage.FileStorageRepository
import com.wifitransfer.app.data.storage.ReceiveTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

data class QueuedSendFile(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val name: String,
    val size: Long,
    val mime: String,
)

data class PendingReceiveOffer(
    val id: String,
    val peerName: String,
    val name: String,
    val size: Long,
    val mime: String,
    val destinationLabel: String,
    val isDuplicate: Boolean = false,
    val suggestedRename: String? = null,
    val blockedReason: String? = null,
)

data class TransferProgressState(
    val id: String,
    val direction: TransferDirection,
    val fileName: String,
    val totalBytes: Long,
    val ackedBytes: Long,
    val speedMBps: Double,
    val etaSeconds: Long,
    val statusText: String,
    val isFinished: Boolean = false,
    val isSuccess: Boolean = false,
    val errorMessage: String? = null,
    val savedUri: Uri? = null,
)

enum class TransferDirection {
    SEND,
    RECEIVE,
}

data class TransferRecordEvent(
    val id: String,
    val direction: TransferDirection,
    val fileName: String,
    val sizeBytes: Long,
    val mime: String,
    val peerName: String,
    val status: String,
    val savedUriString: String?,
    val timestampMs: Long = System.currentTimeMillis(),
)

class TransferEngine(
    private val webRtcClient: WebRtcClient,
    private val storageRepository: FileStorageRepository,
    private val onRecordHistory: (TransferRecordEvent) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _peerHello = MutableStateFlow<ControlMessage.Hello?>(null)
    val peerHello: StateFlow<ControlMessage.Hello?> = _peerHello.asStateFlow()

    private val _sendQueue = MutableStateFlow<List<QueuedSendFile>>(emptyList())
    val sendQueue: StateFlow<List<QueuedSendFile>> = _sendQueue.asStateFlow()

    private val _outboundProgress = MutableStateFlow<TransferProgressState?>(null)
    val outboundProgress: StateFlow<TransferProgressState?> = _outboundProgress.asStateFlow()

    private val _inboundProgress = MutableStateFlow<TransferProgressState?>(null)
    val inboundProgress: StateFlow<TransferProgressState?> = _inboundProgress.asStateFlow()

    private val _pendingReceiveOffer = MutableStateFlow<PendingReceiveOffer?>(null)
    val pendingReceiveOffer: StateFlow<PendingReceiveOffer?> = _pendingReceiveOffer.asStateFlow()

    private var frameLoopJob: Job? = null
    private var sendWorkerJob: Job? = null
    private var receiveConsumerJob: Job? = null

    private var activeSendId: String? = null
    private var sendSentBytes: Long = 0L
    private var sendAckedBytes: Long = 0L
    private var sendCancelled = false
    private var sendAcceptDeferred: CompletableDeferred<Boolean>? = null
    private var sendRejectReason: String? = null
    private var sendDoneDeferred: CompletableDeferred<Result<Unit>>? = null
    private var sendAbortAckDeferred: CompletableDeferred<Unit>? = null
    private var lastOutboundActivityMs: Long = 0L

    private var activeReceiveId: String? = null
    private var activeReceiveMeta: ControlMessage.Offer? = null
    private var receiveTarget: ReceiveTarget? = null
    private var receiveOutStream: OutputStream? = null
    private var receiveDigest: MessageDigest? = null
    private var receiveBytesWritten: Long = 0L
    private var receiveLastAckSent: Long = 0L
    private var receivePendingUserDecision: CompletableDeferred<Boolean>? = null
    private var receiveChunkChannel: Channel<ByteArray>? = null
    private var receiveCancelled = false
    private var localDeviceName: String = "Android"
    private var peerName: String = "Laptop"
    @Volatile
    private var nextCustomTreeUri: Uri? = null
    @Volatile
    private var nextDuplicatePolicy: DuplicatePolicy = DuplicatePolicy.RENAME

    fun updateReceivePolicy(customTreeUri: Uri?, duplicatePolicy: DuplicatePolicy) {
        nextCustomTreeUri = customTreeUri
        nextDuplicatePolicy = duplicatePolicy
    }

    fun startSession(
        deviceName: String,
        customTreeUri: Uri?,
        duplicatePolicy: DuplicatePolicy = DuplicatePolicy.RENAME,
    ) {
        localDeviceName = deviceName
        nextCustomTreeUri = customTreeUri
        nextDuplicatePolicy = duplicatePolicy
        _peerHello.value = null
        frameLoopJob?.cancel()
        frameLoopJob = scope.launch {
            val hello = ControlMessage.Hello(
                deviceName = deviceName,
                maxChunk = WftConstants.DEFAULT_MAX_CHUNK,
                maxFileBytes = WftConstants.MAX_FILE_BYTES,
                storageMode = "stream",
            )
            webRtcClient.sendText(WftProtocolParser.encodeControl(hello))

            for (frame in webRtcClient.incomingFrames) {
                when (frame) {
                    is DataChannelFrame.Text -> handleControlText(frame.message)
                    is DataChannelFrame.Binary -> {
                        val channel = receiveChunkChannel
                        if (channel != null && !receiveCancelled) {
                            channel.send(frame.bytes)
                        }
                    }
                }
            }
        }
    }

    fun enqueueSendFiles(files: List<QueuedSendFile>) {
        _sendQueue.update { it + files }
        ensureSendWorkerRunning()
    }

    fun removeQueuedFile(id: String) {
        _sendQueue.update { list -> list.filterNot { it.id == id } }
    }

    fun respondToIncomingOffer(accept: Boolean) {
        receivePendingUserDecision?.complete(accept)
        _pendingReceiveOffer.value = null
    }

    fun cancelOutbound() {
        val id = activeSendId ?: return
        sendCancelled = true
        sendAcceptDeferred?.complete(false)
        sendDoneDeferred?.complete(Result.failure(IllegalStateException("Đã hủy bởi người gửi")))
        webRtcClient.sendText(WftProtocolParser.encodeControl(ControlMessage.Abort(id = id)))
    }

    fun cancelInbound() {
        val id = activeReceiveId ?: return
        receiveCancelled = true
        receivePendingUserDecision?.complete(false)
        webRtcClient.sendText(WftProtocolParser.encodeControl(ControlMessage.Cancel(id = id)))
        scope.launch {
            cleanupActiveReceive(deleteFile = true)
            _inboundProgress.update {
                it?.copy(
                    statusText = "Đã hủy nhận",
                    isFinished = true,
                    isSuccess = false,
                    errorMessage = "Người dùng đã hủy",
                )
            }
        }
    }

    private fun ensureSendWorkerRunning() {
        if (sendWorkerJob?.isActive == true) return
        sendWorkerJob = scope.launch {
            while (_peerHello.value == null) {
                delay(50)
            }
            while (true) {
                val next = _sendQueue.value.firstOrNull() ?: break
                _sendQueue.update { it.drop(1) }
                executeOutboundTransfer(next)
            }
        }
    }

    private suspend fun executeOutboundTransfer(file: QueuedSendFile) {
        activeSendId = file.id
        sendSentBytes = 0L
        sendAckedBytes = 0L
        sendCancelled = false
        sendRejectReason = null
        lastOutboundActivityMs = System.currentTimeMillis()

        val peerMaxChunk = _peerHello.value?.maxChunk ?: WftConstants.DEFAULT_MAX_CHUNK
        val chunkLimit = minOf(WftConstants.DEFAULT_MAX_CHUNK, peerMaxChunk).coerceAtLeast(1024)

        _outboundProgress.value = TransferProgressState(
            id = file.id,
            direction = TransferDirection.SEND,
            fileName = file.name,
            totalBytes = file.size,
            ackedBytes = 0L,
            speedMBps = 0.0,
            etaSeconds = 0L,
            statusText = "Đang chờ bên nhận xác nhận...",
        )

        val acceptDeferred = CompletableDeferred<Boolean>()
        sendAcceptDeferred = acceptDeferred

        val offer = ControlMessage.Offer(
            id = file.id,
            name = WftProtocolParser.sanitizeDisplayFileName(file.name),
            size = file.size,
            mime = file.mime,
        )
        if (!webRtcClient.sendText(WftProtocolParser.encodeControl(offer))) {
            finishOutboundFailure(file, "Kênh dữ liệu chưa mở")
            return
        }

        val accepted = withTimeoutOrNull(WftConstants.ACCEPT_TIMEOUT_MS) {
            acceptDeferred.await()
        } ?: false

        if (!accepted || sendCancelled) {
            val msg = if (sendCancelled) "Đã hủy truyền" else (sendRejectReason ?: "Bên nhận từ chối hoặc hết thời gian chờ")
            if (sendCancelled) {
                withTimeoutOrNull(5_000L) { sendAbortAckDeferred?.await() }
            }
            finishOutboundFailure(file, msg)
            return
        }

        val doneDeferred = CompletableDeferred<Result<Unit>>()
        sendDoneDeferred = doneDeferred
        val digest = MessageDigest.getInstance("SHA-256")
        val startMs = System.currentTimeMillis()
        var smoothedSpeed = 0.0

        val streamResult = runCatching {
            storageRepository.openInputStream(file.uri).use { input ->
                val buffer = ByteArray(chunkLimit)
                while (!sendCancelled) {
                    while (!sendCancelled && (sendSentBytes - sendAckedBytes) >= WftConstants.MAX_UNACKED_BYTES) {
                        if (System.currentTimeMillis() - lastOutboundActivityMs > WftConstants.PROGRESS_TIMEOUT_MS) {
                            throw IllegalStateException("TIMEOUT: Không nhận được ACK trong 60 giây")
                        }
                        delay(15)
                    }
                    if (sendCancelled) break

                    val read = input.read(buffer)
                    if (read == -1) break
                    if (read == 0) continue

                    val chunk = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                    digest.update(chunk)
                    val sentOk = webRtcClient.sendBinaryWithBackpressure(chunk)
                    if (!sentOk) {
                        throw IllegalStateException("Mất kết nối DataChannel khi gửi")
                    }
                    sendSentBytes += read
                    lastOutboundActivityMs = System.currentTimeMillis()

                    val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
                    val instSpeed = (sendAckedBytes / 1_000_000.0) / elapsedSec
                    smoothedSpeed = if (smoothedSpeed == 0.0) instSpeed else (0.25 * instSpeed + 0.75 * smoothedSpeed)
                    val remainingBytes = (file.size - sendAckedBytes).coerceAtLeast(0L)
                    val eta = if (smoothedSpeed > 0.01) (remainingBytes / (smoothedSpeed * 1_000_000.0)).toLong() else 0L

                    _outboundProgress.update {
                        it?.copy(
                            ackedBytes = sendAckedBytes,
                            speedMBps = smoothedSpeed,
                            etaSeconds = eta,
                            statusText = "Đang truyền dữ liệu...",
                        )
                    }
                }
            }
        }

        if (streamResult.isFailure || sendCancelled) {
            val abortAck = CompletableDeferred<Unit>()
            sendAbortAckDeferred = abortAck
            webRtcClient.sendText(WftProtocolParser.encodeControl(ControlMessage.Abort(id = file.id)))
            withTimeoutOrNull(5_000L) { abortAck.await() }
            finishOutboundFailure(file, streamResult.exceptionOrNull()?.message ?: "Đã hủy")
            return
        }

        val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
        val endMsg = ControlMessage.End(id = file.id, size = sendSentBytes, sha256 = shaHex)
        webRtcClient.sendText(WftProtocolParser.encodeControl(endMsg))

        _outboundProgress.update {
            it?.copy(statusText = "Đang chờ bên nhận kiểm tra SHA-256...")
        }

        val doneResult = withTimeoutOrNull(WftConstants.FINISH_TIMEOUT_MS) {
            doneDeferred.await()
        } ?: Result.failure(IllegalStateException("Hết thời gian chờ xác nhận DONE"))

        if (doneResult.isSuccess) {
            _outboundProgress.update {
                it?.copy(
                    ackedBytes = file.size,
                    statusText = "Đã truyền",
                    isFinished = true,
                    isSuccess = true,
                )
            }
            onRecordHistory(
                TransferRecordEvent(
                    id = file.id,
                    direction = TransferDirection.SEND,
                    fileName = file.name,
                    sizeBytes = file.size,
                    mime = file.mime,
                    peerName = peerName,
                    status = "SUCCESS",
                    savedUriString = file.uri.toString(),
                )
            )
        } else {
            finishOutboundFailure(file, doneResult.exceptionOrNull()?.message ?: "Lỗi xác nhận")
        }
        activeSendId = null
    }

    private fun finishOutboundFailure(file: QueuedSendFile, message: String) {
        _outboundProgress.update {
            it?.copy(
                statusText = "Thất bại",
                isFinished = true,
                isSuccess = false,
                errorMessage = message,
            )
        }
        onRecordHistory(
            TransferRecordEvent(
                id = file.id,
                direction = TransferDirection.SEND,
                fileName = file.name,
                sizeBytes = file.size,
                mime = file.mime,
                peerName = peerName,
                status = "FAILED",
                savedUriString = null,
            )
        )
        activeSendId = null
    }

    private suspend fun handleControlText(raw: String) {
        val parsed = WftProtocolParser.parseControlMessage(raw).getOrElse { err ->
            val targetId = activeReceiveId ?: activeSendId ?: UUID.randomUUID().toString()
            webRtcClient.sendText(
                WftProtocolParser.encodeControl(
                    ControlMessage.Error(
                        id = targetId,
                        code = TransferErrorCode.PROTOCOL_ERROR.name,
                        message = err.message ?: "Protocol error",
                    )
                )
            )
            return
        }

        when (parsed) {
            is ControlMessage.Hello -> {
                peerName = parsed.deviceName
                _peerHello.value = parsed
            }
            is ControlMessage.Offer -> handleIncomingOffer(parsed)
            is ControlMessage.Accept -> {
                if (parsed.id == activeSendId) {
                    lastOutboundActivityMs = System.currentTimeMillis()
                    sendAcceptDeferred?.complete(true)
                }
            }
            is ControlMessage.Reject -> {
                if (parsed.id == activeSendId) {
                    sendRejectReason = parsed.reason
                    sendAcceptDeferred?.complete(false)
                }
            }
            is ControlMessage.Ack -> {
                if (parsed.id == activeSendId) {
                    if (WftProtocolParser.isAckMonotonic(sendAckedBytes, parsed.received, sendSentBytes)) {
                        sendAckedBytes = parsed.received
                        lastOutboundActivityMs = System.currentTimeMillis()
                        _outboundProgress.update { it?.copy(ackedBytes = sendAckedBytes) }
                    } else {
                        cancelOutbound()
                    }
                }
            }
            is ControlMessage.Done -> {
                if (parsed.id == activeSendId) {
                    sendDoneDeferred?.complete(Result.success(Unit))
                }
            }
            is ControlMessage.Error -> {
                if (parsed.id == activeSendId) {
                    sendDoneDeferred?.complete(Result.failure(IllegalStateException("${parsed.code}: ${parsed.message}")))
                    sendAcceptDeferred?.complete(false)
                }
            }
            is ControlMessage.Cancel -> {
                if (parsed.id == activeSendId) {
                    cancelOutbound()
                }
            }
            is ControlMessage.Abort -> {
                if (parsed.id == activeReceiveId) {
                    receiveCancelled = true
                    cleanupActiveReceive(deleteFile = true)
                    webRtcClient.sendText(WftProtocolParser.encodeControl(ControlMessage.AbortAck(id = parsed.id)))
                    _inboundProgress.update {
                        it?.copy(
                            statusText = "Bên gửi đã hủy",
                            isFinished = true,
                            isSuccess = false,
                            errorMessage = "ABORT từ bên gửi",
                        )
                    }
                }
            }
            is ControlMessage.AbortAck -> {
                if (parsed.id == activeSendId) {
                    sendAbortAckDeferred?.complete(Unit)
                }
            }
            is ControlMessage.End -> handleIncomingEnd(parsed)
        }
    }

    private suspend fun handleIncomingOffer(offer: ControlMessage.Offer) {
        if (activeReceiveId != null) {
            webRtcClient.sendText(
                WftProtocolParser.encodeControl(
                    ControlMessage.Reject(id = offer.id, reason = "RECEIVER_BUSY")
                )
            )
            return
        }

        // Chốt snapshot cấu hình tại thời điểm nhận OFFER để không đổi giữa chừng khi đang nhận file.
        val snapshotTreeUri = nextCustomTreeUri
        val snapshotPolicy = nextDuplicatePolicy
        val destLabel = if (snapshotTreeUri != null) "Thư mục đã chọn (SAF)" else "Download/WiFiTransfer"

        val writable = storageRepository.canWriteCustomTree(snapshotTreeUri)
        val hasSpace = storageRepository.hasEnoughAvailableSpace(offer.size)
        val blockedReason = when {
            !writable -> "Quyền ghi thư mục SAF đã bị thu hồi hoặc thư mục không còn tồn tại."
            !hasSpace -> "Dung lượng trống trên thiết bị không đủ cho file này."
            else -> null
        }

        val existsInTarget = if (writable) {
            storageRepository.fileExistsInTarget(offer.name, snapshotTreeUri)
        } else {
            false
        }

        if (existsInTarget && snapshotPolicy == DuplicatePolicy.SKIP && blockedReason == null) {
            webRtcClient.sendText(
                WftProtocolParser.encodeControl(
                    ControlMessage.Reject(id = offer.id, reason = "DUPLICATE_SKIPPED")
                )
            )
            _inboundProgress.value = TransferProgressState(
                id = offer.id,
                direction = TransferDirection.RECEIVE,
                fileName = offer.name,
                totalBytes = offer.size,
                ackedBytes = 0L,
                speedMBps = 0.0,
                etaSeconds = 0L,
                statusText = "Đã bỏ qua file trùng tên",
                isFinished = true,
                isSuccess = false,
                errorMessage = "File trùng tên (chính sách: Bỏ qua)",
            )
            return
        }

        val suggestedRename = if (existsInTarget && snapshotPolicy == DuplicatePolicy.ASK) {
            storageRepository.suggestUniqueName(offer.name, snapshotTreeUri)
        } else {
            null
        }

        val decisionDeferred = CompletableDeferred<Boolean>()
        receivePendingUserDecision = decisionDeferred
        _pendingReceiveOffer.value = PendingReceiveOffer(
            id = offer.id,
            peerName = peerName,
            name = offer.name,
            size = offer.size,
            mime = offer.mime,
            destinationLabel = destLabel,
            isDuplicate = existsInTarget,
            suggestedRename = suggestedRename,
            blockedReason = blockedReason,
        )

        val accepted = withTimeoutOrNull(WftConstants.ACCEPT_TIMEOUT_MS) {
            decisionDeferred.await()
        } ?: false
        _pendingReceiveOffer.value = null
        receivePendingUserDecision = null

        if (!accepted || blockedReason != null) {
            webRtcClient.sendText(
                WftProtocolParser.encodeControl(
                    ControlMessage.Reject(
                        id = offer.id,
                        reason = if (blockedReason != null) "NO_SPACE_OR_PERMISSION" else "USER_REJECTED"
                    )
                )
            )
            return
        }

        val targetResult = storageRepository.prepareReceiveTarget(
            displayName = offer.name,
            mimeType = offer.mime,
            customTreeUri = snapshotTreeUri,
            duplicatePolicy = snapshotPolicy,
        )
        if (targetResult.isFailure) {
            val errMsg = targetResult.exceptionOrNull()?.message ?: "Không thể mở đích lưu"
            webRtcClient.sendText(
                WftProtocolParser.encodeControl(
                    ControlMessage.Error(
                        id = offer.id,
                        code = TransferErrorCode.IO_ERROR.name,
                        message = errMsg,
                    )
                )
            )
            return
        }

        val target = targetResult.getOrThrow()
        activeReceiveId = offer.id
        activeReceiveMeta = offer
        receiveTarget = target
        receiveOutStream = target.outputStream
        receiveDigest = MessageDigest.getInstance("SHA-256")
        receiveBytesWritten = 0L
        receiveLastAckSent = 0L
        receiveCancelled = false

        val chunkChannel = Channel<ByteArray>(capacity = 256)
        receiveChunkChannel = chunkChannel

        val startMs = System.currentTimeMillis()
        var smoothedSpeed = 0.0

        _inboundProgress.value = TransferProgressState(
            id = offer.id,
            direction = TransferDirection.RECEIVE,
            fileName = offer.name,
            totalBytes = offer.size,
            ackedBytes = 0L,
            speedMBps = 0.0,
            etaSeconds = 0L,
            statusText = "Đang nhận dữ liệu...",
        )

        // Single-consumer ordered writer coroutine
        receiveConsumerJob = scope.launch {
            try {
                for (chunk in chunkChannel) {
                    if (receiveCancelled) break
                    val out = receiveOutStream ?: break
                    out.write(chunk)
                    receiveDigest?.update(chunk)
                    receiveBytesWritten += chunk.size

                    if (receiveBytesWritten - receiveLastAckSent >= WftConstants.ACK_INTERVAL_BYTES ||
                        receiveBytesWritten == offer.size
                    ) {
                        out.flush()
                        receiveLastAckSent = receiveBytesWritten
                        webRtcClient.sendText(
                            WftProtocolParser.encodeControl(
                                ControlMessage.Ack(id = offer.id, received = receiveBytesWritten)
                            )
                        )
                    }

                    val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
                    val instSpeed = (receiveBytesWritten / 1_000_000.0) / elapsedSec
                    smoothedSpeed = if (smoothedSpeed == 0.0) instSpeed else (0.25 * instSpeed + 0.75 * smoothedSpeed)
                    val remaining = (offer.size - receiveBytesWritten).coerceAtLeast(0L)
                    val eta = if (smoothedSpeed > 0.01) (remaining / (smoothedSpeed * 1_000_000.0)).toLong() else 0L

                    _inboundProgress.update {
                        it?.copy(
                            ackedBytes = receiveBytesWritten,
                            speedMBps = smoothedSpeed,
                            etaSeconds = eta,
                        )
                    }
                }
            } catch (e: Exception) {
                receiveCancelled = true
                cleanupActiveReceive(deleteFile = true)
                webRtcClient.sendText(
                    WftProtocolParser.encodeControl(
                        ControlMessage.Error(
                            id = offer.id,
                            code = TransferErrorCode.IO_ERROR.name,
                            message = e.message ?: "Lỗi ghi file",
                        )
                    )
                )
            }
        }

        webRtcClient.sendText(WftProtocolParser.encodeControl(ControlMessage.Accept(id = offer.id)))
    }

    private suspend fun handleIncomingEnd(end: ControlMessage.End) {
        if (end.id != activeReceiveId) return
        val meta = activeReceiveMeta ?: return
        val target = receiveTarget ?: return

        receiveChunkChannel?.close()
        receiveConsumerJob?.join()

        if (receiveCancelled) {
            cleanupActiveReceive(deleteFile = true)
            return
        }

        if (receiveBytesWritten != meta.size || end.size != meta.size) {
            cleanupActiveReceive(deleteFile = true)
            webRtcClient.sendText(
                WftProtocolParser.encodeControl(
                    ControlMessage.Error(
                        id = end.id,
                        code = TransferErrorCode.IO_ERROR.name,
                        message = "Kích thước nhận không khớp (${receiveBytesWritten}/${meta.size})",
                    )
                )
            )
            _inboundProgress.update {
                it?.copy(
                    statusText = "Lỗi kích thước",
                    isFinished = true,
                    isSuccess = false,
                    errorMessage = "Sai kích thước byte",
                )
            }
            return
        }

        if (receiveLastAckSent < receiveBytesWritten) {
            webRtcClient.sendText(
                WftProtocolParser.encodeControl(
                    ControlMessage.Ack(id = end.id, received = receiveBytesWritten)
                )
            )
        }

        val actualHash = receiveDigest?.digest()?.joinToString("") { "%02x".format(it) }.orEmpty()
        if (!actualHash.equals(end.sha256, ignoreCase = false)) {
            cleanupActiveReceive(deleteFile = true)
            webRtcClient.sendText(
                WftProtocolParser.encodeControl(
                    ControlMessage.Error(
                        id = end.id,
                        code = TransferErrorCode.HASH_MISMATCH.name,
                        message = "SHA-256 không khớp",
                    )
                )
            )
            _inboundProgress.update {
                it?.copy(
                    statusText = "Sai mã kiểm tra SHA-256",
                    isFinished = true,
                    isSuccess = false,
                    errorMessage = "HASH_MISMATCH",
                )
            }
            return
        }

        val committed = storageRepository.commitReceiveTarget(target)
        if (committed.isSuccess) {
            webRtcClient.sendText(WftProtocolParser.encodeControl(ControlMessage.Done(id = end.id)))
            _inboundProgress.update {
                it?.copy(
                    ackedBytes = meta.size,
                    statusText = "Đã lưu vào ${if (target.isMediaStore) "Download/WiFiTransfer" else "thư mục đã chọn"}",
                    isFinished = true,
                    isSuccess = true,
                    savedUri = target.uri,
                )
            }
            onRecordHistory(
                TransferRecordEvent(
                    id = meta.id,
                    direction = TransferDirection.RECEIVE,
                    fileName = meta.name,
                    sizeBytes = meta.size,
                    mime = meta.mime,
                    peerName = peerName,
                    status = "SUCCESS",
                    savedUriString = target.uri.toString(),
                )
            )
        } else {
            cleanupActiveReceive(deleteFile = true)
            webRtcClient.sendText(
                WftProtocolParser.encodeControl(
                    ControlMessage.Error(
                        id = end.id,
                        code = TransferErrorCode.IO_ERROR.name,
                        message = committed.exceptionOrNull()?.message ?: "Không thể lưu file",
                    )
                )
            )
        }
        cleanupActiveReceive(deleteFile = false)
    }

    private fun cleanupActiveReceive(deleteFile: Boolean) {
        receiveChunkChannel?.close()
        receiveChunkChannel = null
        runCatching { receiveOutStream?.close() }
        receiveOutStream = null
        val target = receiveTarget
        if (deleteFile && target != null) {
            storageRepository.abortReceiveTarget(target)
        }
        receiveTarget = null
        activeReceiveId = null
        activeReceiveMeta = null
        receiveDigest = null
    }

    fun stopSession() {
        frameLoopJob?.cancel()
        sendWorkerJob?.cancel()
        receiveConsumerJob?.cancel()
        cleanupActiveReceive(deleteFile = true)
        _peerHello.value = null
    }
}
