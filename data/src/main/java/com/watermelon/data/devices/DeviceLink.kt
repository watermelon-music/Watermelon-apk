package com.watermelon.data.devices

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

// The same file is in the phone app (data module) and in the Windows app: keep them alike.

/** A song or station as it travels between devices. */
@Serializable
data class LinkSong(val id: String, val title: String = "", val artist: String = "", val cover: String? = null, val ms: Long = 0, val url: String? = null)

/** What a device is playing. [type] is "song", "radio" or "broadcast". */
@Serializable
data class LinkState(
    val song: LinkSong, val position: Long = 0, val playing: Boolean = false, val volume: Float = 1f,
    val type: String = "song", val next: Boolean = false, val previous: Boolean = false
)

@Serializable
data class LinkCommand(
    val action: String, val token: String? = null, val queue: List<LinkSong> = emptyList(), val index: Int = 0, val position: Long = 0,
    val playing: Boolean = true, val type: String = "song", val value: Float = 0f, val to: String? = null, val why: String? = null
)

@Serializable
private data class DeviceRow(val id: String, val name: String = "Device", val kind: String = "phone", val state: LinkState? = null, val age: Long = 0)

/** Another device of this account that is open now. */
data class LinkedDevice(val id: String, val name: String, val isPc: Boolean, val state: LinkState?, private val age: Long, private val seenAt: Long = System.nanoTime()) {
    /** Where its song is right now, worked out from the last time it told us. */
    fun position(): Long {
        val s = state ?: return 0
        val at = if (s.playing) s.position + age + (System.nanoTime() - seenAt) / 1_000_000 else s.position
        return if (s.song.ms > 0) at.coerceAtMost(s.song.ms) else at
    }
}

/** This device: a random id (not a hardware id) and the name others see. */
data class ThisDevice(val id: String, val name: String, val kind: String)

/** The open connection to this account's other devices. */
class DeviceLink(
    base: OkHttpClient,
    private val root: String,
    private val me: ThisDevice,
    /** The login token; with true, a fresh one. Null when nobody is signed in. */
    private val token: suspend (fresh: Boolean) -> String?
) {
    private val http = base.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).pingInterval(30, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; coerceInputValues = true }
    @Volatile private var socket: WebSocket? = null
    private var job: Job? = null

    private val _online = MutableStateFlow(false)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private val _others = MutableStateFlow<List<LinkedDevice>>(emptyList())
    val others: StateFlow<List<LinkedDevice>> = _others.asStateFlow()

    private val inbox = Channel<Pair<String, LinkCommand>>(64)
    /** Commands from other devices, with the sender's id. */
    val commands: Flow<Pair<String, LinkCommand>> = inbox.receiveAsFlow()

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch {
            var wait = 2_000L
            var fresh = false
            while (true) {
                val t = try { token(fresh) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                fresh = false
                if (t != null) {
                    val began = System.nanoTime()
                    when (connect(t)) {
                        // The same device was opened a second time; that one has the connection now.
                        REPLACED -> return@launch
                        401 -> fresh = true
                    }
                    if (System.nanoTime() - began > 60_000_000_000) wait = 2_000L
                }
                delay(wait)
                // Nobody signed in yet: look again soon. No connection: ask less and less often.
                if (t != null) wait = (wait * 2).coerceAtMost(60_000)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    fun publish(state: LinkState?): Boolean =
        send(buildJsonObject { put("t", "state"); if (state != null) put("state", json.encodeToJsonElement(LinkState.serializer(), state)) })

    fun send(to: String, command: LinkCommand): Boolean =
        send(buildJsonObject { put("t", "cmd"); put("to", to); put("cmd", json.encodeToJsonElement(LinkCommand.serializer(), command)) })

    /** Asks which devices are really still there. */
    fun check() { send(buildJsonObject { put("t", "check") }) }

    private fun send(message: JsonObject) = socket?.send(message.toString()) ?: false

    /** Stays until the connection ends; returns why (a WebSocket close code or an HTTP status). */
    private suspend fun connect(token: String): Int {
        val url = "${root.trimEnd('/')}/v1/devices/link".toHttpUrl().newBuilder()
            .addQueryParameter("id", me.id).addQueryParameter("name", me.name).addQueryParameter("kind", me.kind).build()
        val ended = Channel<Int>(Channel.CONFLATED)
        var over = false
        val ws = http.newWebSocket(Request.Builder().url(url).header("Authorization", "Bearer $token").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { if (!over) { socket = webSocket; _online.value = true } }
            override fun onMessage(webSocket: WebSocket, text: String) { if (!over) runCatching { read(text) } }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); ended.trySend(code) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { ended.trySend(response?.code ?: 0) }
        })
        try {
            return coroutineScope {
                // Shows that this device is still there; without it the others stop seeing it.
                val alive = launch {
                    var last = System.currentTimeMillis()
                    while (true) {
                        delay(20_000)
                        val now = System.currentTimeMillis()
                        // This device was asleep: the others have stopped seeing it, so connect again.
                        if (now - last > 40_000) ended.trySend(0) else ws.send("ping")
                        last = now
                    }
                }
                ended.receive().also { alive.cancel() }
            }
        } finally {
            over = true
            // Not open yet: close() would wait for it.
            if (socket == null) ws.cancel() else ws.close(1000, null)
            socket = null
            _online.value = false
            _others.value = emptyList()
        }
    }

    private fun read(text: String) {
        val m = json.parseToJsonElement(text).jsonObject
        when (m["t"]?.jsonPrimitive?.contentOrNull) {
            "devices" -> _others.value = m.getValue("devices").let { list ->
                json.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(DeviceRow.serializer()), list)
            }.filter { it.id != me.id }.map { LinkedDevice(it.id, it.name, it.kind == "pc", it.state, it.age) }
            "cmd" -> inbox.trySend((m["from"]?.jsonPrimitive?.contentOrNull ?: return) to json.decodeFromJsonElement(LinkCommand.serializer(), m.getValue("cmd")))
        }
    }

    private companion object { const val REPLACED = 4000 }
}
