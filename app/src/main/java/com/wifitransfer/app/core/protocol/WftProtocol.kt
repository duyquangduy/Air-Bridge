package com.wifitransfer.app.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

object WftConstants {
    const val PROTOCOL_VERSION = 1
    const val PROTOCOL_NAME = "wft/1"
    const val DATA_CHANNEL_LABEL = "wft-v1"
    const val DEFAULT_MAX_CHUNK = 16_384
    const val MAX_FILE_BYTES = 10_737_418_240L // 10 GiB
    const val BUFFER_HIGH_WATER_BYTES = 1_048_576L // 1 MiB
    const val BUFFER_LOW_WATER_BYTES = 262_144L // 256 KiB
    const val MAX_UNACKED_BYTES = 4_194_304L // 4 MiB
    const val ACK_INTERVAL_BYTES = 524_288L // 512 KiB
    const val ACCEPT_TIMEOUT_MS = 120_000L
    const val PROGRESS_TIMEOUT_MS = 60_000L
    const val FINISH_TIMEOUT_MS = 60_000L
    const val ICE_GATHER_TIMEOUT_MS = 15_000L
    const val DC_OPEN_TIMEOUT_MS = 30_000L
    const val POLL_BASE_INTERVAL_MS = 1_500L
    const val POLL_MAX_BACKOFF_MS = 8_000L
}

enum class AppConnectionState {
    IDLE,
    PAIRING,
    CONNECTING,
    CONNECTED,
    DISCONNECTED,
}

enum class RoomState {
    WAITING,
    PENDING,
    APPROVED,
    REJECTED,
    EXPIRED,
    CLOSED,
}

enum class SignalingErrorCode {
    BAD_REQUEST,
    VERSION_MISMATCH,
    PIN_IN_USE,
    INVALID_PAIRING,
    UNAUTHORIZED,
    RATE_LIMIT,
    ROOM_BUSY,
    EXPIRED,
    INVALID_STATE,
    SERVER_BUSY,
    QUOTA,
    INTERNAL,
}

enum class TransferErrorCode {
    BAD_META,
    TOO_LARGE,
    NO_SPACE,
    IO_ERROR,
    HASH_MISMATCH,
    PROTOCOL_ERROR,
    CANCELLED,
    TIMEOUT,
}

@Serializable
data class SignalingErrorPayload(
    val code: String,
    val message: String,
)

@Serializable
data class SignalingSignalItem(
    val seq: Int,
    val type: String,
    val sdp: String,
)

@Serializable
data class SignalingResponseEnvelope(
    val v: Int = WftConstants.PROTOCOL_VERSION,
    val ok: Boolean,
    val data: JsonObject? = null,
    val error: SignalingErrorPayload? = null,
)

@Serializable
data class QrPairingPayload(
    val v: Int,
    val url: String,
    val roomId: String,
    val joinSecret: String,
)

sealed interface ControlMessage {
    val v: Int
    val type: String

    @Serializable
    data class Hello(
        override val v: Int = WftConstants.PROTOCOL_VERSION,
        override val type: String = "HELLO",
        val deviceName: String,
        val maxChunk: Int = WftConstants.DEFAULT_MAX_CHUNK,
        val maxFileBytes: Long = WftConstants.MAX_FILE_BYTES,
        val storageMode: String = "stream",
    ) : ControlMessage

    @Serializable
    data class Offer(
        override val v: Int = WftConstants.PROTOCOL_VERSION,
        override val type: String = "OFFER",
        val id: String,
        val name: String,
        val size: Long,
        val mime: String,
    ) : ControlMessage

    @Serializable
    data class Accept(
        override val v: Int = WftConstants.PROTOCOL_VERSION,
        override val type: String = "ACCEPT",
        val id: String,
    ) : ControlMessage

    @Serializable
    data class Reject(
        override val v: Int = WftConstants.PROTOCOL_VERSION,
        override val type: String = "REJECT",
        val id: String,
        val reason: String = "USER_REJECTED",
    ) : ControlMessage

    @Serializable
    data class Ack(
        override val v: Int = WftConstants.PROTOCOL_VERSION,
        override val type: String = "ACK",
        val id: String,
        val received: Long,
    ) : ControlMessage

    @Serializable
    data class End(
        override val v: Int = WftConstants.PROTOCOL_VERSION,
        override val type: String = "END",
        val id: String,
        val size: Long,
        val sha256: String,
    ) : ControlMessage

    @Serializable
    data class Done(
        override val v: Int = WftConstants.PROTOCOL_VERSION,
        override val type: String = "DONE",
        val id: String,
    ) : ControlMessage

    @Serializable
    data class Error(
        override val v: Int = WftConstants.PROTOCOL_VERSION,
        override val type: String = "ERROR",
        val id: String,
        val code: String,
        val message: String,
    ) : ControlMessage

    @Serializable
    data class Cancel(
        override val v: Int = WftConstants.PROTOCOL_VERSION,
        override val type: String = "CANCEL",
        val id: String,
    ) : ControlMessage

    @Serializable
    data class Abort(
        override val v: Int = WftConstants.PROTOCOL_VERSION,
        override val type: String = "ABORT",
        val id: String,
    ) : ControlMessage

    @Serializable
    data class AbortAck(
        override val v: Int = WftConstants.PROTOCOL_VERSION,
        override val type: String = "ABORT_ACK",
        val id: String,
    ) : ControlMessage
}

object WftProtocolParser {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val sha256Regex = Regex("^[a-f0-9]{64}$")
    private val pinRegex = Regex("^\\d{6}$")

    fun parseControlMessage(raw: String): Result<ControlMessage> {
        return runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            val v = obj["v"]?.jsonPrimitive?.intOrNull
                ?: throw IllegalArgumentException("Missing protocol version")
            if (v != WftConstants.PROTOCOL_VERSION) {
                throw IllegalArgumentException("Unsupported protocol version: $v")
            }
            val type = obj["type"]?.jsonPrimitive?.content
                ?: throw IllegalArgumentException("Missing control type")
            when (type) {
                "HELLO" -> json.decodeFromString<ControlMessage.Hello>(raw)
                "OFFER" -> json.decodeFromString<ControlMessage.Offer>(raw).also {
                    require(it.id.isNotBlank()) { "Missing file id" }
                    require(isValidFileName(it.name)) { "Unsafe file name" }
                    require(it.size in 0L..WftConstants.MAX_FILE_BYTES) { "File size out of range" }
                }
                "ACCEPT" -> json.decodeFromString<ControlMessage.Accept>(raw).also {
                    require(it.id.isNotBlank()) { "Missing file id" }
                }
                "REJECT" -> json.decodeFromString<ControlMessage.Reject>(raw).also {
                    require(it.id.isNotBlank()) { "Missing file id" }
                }
                "ACK" -> json.decodeFromString<ControlMessage.Ack>(raw).also {
                    require(it.id.isNotBlank()) { "Missing file id" }
                    require(it.received >= 0L) { "Negative ACK received" }
                }
                "END" -> json.decodeFromString<ControlMessage.End>(raw).also {
                    require(it.id.isNotBlank()) { "Missing file id" }
                    require(it.size in 0L..WftConstants.MAX_FILE_BYTES) { "Invalid END size" }
                    require(isValidSha256Hex(it.sha256)) { "Invalid SHA-256 hex" }
                }
                "DONE" -> json.decodeFromString<ControlMessage.Done>(raw).also {
                    require(it.id.isNotBlank()) { "Missing file id" }
                }
                "ERROR" -> json.decodeFromString<ControlMessage.Error>(raw).also {
                    require(it.id.isNotBlank()) { "Missing file id" }
                }
                "CANCEL" -> json.decodeFromString<ControlMessage.Cancel>(raw).also {
                    require(it.id.isNotBlank()) { "Missing file id" }
                }
                "ABORT" -> json.decodeFromString<ControlMessage.Abort>(raw).also {
                    require(it.id.isNotBlank()) { "Missing file id" }
                }
                "ABORT_ACK" -> json.decodeFromString<ControlMessage.AbortAck>(raw).also {
                    require(it.id.isNotBlank()) { "Missing file id" }
                }
                else -> throw IllegalArgumentException("Unknown control type: $type")
            }
        }
    }

    fun encodeControl(message: ControlMessage): String = when (message) {
        is ControlMessage.Hello -> json.encodeToString(message)
        is ControlMessage.Offer -> json.encodeToString(message)
        is ControlMessage.Accept -> json.encodeToString(message)
        is ControlMessage.Reject -> json.encodeToString(message)
        is ControlMessage.Ack -> json.encodeToString(message)
        is ControlMessage.End -> json.encodeToString(message)
        is ControlMessage.Done -> json.encodeToString(message)
        is ControlMessage.Error -> json.encodeToString(message)
        is ControlMessage.Cancel -> json.encodeToString(message)
        is ControlMessage.Abort -> json.encodeToString(message)
        is ControlMessage.AbortAck -> json.encodeToString(message)
    }

    fun parseQrPayload(raw: String, configuredExecUrl: String? = null): Result<QrPairingPayload> {
        return runCatching {
            val payload = json.decodeFromString<QrPairingPayload>(raw.trim())
            require(payload.v == WftConstants.PROTOCOL_VERSION) { "Sai phiên bản QR" }
            require(payload.roomId.isNotBlank() && payload.joinSecret.isNotBlank()) {
                "Thiếu thông tin phòng trong QR"
            }
            val uri = URI(payload.url.trim())
            require(uri.scheme.equals("https", ignoreCase = true)) {
                "URL QR bắt buộc dùng HTTPS"
            }
            val host = uri.host?.lowercase() ?: throw IllegalArgumentException("URL QR không hợp lệ")
            val isAppsScriptHost = host == "script.google.com" && uri.path.endsWith("/exec")
            val matchesConfigured = !configuredExecUrl.isNullOrBlank() &&
                configuredExecUrl.trim().equals(payload.url.trim(), ignoreCase = false)
            require(isAppsScriptHost || matchesConfigured) {
                "Endpoint QR không thuộc Google Apps Script /exec hoặc chưa được cấu hình tin cậy"
            }
            payload
        }
    }

    fun isValidPin(pin: String): Boolean = pinRegex.matches(pin.trim())

    fun isValidSha256Hex(hash: String): Boolean = sha256Regex.matches(hash)

    fun isValidFileName(name: String): Boolean {
        if (name.isBlank() || name.length > 255) return false
        if (name == "." || name == "..") return false
        if (name.contains('/') || name.contains('\\') || name.contains('\u0000')) return false
        if (name.contains("..")) return false
        if (name.any { it.code < 32 }) return false
        return true
    }

    fun sanitizeDisplayFileName(rawName: String): String {
        val stripped = rawName
            .replace('\\', '_')
            .replace('/', '_')
            .replace('\u0000', '_')
            .replace("..", "_")
            .filter { it.code >= 32 }
            .trim()
        val fallback = if (stripped.isBlank() || stripped == ".") "file_${System.currentTimeMillis()}" else stripped
        return if (fallback.length > 200) fallback.take(200) else fallback
    }

    fun isAckMonotonic(previousAck: Long, newAck: Long, totalSent: Long): Boolean {
        return newAck >= previousAck && newAck <= totalSent
    }

    fun generateSecureTokenBase64Url(numBytes: Int = 24): String {
        val bytes = ByteArray(numBytes)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun newRequestId(): String = UUID.randomUUID().toString()
}
