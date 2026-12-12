package com.wifitransfer.app.data.signaling

import com.wifitransfer.app.core.protocol.RoomState
import com.wifitransfer.app.core.protocol.SignalingResponseEnvelope
import com.wifitransfer.app.core.protocol.SignalingSignalItem
import com.wifitransfer.app.core.protocol.WftConstants
import com.wifitransfer.app.core.protocol.WftProtocolParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class JoinResult(
    val roomId: String,
    val state: RoomState,
    val expiresAt: Long,
)

data class PollResult(
    val state: RoomState,
    val peerName: String?,
    val expiresAt: Long,
    val signals: List<SignalingSignalItem>,
)

class SignalingException(
    val code: String,
    override val message: String,
) : Exception(message)

class SignalingClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
) {
    private val json = WftProtocolParser.json
    private val mediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun joinByPin(
        execUrl: String,
        pin: String,
        guestToken: String,
        deviceName: String,
        requestId: String = WftProtocolParser.newRequestId(),
    ): Result<JoinResult> {
        val body = buildJsonObject {
            put("v", WftConstants.PROTOCOL_VERSION)
            put("action", "join")
            put("requestId", requestId)
            put("pin", pin.trim())
            put("guestToken", guestToken)
            put("deviceName", deviceName)
        }
        return postAction(execUrl, body).map { data ->
            JoinResult(
                roomId = data["roomId"]?.jsonPrimitive?.content.orEmpty(),
                state = parseRoomState(data["state"]?.jsonPrimitive?.content),
                expiresAt = data["expiresAt"]?.jsonPrimitive?.longOrNull ?: 0L,
            )
        }
    }

    suspend fun joinByQr(
        execUrl: String,
        roomId: String,
        joinSecret: String,
        guestToken: String,
        deviceName: String,
        requestId: String = WftProtocolParser.newRequestId(),
    ): Result<JoinResult> {
        val body = buildJsonObject {
            put("v", WftConstants.PROTOCOL_VERSION)
            put("action", "join")
            put("requestId", requestId)
            put("roomId", roomId)
            put("joinSecret", joinSecret)
            put("guestToken", guestToken)
            put("deviceName", deviceName)
        }
        return postAction(execUrl, body).map { data ->
            JoinResult(
                roomId = data["roomId"]?.jsonPrimitive?.content ?: roomId,
                state = parseRoomState(data["state"]?.jsonPrimitive?.content),
                expiresAt = data["expiresAt"]?.jsonPrimitive?.longOrNull ?: 0L,
            )
        }
    }

    suspend fun poll(
        execUrl: String,
        roomId: String,
        token: String,
        afterSeq: Int,
        requestId: String = WftProtocolParser.newRequestId(),
    ): Result<PollResult> {
        val body = buildJsonObject {
            put("v", WftConstants.PROTOCOL_VERSION)
            put("action", "poll")
            put("requestId", requestId)
            put("roomId", roomId)
            put("token", token)
            put("afterSeq", afterSeq)
        }
        return postAction(execUrl, body).map { data ->
            val rawSignals = data["signals"]?.jsonArray ?: emptyList()
            val signals = rawSignals.map { Json.decodeFromJsonElement<SignalingSignalItem>(it) }
            PollResult(
                state = parseRoomState(data["state"]?.jsonPrimitive?.content),
                peerName = data["peerName"]?.jsonPrimitive?.content,
                expiresAt = data["expiresAt"]?.jsonPrimitive?.longOrNull ?: 0L,
                signals = signals,
            )
        }
    }

    suspend fun sendAnswer(
        execUrl: String,
        roomId: String,
        token: String,
        sdp: String,
        requestId: String = WftProtocolParser.newRequestId(),
    ): Result<Int> {
        val body = buildJsonObject {
            put("v", WftConstants.PROTOCOL_VERSION)
            put("action", "signal")
            put("requestId", requestId)
            put("roomId", roomId)
            put("token", token)
            put("type", "answer")
            put("sdp", sdp)
        }
        return postAction(execUrl, body).map { data ->
            data["seq"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        }
    }

    suspend fun closeRoom(
        execUrl: String,
        roomId: String,
        token: String,
        requestId: String = WftProtocolParser.newRequestId(),
    ): Result<Unit> {
        val body = buildJsonObject {
            put("v", WftConstants.PROTOCOL_VERSION)
            put("action", "close")
            put("requestId", requestId)
            put("roomId", roomId)
            put("token", token)
        }
        return postAction(execUrl, body).map { Unit }
    }

    private suspend fun postAction(execUrl: String, payload: JsonObject): Result<JsonObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmedUrl = execUrl.trim()
                require(trimmedUrl.startsWith("https://", ignoreCase = true)) {
                    "URL server bắt buộc dùng HTTPS"
                }
                val requestBody = payload.toString().toRequestBody(mediaType)
                val request = Request.Builder()
                    .url(trimmedUrl)
                    .post(requestBody)
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    val raw = response.body?.string()
                        ?: throw SignalingException("INTERNAL", "Phản hồi rỗng từ server (HTTP ${response.code})")
                    val envelope = runCatching {
                        json.decodeFromString<SignalingResponseEnvelope>(raw)
                    }.getOrElse {
                        throw SignalingException(
                            "INTERNAL",
                            "Server trả về dữ liệu không phải JSON hợp lệ (HTTP ${response.code})"
                        )
                    }
                    if (!envelope.ok) {
                        val code = envelope.error?.code ?: "INTERNAL"
                        val msg = envelope.error?.message ?: "Lỗi signaling"
                        throw SignalingException(code, msg)
                    }
                    envelope.data ?: buildJsonObject { }
                }
            }
        }

    private fun parseRoomState(raw: String?): RoomState {
        return runCatching { RoomState.valueOf(raw.orEmpty()) }.getOrDefault(RoomState.WAITING)
    }
}
