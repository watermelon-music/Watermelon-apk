package com.watermelon.app.updater

import android.content.Context
import com.watermelon.app.BuildConfig
import com.watermelon.data.inbox.AppInbox
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Finds, downloads and offers app updates. Lives as long as the app, not the screen, so rotating or
 * recreating the activity neither loses a download nor leaves a check hanging.
 * Everything runs on the main thread, so the steps below never overlap.
 */
@Singleton
class UpdateController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val inbox: AppInbox
) {
    /** Where the update is; every stage but [None] belongs to one release. */
    sealed interface State {
        data object None : State
        sealed interface Known : State { val info: AppUpdater.UpdateInfo }
        /** Found, not downloading (the user cancelled). */
        data class Available(override val info: AppUpdater.UpdateInfo) : Known
        data class Downloading(override val info: AppUpdater.UpdateInfo, val percent: Int) : Known
        data class Ready(override val info: AppUpdater.UpdateInfo, val apk: File) : Known
        data class Failed(override val info: AppUpdater.UpdateInfo) : Known
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _state = MutableStateFlow<State>(State.None)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _dialogOpen = MutableStateFlow(false)
    val dialogOpen: StateFlow<Boolean> = _dialogOpen.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var askedByUser = false
    private var lastCheckAt = 0L

    init {
        scope.launch { inbox.checkRequests.collect { check(byUser = true) } }
        scope.launch { inbox.openUpdate.collect { open() } }
    }

    /** On launch and whenever the app comes back to the screen: at most every 30 minutes. */
    fun checkIfDue() {
        if (System.currentTimeMillis() - lastCheckAt > CHECK_EVERY_MS) check(byUser = false)
    }

    /** From the notification or the bell. After a restart the release has to be looked up again. */
    fun open() {
        if (_state.value is State.Known) _dialogOpen.value = true else check(byUser = true)
    }

    fun hide() { _dialogOpen.value = false }

    fun check(byUser: Boolean) {
        askedByUser = askedByUser || byUser
        if (checkJob?.isActive == true) return
        inbox.setCheckState(AppInbox.CheckState.Checking)
        checkJob = scope.launch {
            val result = AppUpdater.checkForUpdateResult(BuildConfig.VERSION_NAME)
            val open = askedByUser
            askedByUser = false
            // A failed check doesn't count, so the next return to the app tries again.
            if (result.isSuccess) lastCheckAt = System.currentTimeMillis()
            val info = result.getOrNull()
            inbox.setCheckState(
                when {
                    result.isFailure -> AppInbox.CheckState.Failed
                    info == null -> AppInbox.CheckState.UpToDate
                    else -> AppInbox.CheckState.Available(info.version)
                }
            )
            if (info != null) found(info, open)
        }
    }

    private fun found(info: AppUpdater.UpdateInfo, open: Boolean) {
        val before = _state.value
        val isNew = (before as? State.Known)?.info?.version != info.version
        if (isNew) {
            // A newer release replaces whatever was downloading or waiting to be installed.
            downloadJob?.cancel()
            _state.value = State.Available(info)
        }
        if (isNew || open) _dialogOpen.value = true
        inbox.setUpdate(AppInbox.UpdateNotice(info.version, info.changelog))
        UpdateNotifier.notifyOnce(context, info)
        if (isNew || before is State.Failed) download()
    }

    /** Downloads in the background; the pop-up returns with "Install now" when it's done. */
    fun download() {
        val known = _state.value as? State.Known ?: return
        if (known is State.Downloading || (known is State.Ready && known.apk.exists())) return
        val info = known.info
        _state.value = State.Downloading(info, 0)
        downloadJob = scope.launch {
            val apk = AppUpdater.downloadApk(context, info) { percent ->
                // Only while this download is the current one (it may just have been cancelled).
                _state.compareAndSetPercent(info, percent)
            }
            if (apk != null) {
                _state.value = State.Ready(info, apk)
                _dialogOpen.value = true
            } else {
                _state.value = State.Failed(info)
            }
        }
    }

    private fun MutableStateFlow<State>.compareAndSetPercent(info: AppUpdater.UpdateInfo, percent: Int) {
        val now = value
        if (now is State.Downloading && now.info.version == info.version && now.percent != percent) {
            compareAndSet(now, now.copy(percent = percent))
        }
    }

    fun cancelDownload() {
        val now = _state.value as? State.Downloading ?: return
        downloadJob?.cancel()
        _state.value = State.Available(now.info)
    }

    private companion object {
        const val CHECK_EVERY_MS = 30 * 60_000L
    }
}
