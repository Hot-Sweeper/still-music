package app.still.music

import android.content.Context
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.media.MediaRouter2.RoutingController
import android.media.RouteDiscoveryPreference
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

/** The app side of the system output switcher. Owned by PlaybackService, on the main thread. */
@RequiresApi(34)
internal class ConnectRouter(private val context: Context) : MediaRouter2.RouteCallback(), DefaultLifecycleObserver {
    private val main = Handler(Looper.getMainLooper())
    private var router: MediaRouter2? = null
    private var requested: String? = null
    private var owner: String? = null
    private var scanning = false
    private val endScan = Runnable { discover(false) }
    private val retry = Runnable {
        if (router != null && Connect.remote != null && ConnectRouteProvider.bound?.busy != true) {
            discover(true)
            mirror()
        }
    }
    private val forgetRequest = Runnable { requested = null }

    private val transfers = object : MediaRouter2.TransferCallback() {
        override fun onTransfer(oldController: RoutingController, newController: RoutingController) {
            val r = router ?: return
            main.removeCallbacks(forgetRequest)
            requested = null
            if (scanning) discover(false)
            if (newController == r.systemController) Connect.refreshOutput()
            if (newController == r.systemController && oldController != r.systemController) {
                // Android creates a system controller for the phone, wired audio or Bluetooth.
                // A provider release alone can just mean teardown and must never start playback.
                oldController.release()
                if (Connect.remote != null) {
                    Connect.playOn(null)
                    main.postDelayed(retry, Connect.SWITCH_MS)
                }
            }
        }

        override fun onTransferFailure(requestedRoute: MediaRoute2Info) {
            val id = requestedRoute.extras?.getString(ConnectRouteProvider.deviceKey) ?: return
            if (id != requested) return
            main.removeCallbacks(forgetRequest)
            requested = null
            // The owner may already have changed while Android was creating the controller.
            if (id != Connect.remote?.id) mirror()
        }
    }

    // Android can defer binding while the screen is off or the app is in the background.
    // Retry once on returning to the app, even if the same computer still owns the song.
    override fun onStart(owner: LifecycleOwner) {
        if (!scanning) retry.run()
    }

    private fun discover(active: Boolean) {
        val r = router ?: return
        main.removeCallbacks(endScan)
        scanning = active
        // LIVE_AUDIO lets System UI offer its own outputs for the trip back to the phone.
        val features = listOf(ConnectRouteProvider.FEATURE, MediaRoute2Info.FEATURE_LIVE_AUDIO)
        r.registerRouteCallback(context.mainExecutor, this, RouteDiscoveryPreference.Builder(features, active).build())
        if (active) main.postDelayed(endScan, Connect.SWITCH_MS)
    }

    fun refresh() {
        if (!Sync.connected || !Connect.attached) return close()
        ConnectRouteProvider.bound?.refresh()
        if (router == null) {
            try {
                val r = MediaRouter2.getInstance(context)
                r.registerTransferCallback(context.mainExecutor, transfers)
                router = r
                discover(false)
                ProcessLifecycleOwner.get().lifecycle.addObserver(this)
            } catch (e: RuntimeException) {
                // A missing system router must not take down playback or the volume keys.
                Log.w("StillMusic", "System output switcher unavailable", e)
                close()
                return
            }
        }
        val id = Connect.remote?.id
        if (id != owner) {
            owner = id
            // Wake our self-scan-only provider for a remote session that started outside
            // the picker. Once routed, Android keeps it bound without an active scan.
            if (id == null) discover(false) else if (!scanning) retry.run()
        }
        mirror()
    }

    override fun onRoutesUpdated(routes: List<MediaRoute2Info>) {
        // The local chip belongs to Android. Follow its selected output without
        // publishing a duplicate phone route through the remote provider.
        Connect.refreshOutput()
        mirror()
    }

    private fun mirror() {
        val r = router ?: return
        val id = Connect.remote?.id ?: return
        val provider = ConnectRouteProvider.bound ?: return
        if (requested != null || provider.busy || Connect.handoff?.let { it.to == null && it.state == Handoff.State.Going } == true) return
        val route = r.routes.firstOrNull {
            ConnectRouteProvider.FEATURE in it.features && it.extras?.getString(ConnectRouteProvider.deviceKey) == id
        } ?: return
        // Going through transferTo gives the app a real controller. An unsolicited session
        // would show a name but Android could not transfer it back to a system output.
        requested = id
        // An unbind during controller creation can leave the request without a callback.
        main.postDelayed(forgetRequest, Connect.SWITCH_MS)
        r.setOnGetControllerHintsListener { Bundle().apply { putBoolean(ConnectRouteProvider.MIRROR, true) } }
        try {
            r.transferTo(route)
        } finally {
            r.setOnGetControllerHintsListener(null)
        }
    }

    fun close() {
        ConnectRouteProvider.bound?.refresh()
        main.removeCallbacksAndMessages(null)
        val r = router ?: return
        router = null
        ProcessLifecycleOwner.get().lifecycle.removeObserver(this)
        r.unregisterTransferCallback(transfers)
        r.unregisterRouteCallback(this)
        requested = null
        owner = null
        scanning = false
    }
}
