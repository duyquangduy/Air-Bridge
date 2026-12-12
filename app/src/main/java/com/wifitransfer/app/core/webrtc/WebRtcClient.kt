package com.wifitransfer.app.core.webrtc

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.wifitransfer.app.core.protocol.WftConstants
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

sealed interface DataChannelFrame {
    data class Text(val message: String) : DataChannelFrame
    data class Binary(val bytes: ByteArray) : DataChannelFrame
}

enum class WebRtcChannelState {
    IDLE,
    CONNECTING,
    OPEN,
    CLOSED,
    FAILED,
}

class WebRtcClient(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null
    private val initialized = AtomicBoolean(false)

    private val _channelState = MutableStateFlow(WebRtcChannelState.IDLE)
    val channelState: StateFlow<WebRtcChannelState> = _channelState.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    val incomingFrames = Channel<DataChannelFrame>(capacity = 256)

    @Volatile
    private var bufferLowDeferred: CompletableDeferred<Unit>? = null

    fun ensureInitialized() {
        if (initialized.compareAndSet(false, true)) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
            )
            peerConnectionFactory = PeerConnectionFactory.builder()
                .createPeerConnectionFactory()
        }
    }

    fun isWifiConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    suspend fun acceptOfferAndCreateAnswer(offerSdp: String): Result<String> {
        ensureInitialized()
        closeConnectionOnly()
        _lastError.value = null
        _channelState.value = WebRtcChannelState.CONNECTING

        val factory = peerConnectionFactory
            ?: return Result.failure(IllegalStateException("Không thể khởi tạo WebRTC factory"))

        val iceCompleteDeferred = CompletableDeferred<Unit>()
        val hostCandidateFound = AtomicBoolean(false)

        val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }

        val pc = factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                if (state == PeerConnection.IceConnectionState.FAILED) {
                    _lastError.value =
                        "Không thể kết nối trực tiếp LAN (có thể do Guest Wi-Fi, VPN hoặc AP isolation)."
                    _channelState.value = WebRtcChannelState.FAILED
                } else if (state == PeerConnection.IceConnectionState.DISCONNECTED ||
                    state == PeerConnection.IceConnectionState.CLOSED
                ) {
                    if (_channelState.value == WebRtcChannelState.OPEN) {
                        _channelState.value = WebRtcChannelState.CLOSED
                    }
                }
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) {}

            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
                if (state == PeerConnection.IceGatheringState.COMPLETE) {
                    iceCompleteDeferred.complete(Unit)
                }
            }

            override fun onIceCandidate(candidate: IceCandidate?) {
                val sdp = candidate?.sdp ?: return
                if (sdp.contains(" typ host", ignoreCase = true)) {
                    hostCandidateFound.set(true)
                }
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}

            override fun onDataChannel(dc: DataChannel?) {
                if (dc == null) return
                if (dc.label() != WftConstants.DATA_CHANNEL_LABEL) {
                    dc.close()
                    return
                }
                attachDataChannel(dc)
            }

            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {}
        }) ?: return Result.failure(IllegalStateException("Tạo PeerConnection thất bại"))

        peerConnection = pc

        val setRemoteResult = awaitSdp { observer ->
            pc.setRemoteDescription(
                observer,
                SessionDescription(SessionDescription.Type.OFFER, offerSdp)
            )
        }
        if (setRemoteResult.isFailure) {
            return Result.failure(setRemoteResult.exceptionOrNull()!!)
        }

        val answerResult = awaitCreateSdp { observer ->
            pc.createAnswer(observer, MediaConstraints())
        }
        val answerDesc = answerResult.getOrElse { return Result.failure(it) }

        val setLocalResult = awaitSdp { observer ->
            pc.setLocalDescription(observer, answerDesc)
        }
        if (setLocalResult.isFailure) {
            return Result.failure(setLocalResult.exceptionOrNull()!!)
        }

        withTimeoutOrNull(WftConstants.ICE_GATHER_TIMEOUT_MS) {
            iceCompleteDeferred.await()
        }

        val finalSdp = pc.localDescription?.description
            ?: return Result.failure(IllegalStateException("Không tạo được SDP answer cuối"))

        val hasHostCandidate = hostCandidateFound.get() || finalSdp.contains(" typ host", ignoreCase = true)
        if (!hasHostCandidate) {
            return Result.failure(
                IllegalStateException(
                    "Không tìm thấy host ICE candidate trong mạng Wi-Fi cục bộ. Hãy tắt VPN, Guest Wi-Fi hoặc kiểm tra AP isolation."
                )
            )
        }

        return Result.success(finalSdp)
    }

    suspend fun awaitDataChannelOpen(timeoutMs: Long = WftConstants.DC_OPEN_TIMEOUT_MS): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            when (_channelState.value) {
                WebRtcChannelState.OPEN -> return true
                WebRtcChannelState.FAILED, WebRtcChannelState.CLOSED -> return false
                else -> delay(50)
            }
        }
        return _channelState.value == WebRtcChannelState.OPEN
    }

    private fun attachDataChannel(dc: DataChannel) {
        dataChannel = dc
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {
                if (dc.bufferedAmount() < WftConstants.BUFFER_LOW_WATER_BYTES) {
                    bufferLowDeferred?.complete(Unit)
                }
            }

            override fun onStateChange() {
                when (dc.state()) {
                    DataChannel.State.OPEN -> _channelState.value = WebRtcChannelState.OPEN
                    DataChannel.State.CLOSED, DataChannel.State.CLOSING -> {
                        _channelState.value = WebRtcChannelState.CLOSED
                        bufferLowDeferred?.cancel()
                    }
                    DataChannel.State.CONNECTING -> _channelState.value = WebRtcChannelState.CONNECTING
                    null -> Unit
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer?) {
                if (buffer == null) return
                val data = ByteArray(buffer.data.remaining())
                buffer.data.get(data)
                val frame = if (buffer.binary) {
                    DataChannelFrame.Binary(data)
                } else {
                    DataChannelFrame.Text(String(data, StandardCharsets.UTF_8))
                }
                incomingFrames.trySend(frame)
            }
        })

        if (dc.state() == DataChannel.State.OPEN) {
            _channelState.value = WebRtcChannelState.OPEN
        }
    }

    fun sendText(jsonText: String): Boolean {
        val dc = dataChannel ?: return false
        if (dc.state() != DataChannel.State.OPEN) return false
        val bytes = jsonText.toByteArray(StandardCharsets.UTF_8)
        return dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
    }

    suspend fun sendBinaryWithBackpressure(bytes: ByteArray, timeoutMs: Long = WftConstants.PROGRESS_TIMEOUT_MS): Boolean {
        val dc = dataChannel ?: return false
        if (dc.state() != DataChannel.State.OPEN) return false

        if (dc.bufferedAmount() > WftConstants.BUFFER_HIGH_WATER_BYTES) {
            val deferred = CompletableDeferred<Unit>()
            bufferLowDeferred = deferred
            val ok = withTimeoutOrNull(timeoutMs) {
                while (dc.bufferedAmount() >= WftConstants.BUFFER_LOW_WATER_BYTES &&
                    dc.state() == DataChannel.State.OPEN
                ) {
                    delay(15)
                }
                true
            } ?: false
            bufferLowDeferred = null
            if (!ok || dc.state() != DataChannel.State.OPEN) return false
        }

        val copy = ByteBuffer.wrap(bytes)
        return dc.send(DataChannel.Buffer(copy, true))
    }

    fun closeConnectionOnly() {
        bufferLowDeferred?.cancel()
        bufferLowDeferred = null
        runCatching { dataChannel?.unregisterObserver() }
        runCatching { dataChannel?.close() }
        dataChannel = null
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        _channelState.value = WebRtcChannelState.IDLE
    }

    fun dispose() {
        closeConnectionOnly()
        runCatching { peerConnectionFactory?.dispose() }
        peerConnectionFactory = null
        initialized.set(false)
    }

    private suspend fun awaitSdp(block: (SdpObserver) -> Unit): Result<Unit> {
        val deferred = CompletableDeferred<Result<Unit>>()
        block(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {}
            override fun onSetSuccess() {
                deferred.complete(Result.success(Unit))
            }
            override fun onCreateFailure(error: String?) {}
            override fun onSetFailure(error: String?) {
                deferred.complete(Result.failure(IllegalStateException(error ?: "SDP set failure")))
            }
        })
        return deferred.await()
    }

    private suspend fun awaitCreateSdp(block: (SdpObserver) -> Unit): Result<SessionDescription> {
        val deferred = CompletableDeferred<Result<SessionDescription>>()
        block(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                if (sdp != null) {
                    deferred.complete(Result.success(sdp))
                } else {
                    deferred.complete(Result.failure(IllegalStateException("Empty SDP")))
                }
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) {
                deferred.complete(Result.failure(IllegalStateException(error ?: "SDP create failure")))
            }
            override fun onSetFailure(error: String?) {}
        })
        return deferred.await()
    }
}
