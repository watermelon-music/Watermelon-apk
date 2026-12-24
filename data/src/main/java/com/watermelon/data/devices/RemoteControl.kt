package com.watermelon.data.devices

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs

// The same file is in the phone app (data module) and in the Windows app: keep them alike.

/** This device's own player, as the other devices see it. Called on the main thread. */
interface LocalPlayer {
    /** What is playing or paused here, or null. */
    fun state(): LinkState?
    /** The queue around the current song, ready to be sent; null when it can't leave this device. */
    fun handover(): LinkCommand?
    /** Loads the queue of [command]. [startAt] is asked at the last moment, so loading time isn't lost. */
    fun take(command: LinkCommand, startAt: () -> Long)
    /** After [take]: true once it plays (or is loaded, if it should stay paused), null while loading,
     * false if it failed or something else was chosen here meanwhile. */
    fun taken(command: LinkCommand): Boolean?
    fun pause()
    fun resume()
    fun next()
    fun previous()
    fun seek(ms: Long)
    fun volume(value: Float)
}

/**
 * Moves the music between a person's devices, and controls the one it was moved to.
 *
 * Moving never cuts the music: the old device plays on until the new one says it has started, and the
 * new one starts at the second the old one has reached by then.
 */
class RemoteControl(private val link: DeviceLink, private val player: LocalPlayer, private val scope: CoroutineScope) {
    val devices: StateFlow<List<LinkedDevice>> = link.others
    val online: StateFlow<Boolean> = link.online

    private val controlling = MutableStateFlow<String?>(null)
    /** The device this one is controlling, or null when the music is played here. */
    val target: StateFlow<LinkedDevice?> = combine(controlling, link.others) { id, all -> all.firstOrNull { it.id == id } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val _moving = MutableStateFlow<String?>(null)
    /** Where the music is being moved to ([HERE] for this device), until it plays there. */
    val moving: StateFlow<String?> = _moving.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    fun clearMessage() { _message.value = null }

    /** The move this device asked for; [answered] once the other side has said that it is loading the song. */
    private class Move(val token: String, val to: String, val with: String) { var answered = false }
    private var move: Move? = null
    private var waiting: Job? = null
    private var taking: Job? = null
    private var lost: Job? = null

    init {
        scope.launch { link.commands.collect { (from, command) -> onCommand(from, command) } }
        scope.launch { tellOthers() }
        scope.launch {
            // A controlled device that is gone for good; short gaps in the connection don't matter.
            combine(controlling, link.others, link.online) { id, all, on -> on && id != null && all.none { it.id == id } }.distinctUntilChanged().collect { missing ->
                lost?.cancel()
                if (missing) lost = scope.launch {
                    delay(5_000)
                    controlling.value = null
                    _message.value = "The other device isn't available any more"
                }
            }
        }
    }

    private fun name(id: String) = link.others.value.firstOrNull { it.id == id }?.name ?: "the other device"

    /** Plays the current music on the device [id], or here with [HERE]. */
    fun moveTo(id: String) {
        val here = player.state()
        val from = controlling.value
        if (id == from || (id == HERE && from == null && link.others.value.none { it.state?.playing == true })) return
        val source = from ?: if (id == HERE) link.others.value.first { it.state?.playing == true }.id else null
        if (id != HERE && source == null && here?.playing != true) {
            // Nothing plays here: just take over what that device is doing, if anything.
            val there = link.others.value.firstOrNull { it.id == id } ?: return
            if (there.state?.playing == true || here == null) { controlling.value = id; return }
        }
        val token = UUID.randomUUID().toString()
        val sent = when {
            source != null -> link.send(source, LinkCommand("give", token, to = id.takeIf { it != HERE }))
            else -> {
                val music = player.handover() ?: run { _message.value = "This song can only play on this device"; return }
                link.send(id, music.copy(token = token))
            }
        }
        if (!sent) { _message.value = "No connection. Check your internet and try again."; return }
        begin(Move(token, id, source ?: id))
    }

    /** Before showing the list: devices that vanished without a word disappear from it. */
    fun check() = link.check()

    /** While another device is controlled, chosen songs play there. False: play them here. */
    fun playThere(command: LinkCommand?): Boolean {
        val id = controlling.value ?: return false
        val token = UUID.randomUUID().toString()
        if (command == null || !link.send(id, command.copy(token = token))) {
            link.send(id, LinkCommand("pause"))
            controlling.value = null
            return false
        }
        begin(Move(token, id, id))
        return true
    }

    /** The buttons here now act on the device [id]; its music stays where it is. */
    fun control(id: String) { controlling.value = id }

    /** Signed out: the other devices belong to the old account. */
    fun reset() { controlling.value = null; giving.clear(); end() }

    private fun begin(m: Move) {
        move = m
        _moving.value = m.to
        waiting?.cancel()
        waiting = scope.launch {
            // A device that is there answers at once. One that doesn't, or goes away, isn't waited for.
            launch { delay(ANSWER_MS); if (!m.answered) fail("offline") }
            launch { link.others.first { all -> link.online.value && all.none { it.id == m.with } }; fail("offline") }
            delay(TIMEOUT_MS)
            fail(null)
        }
    }

    private fun end() { move = null; _moving.value = null; waiting?.cancel() }

    private fun fail(why: String?) {
        val to = move?.to ?: return
        end()
        val where = if (to == HERE) "this device" else name(to)
        _message.value = if (why == "offline") "That device isn't available any more" else "Couldn't play this on $where"
    }

    /** What the last tap asked for; the other device's answer takes a moment, and a second tap must undo the first. */
    private var asked: Pair<Boolean, Long>? = null

    fun toggle() = command { device ->
        val now = System.nanoTime()
        val playing = asked?.takeIf { now - it.second < 1_500_000_000 }?.first ?: (device.state?.playing == true)
        asked = !playing to now
        if (playing) "pause" else "resume"
    }
    fun next() = command { "next" }
    fun previous() = command { "previous" }
    fun seek(ms: Long) { controlling.value?.let { link.send(it, LinkCommand("seek", position = ms)) } }
    fun volume(value: Float) { controlling.value?.let { link.send(it, LinkCommand("volume", value = value)) } }
    private fun command(action: (LinkedDevice) -> String) { target.value?.let { link.send(it.id, LinkCommand(action(it))) } }

    private fun onCommand(from: String, c: LinkCommand) {
        when (c.action) {
            "play" -> take(from, c)
            "give" -> give(from, c)
            "loading" -> if (move?.token == c.token) move?.answered = true else giving[c.token]?.let { if (it != from) link.send(it, c) }
            "started" -> {
                val m = move
                if (m != null && m.token == c.token) {
                    // Here it was only asked for by someone else, or it is the end of our own move.
                    player.pause()
                    controlling.value = m.to.takeIf { it != HERE }
                    end()
                } else {
                    val asker = giving.remove(c.token)
                    // It came too late and the music plays here: don't play it twice.
                    if (asker == null) link.send(from, LinkCommand("pause"))
                    else {
                        player.pause()
                        if (asker != from) link.send(asker, LinkCommand("started", c.token))
                    }
                }
            }
            "failed" -> if (move?.token == c.token) fail(c.why) else giving.remove(c.token)?.let { if (it != from) link.send(it, c) }
            "pause" -> player.pause()
            "resume" -> player.resume()
            "next" -> player.next()
            "previous" -> player.previous()
            "seek" -> player.seek(c.position)
            "volume" -> player.volume(c.value.coerceIn(0f, 1f))
        }
    }

    /** Moves another device asked this one to make: token to the asking device. */
    private val giving = HashMap<String?, String>()

    private fun give(asker: String, c: LinkCommand) {
        val to = c.to ?: asker
        val music = player.handover()
        if (music == null || !link.send(to, music.copy(token = c.token))) link.send(asker, LinkCommand("failed", c.token))
        else giving[c.token] = asker
    }

    private fun take(from: String, c: LinkCommand) {
        if (c.queue.isEmpty()) return
        val arrived = System.nanoTime()
        move?.let { if (it.token == c.token) it.answered = true }
        link.send(from, LinkCommand("loading", c.token))
        controlling.value = null
        player.pause()
        player.take(c) {
            val at = c.position + if (c.playing) (System.nanoTime() - arrived) / 1_000_000 else 0
            val length = c.queue.getOrNull(c.index)?.ms ?: 0
            if (length > 0) at.coerceAtMost((length - 3_000).coerceAtLeast(0)) else at
        }
        taking?.cancel()
        taking = scope.launch {
            var ok: Boolean? = null
            val until = System.nanoTime() + (TIMEOUT_MS - 3_000) * 1_000_000
            while (ok == null && System.nanoTime() < until) { delay(150); ok = player.taken(c) }
            if (move?.token == c.token) end()
            if (ok == null) player.pause()
            link.send(from, LinkCommand(if (ok == true) "started" else "failed", c.token))
            if (ok != true) _message.value = "Couldn't play this here"
        }
    }

    /** Tells the other devices when something changes here; a playing song's position isn't a change. */
    private suspend fun tellOthers() {
        var told: LinkState? = null
        var toldAt = 0L
        var connected = false
        var playingHere = 0
        while (true) {
            // Play was pressed on this device itself (headphones, notification): it is on its own again.
            playingHere = if (controlling.value != null && move == null && player.state()?.playing == true) playingHere + 1 else 0
            if (playingHere >= 3) controlling.value = null
            if (!link.online.value) connected = false
            else {
                val now = player.state()
                val before = told
                val expected = if (before?.playing == true) before.position + (System.nanoTime() - toldAt) / 1_000_000 else before?.position ?: 0
                val same = connected && (if (now == null || before == null) now == before
                    else now.copy(position = 0) == before.copy(position = 0) && (now.type != "song" || abs(now.position - expected) < 1_500))
                if (!same && link.publish(now)) { told = now; toldAt = System.nanoTime(); connected = true }
            }
            delay(300)
        }
    }

    companion object {
        const val HERE = "here"
        /** Long enough for a PC to fetch a song it doesn't have yet. */
        private const val TIMEOUT_MS = 45_000L
        private const val ANSWER_MS = 6_000L
    }
}
