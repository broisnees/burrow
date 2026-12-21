package app.burrow.android.data

import android.content.Context
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import com.google.android.play.core.ktx.requestAppUpdateInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Where an in-app update stands. Play does the download and install; Burrow only asks and shows progress. */
sealed interface UpdateState {
    /** Not checked yet, or the app didn't come from Google Play (sideloaded, debug build). */
    data object Unknown : UpdateState
    data object UpToDate : UpdateState
    data class Available(val versionCode: Int) : UpdateState
    data class Downloading(val progress: Float) : UpdateState
    /** Downloaded in the background: one restart installs it. */
    data object Ready : UpdateState
}

/**
 * Play in-app updates (https://developer.android.com/guide/playcore/in-app-updates).
 * Talks to the Play Store app over IPC, so Burrow still needs no INTERNET permission.
 *
 * Normal releases use the flexible flow: Settings offers the update, it downloads while the app stays usable,
 * and a restart installs it. A release published with in-app update priority 4 or 5, or one the phone has
 * ignored for [STALE_DAYS], uses the immediate flow and blocks the app until it's installed.
 */
class AppUpdates(context: Context, private val scope: CoroutineScope) {
    private val manager = AppUpdateManagerFactory.create(context)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Unknown)
    val state: StateFlow<UpdateState> = _state

    /** Set by the visible activity; the Play update screens need it to start. */
    var launcher: ActivityResultLauncher<IntentSenderRequest>? = null

    private var info: AppUpdateInfo? = null
    private var lastCheck = 0L
    /** Don't push the immediate flow again after the user backed out of it in this process. */
    private var immediateDeclined = false

    private val listener = InstallStateUpdatedListener { s ->
        _state.value = when (s.installStatus()) {
            InstallStatus.PENDING, InstallStatus.DOWNLOADING -> UpdateState.Downloading(
                if (s.totalBytesToDownload() > 0) s.bytesDownloaded().toFloat() / s.totalBytesToDownload() else 0f)
            InstallStatus.DOWNLOADED -> UpdateState.Ready
            InstallStatus.FAILED, InstallStatus.CANCELED -> info?.let { UpdateState.Available(it.availableVersionCode()) } ?: UpdateState.Unknown
            else -> _state.value
        }
    }

    init { manager.registerListener(listener) }

    /** Called on every resume. Hits Play at most every [CHECK_EVERY_MS], except to finish an update already underway. */
    fun check(force: Boolean = false) {
        scope.launch {
            val now = System.currentTimeMillis()
            val busy = _state.value is UpdateState.Downloading || _state.value is UpdateState.Ready
            if (!force && !busy && now - lastCheck < CHECK_EVERY_MS) return@launch
            val i = runCatching { manager.requestAppUpdateInfo() }
                .onFailure { Log.i(TAG, "Update check unavailable: ${it.message}") }
                .getOrNull() ?: return@launch
            lastCheck = now
            info = i
            when {
                i.installStatus() == InstallStatus.DOWNLOADED -> _state.value = UpdateState.Ready
                i.installStatus() == InstallStatus.DOWNLOADING || i.installStatus() == InstallStatus.PENDING ->
                    _state.value = UpdateState.Downloading(
                        if (i.totalBytesToDownload() > 0) i.bytesDownloaded().toFloat() / i.totalBytesToDownload() else 0f)
                // An immediate update the user left half way: Play requires picking it back up.
                i.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS ->
                    start(i, AppUpdateType.IMMEDIATE)
                i.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE -> {
                    _state.value = UpdateState.Available(i.availableVersionCode())
                    val urgent = i.updatePriority() >= 4 || (i.clientVersionStalenessDays() ?: 0) >= STALE_DAYS
                    if (urgent && !immediateDeclined && i.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE)) start(i, AppUpdateType.IMMEDIATE)
                }
                else -> _state.value = UpdateState.UpToDate
            }
        }
    }

    /** The user tapped Update in Settings. */
    fun download() {
        val i = info ?: return check(force = true)
        val type = if (i.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)) AppUpdateType.FLEXIBLE else AppUpdateType.IMMEDIATE
        start(i, type)
    }

    /** Restarts the app into the downloaded version. */
    fun install() { manager.completeUpdate() }

    /** The Play update screen closed without accepting. */
    fun onFlowResult(accepted: Boolean, immediate: Boolean) {
        if (!accepted && immediate) immediateDeclined = true
    }

    var lastFlowImmediate = false
        private set

    private fun start(i: AppUpdateInfo, type: Int) {
        val l = launcher ?: return
        lastFlowImmediate = type == AppUpdateType.IMMEDIATE
        runCatching { manager.startUpdateFlowForResult(i, l, AppUpdateOptions.newBuilder(type).build()) }
            .onFailure { Log.w(TAG, "Update flow failed to start", it) }
    }

    companion object {
        private const val TAG = "AppUpdates"
        private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
        private const val STALE_DAYS = 30
    }
}
