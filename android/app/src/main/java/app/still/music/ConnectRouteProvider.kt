package app.still.music

import android.annotation.SuppressLint
import android.media.MediaRoute2Info
import android.media.MediaRoute2ProviderService
import android.media.RoutingSessionInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi

/**
 * One Still session, one selected device. The router and PlaybackService live in this process
 * and call us on the main thread. Binding this service alone never opens a connection to home.
 */
@RequiresApi(34)
class ConnectRouteProvider : MediaRoute2ProviderService() {
    internal companion object {
        // System UI accepts the provider's original session id when the media session has the
        // same package. Media3 passes this id through to the platform VolumeProvider.
        const val SESSION = "still-connect"
        const val FEATURE = "app.still.music.STILL_CONNECT"
        const val MIRROR = "app.still.music.MIRROR"
        // Android qualifies route ids when sending them to routers. Keep our id in the extras.
        val deviceKey = "app.still.music.device.${Connect.run}"

        var bound: ConnectRouteProvider? = null
            private set
    }

    private val main = Handler(Looper.getMainLooper())
    private data class Request(val id: Long, val device: String, val create: Boolean)
    private var pending: Request? = null
    private val timeout = Runnable { cancel(REASON_NETWORK_ERROR) }
    internal var routes = emptyList<MediaRoute2Info>()
        private set
    internal val busy get() = pending != null || getSessionInfo(SESSION) != null

    override fun onCreate() {
        super.onCreate()
        bound = this
        refresh()
    }

    override fun onDestroy() {
        bound = null
        cancel(REASON_ROUTE_NOT_AVAILABLE)
        release()
        super.onDestroy()
    }

    // These two type constants were made public in API 35. Android 14 already maps both
    // integer values to the corresponding icons in SettingsLib's InfoMediaDevice.
    @SuppressLint("InlinedApi")
    private fun route(device: Device, selected: Boolean): MediaRoute2Info =
        MediaRoute2Info.Builder(device.id, device.name.ifBlank { getString(R.string.app_name) })
            .setType(when (device.kind) {
                "phone" -> MediaRoute2Info.TYPE_REMOTE_SMARTPHONE
                "tablet" -> MediaRoute2Info.TYPE_REMOTE_TABLET
                "watch" -> MediaRoute2Info.TYPE_REMOTE_SMARTWATCH
                else -> MediaRoute2Info.TYPE_REMOTE_COMPUTER
            })
            .addFeature(FEATURE)
            .addFeature(MediaRoute2Info.FEATURE_REMOTE_PLAYBACK)
            .addFeature(MediaRoute2Info.FEATURE_REMOTE_AUDIO_PLAYBACK)
            .setVisibilityRestricted(setOf(packageName))
            .setExtras(Bundle().apply { putString(deviceKey, device.id) })
            .apply {
                if (selected) {
                    setClientPackageName(packageName)
                    setConnectionState(MediaRoute2Info.CONNECTION_STATE_CONNECTED)
                    setVolumeHandling(if (RemoteVolume.unsupported) MediaRoute2Info.PLAYBACK_VOLUME_FIXED else MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE)
                    setVolumeMax(RemoteVolume.STEPS)
                    setVolume(RemoteVolume.units)
                }
            }.build()

    /** Called with the same snapshot as ConnectPlayer, including optimistic volume changes. */
    internal fun refresh() {
        val active = Connect.attached && Sync.connected
        val owner = Connect.remote?.takeIf { active && it.id.isNotBlank() }
        // The session may arrive before the list, or survive a short interruption to the line.
        val devices = if (!active) emptyList() else (listOfNotNull(owner) + Connect.others)
            .filter { it.id.isNotBlank() }.distinctBy { it.id }
        val next = devices.map { route(it, it.id == owner?.id) }
        if (next != routes) {
            routes = next
            notifyRoutes(next)
        }

        val previous = getSessionInfo(SESSION)
        val request = pending
        val arrived = request != null && request.device == owner?.id
        if (arrived) {
            main.removeCallbacks(timeout)
            pending = null
        } else if (request != null && devices.none { it.id == request.device }) {
            cancel(REASON_ROUTE_NOT_AVAILABLE)
        }
        if (owner == null) {
            release()
            return
        }
        if (previous == null && !arrived) return

        val selected = next.first()
        val session = RoutingSessionInfo.Builder(SESSION, packageName)
            .setName(selected.name)
            .addSelectedRoute(selected.id)
            .setVolumeHandling(selected.volumeHandling)
            .setVolumeMax(selected.volumeMax)
            .setVolume(selected.volume)
            .apply { for (other in next.drop(1)) addTransferableRoute(other.id) }
            .build()
        if (previous == null && request?.create == true) notifySessionCreated(request.id, session)
        else if (previous != null && previous != session) notifySessionUpdated(session)
    }

    override fun onCreateSession(requestId: Long, packageName: String, routeId: String, sessionHints: Bundle?) {
        // A request mirroring an existing owner can arrive after it has changed. It must
        // never move the music back to the previous owner.
        if (packageName != this.packageName || getSessionInfo(SESSION) != null ||
            sessionHints?.getBoolean(MIRROR) == true && Connect.remote?.id != routeId) {
            return notifyRequestFailed(requestId, REASON_REJECTED)
        }
        select(Request(requestId, routeId, create = true))
    }

    override fun onTransferToRoute(requestId: Long, sessionId: String, routeId: String) {
        if (sessionId != SESSION || getSessionInfo(SESSION) == null)
            return notifyRequestFailed(requestId, REASON_INVALID_COMMAND)
        select(Request(requestId, routeId, create = false))
    }

    private fun select(request: Request) {
        val owner = Connect.remote
        val device = owner?.takeIf { it.id == request.device } ?: Connect.others.find { it.id == request.device }
        if (device == null || !Connect.attached || !Sync.connected || routes.none { it.id == request.device })
            return notifyRequestFailed(request.id, REASON_ROUTE_NOT_AVAILABLE)
        cancel(REASON_REJECTED)
        pending = request
        // Keep the old selection until the destination actually claims the song.
        if (device.id != owner?.id) {
            Connect.playOn(device)
            main.postDelayed(timeout, Connect.SWITCH_MS)
        } else refresh()
    }

    private fun cancel(reason: Int) {
        main.removeCallbacks(timeout)
        pending?.let { notifyRequestFailed(it.id, reason) }
        pending = null
    }

    private fun release() {
        if (getSessionInfo(SESSION) != null) notifySessionReleased(SESSION)
    }

    override fun onReleaseSession(requestId: Long, sessionId: String) {
        if (sessionId != SESSION) return notifyRequestFailed(requestId, REASON_INVALID_COMMAND)
        cancel(REASON_REJECTED)
        release()
    }

    override fun onSetSessionVolume(requestId: Long, sessionId: String, volume: Int) {
        if (sessionId != SESSION || getSessionInfo(SESSION) == null || RemoteVolume.unsupported)
            return notifyRequestFailed(requestId, REASON_INVALID_COMMAND)
        RemoteVolume.setUnits(volume)
    }

    override fun onSetRouteVolume(requestId: Long, routeId: String, volume: Int) {
        if (routeId != Connect.remote?.id) return notifyRequestFailed(requestId, REASON_ROUTE_NOT_AVAILABLE)
        onSetSessionVolume(requestId, SESSION, volume)
    }

    // Connect transfers a single player. It cannot add or remove speakers in a group.
    override fun onSelectRoute(requestId: Long, sessionId: String, routeId: String) = notifyRequestFailed(requestId, REASON_INVALID_COMMAND)
    override fun onDeselectRoute(requestId: Long, sessionId: String, routeId: String) = notifyRequestFailed(requestId, REASON_INVALID_COMMAND)
}
