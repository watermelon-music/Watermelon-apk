package com.watermelon.domain.config

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Switches the developer can flip without a new release. They come from two places (Firebase and
 * the bot's remote_config table); each keeps its own answer, and a switch is on if either says so,
 * so the one that answers last can't undo the other.
 */
object KillSwitchConfig {
    enum class Source { FIREBASE, SERVER }

    data class Switches(
        val disableYouTube: Boolean = false,
        val disableAudius: Boolean = false,
        val disableJamendo: Boolean = false,
        val forceUpdate: Boolean = false,
        val maintenanceMode: Boolean = false
    ) {
        infix fun or(o: Switches) = Switches(
            disableYouTube || o.disableYouTube,
            disableAudius || o.disableAudius,
            disableJamendo || o.disableJamendo,
            forceUpdate || o.forceUpdate,
            maintenanceMode || o.maintenanceMode
        )
    }

    private val reported = HashMap<Source, Switches>()
    private val _current = MutableStateFlow(Switches())
    val current: StateFlow<Switches> = _current.asStateFlow()

    @Synchronized
    fun report(source: Source, switches: Switches) {
        reported[source] = switches
        _current.value = reported.values.fold(Switches()) { all, one -> all or one }
    }
}
