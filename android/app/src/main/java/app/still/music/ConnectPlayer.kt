package app.still.music

import android.os.Build
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player.Commands
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures

/** The system's player while another device owns the session. No decoder or audio focus. */
@OptIn(UnstableApi::class)
internal class ConnectPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
    private val device = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE)
        .setMaxVolume(RemoteVolume.STEPS)
        .apply { if (Build.VERSION.SDK_INT >= 34) setRoutingControllerId(ConnectRouteProvider.SESSION) }
        .build()
    @Suppress("DEPRECATION")
    private val commands = Commands.Builder().addAll(
        COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE, COMMAND_GET_METADATA,
        COMMAND_PLAY_PAUSE, COMMAND_STOP, COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        COMMAND_GET_DEVICE_VOLUME, COMMAND_SET_DEVICE_VOLUME, COMMAND_ADJUST_DEVICE_VOLUME,
        COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
    ).build()

    fun refresh() = invalidateState()

    override fun getState(): State {
        val id = Connect.remoteTrackId().orEmpty()
        val track = StillMusicApp.instance.library.now.track(id)
        val meta = MediaMetadata.Builder().setTitle(track?.title ?: id).setArtist(track?.artist)
            .setAlbumTitle(track?.album).apply { if (track != null) art(track, this) }.build()
        val item = MediaItem.Builder().setMediaId(id).setMediaMetadata(meta).build()
        val song = MediaItemData.Builder(id).setMediaItem(item).setMediaMetadata(meta).setIsSeekable(true)
        val duration = Connect.remoteDur()
        if (duration > 0) song.setDurationUs((duration * 1_000_000).toLong())
        return State.Builder().setAvailableCommands(commands)
            .setPlaylist(listOf(song.build())).setPlaybackState(STATE_READY)
            .setPlayWhenReady(Connect.remotePlaying, PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            .setContentPositionMs((Connect.remotePos() * 1000).toLong().coerceAtLeast(0))
            .apply {
                // Leave the system rocker on the local music stream for older homes.
                if (!RemoteVolume.unsupported)
                    setDeviceInfo(device).setDeviceVolume(RemoteVolume.units).setIsDeviceMuted(RemoteVolume.level == 0)
            }
            .build()
    }

    /** The cover the lock screen shows for the song on the other device, the way the phone's own songs carry it (PlaybackService.resolve). */
    private var artTried: String? = null
    private fun art(t: Track, b: MediaMetadata.Builder) {
        if (MediaArt.real(t)) {
            MediaArt.uri(t)?.let(b::setArtworkUri)
            return
        }
        val drawn = MediaArt.cached(t)
        if (drawn != null) { b.setArtworkData(drawn, MediaMetadata.PICTURE_TYPE_FRONT_COVER); return }
        // A drawn cover is made off the main thread once, then the state is read again with it.
        val key = t.id + "|" + MediaArt.signature(t)
        if (artTried == key) return
        artTried = key
        StillMusicApp.io {
            val made = kotlinx.coroutines.runBlocking { MediaArt.make(t) }
            if (made != null) StillMusicApp.instance.main.post { if (Connect.remoteTrackId() == t.id) invalidateState() }
        }
    }

    private inline fun perform(action: () -> Unit) = Futures.immediateVoidFuture().also {
        if (Connect.remote != null) action()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean) = perform { Connect.setRemotePlaying(playWhenReady) }
    override fun handleStop() = perform { Connect.tell("pause") }
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int) = perform {
        when (seekCommand) {
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> Connect.tell("next")
            COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> Connect.tell("prev")
            else -> Connect.tell("seek", positionMs.coerceAtLeast(0) / 1000.0)
        }
    }
    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int) = perform { RemoteVolume.setUnits(deviceVolume) }
    override fun handleIncreaseDeviceVolume(flags: Int) = perform { RemoteVolume.adjust(1) }
    override fun handleDecreaseDeviceVolume(flags: Int) = perform { RemoteVolume.adjust(-1) }
    override fun handleSetDeviceMuted(muted: Boolean, flags: Int) = perform { RemoteVolume.mute(muted) }
}
