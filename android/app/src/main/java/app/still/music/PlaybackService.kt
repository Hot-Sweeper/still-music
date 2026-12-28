package app.still.music

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.core.content.IntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.random.Random

/**
 * The player: ExoPlayer in a media session service. It owns the sound and
 * is the only thing in the app that asks for audio focus, so nothing can
 * take the music away from itself (0.2's "plays a moment, then stops": the
 * WebView's own player and this service each asked for focus, and each
 * request made the other pause). Media3 gives the notification, the lock
 * screen, headphones and Bluetooth buttons, focus with ducking, pausing
 * when headphones come out, and the wake and Wi-Fi locks while playing.
 *
 * Songs are played from the phone's own copy when the mirror has it, else
 * streamed from home. Each song's own balance, width and volume, and its
 * level (Even out loudness: one static gain per song, turned up only as far
 * as its own peak allows, [Peaks]) pass through [SongSoundProcessor]; the EQ
 * preset is Android's Equalizer effect on the player's audio session
 * (app/chain.js, simplified). Nothing on the way rides the level: no
 * compressor, no limiter, no LoudnessEnhancer.
 *
 * Still Connect (Connect.kt) hears from here when playing starts, pauses,
 * seeks or the queue changes, and drives this player through [PlayerHere]:
 * when another device plays, the player rests with that device's queue at
 * its song, ready to take over. The system controls follow ConnectPlayer.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    internal var session: MediaSession? = null
    private var failures = 0
    private var failedAt = 0L
    private val soundChanged: () -> Unit = { applySound(); xf.replan() }
    private val lib get() = StillMusicApp.instance.library
    private val main get() = StillMusicApp.instance.main
    private var here: PlayerHere? = null
    private val keepPlace = object : Runnable {
        override fun run() { cur?.player?.let { save(it); heard(it) }; main.postDelayed(this, 10_000) }
    }

    /*
     * Two decks, so one song can play under the next (Smart crossfade, Crossfade.kt). The session, the
     * notification, the lock screen, Bluetooth, Still Connect and the queue always follow one of them: the
     * current deck, which also holds audio focus and pauses when headphones come out. At a handover the
     * spare, already playing the new song under the old one, becomes the current deck in one step; the old
     * one keeps only its song and plays its curve out, then stops and lets go of everything.
     */
    internal val decks = ArrayList<PlayerDeck>(2)
    internal var cur: PlayerDeck? = null
    private val spare get() = decks.firstOrNull { it !== cur }
    /** The deck still playing out the song before (after a handover), until its part is over. */
    private var old: PlayerDeck? = null
    private val attrs = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
    internal val xf = Crossfade(Decks())

    private var outputs: ConnectRouter? = null
    private val remoteState = ConnectPlayer()
    // BasePlayer otherwise ignores skips at the ends of its timeline. The desktop
    // alone knows whether to wrap, restart, or extend the queue.
    private val remotePlayer = object : ForwardingPlayer(remoteState) {
        override fun seekToNext() = Connect.tell("next")
        override fun seekToNextMediaItem() = seekToNext()
        override fun seekToPrevious() = Connect.tell("prev")
        override fun seekToPreviousMediaItem() = seekToPrevious()
    }
    private lateinit var localPlayer: Player

    // A cold notification or headset start can arrive while the saved local queue
    // is being restored, before the home has said which speakers own it.
    private fun local(deck: ExoPlayer) = object : ForwardingPlayer(deck) {
        override fun play() = setPlayWhenReady(true)
        override fun pause() = setPlayWhenReady(false)
        override fun setPlayWhenReady(play: Boolean) {
            byNow()?.let { Touches.did(if (play) "play" else "pause", it) }
            Connect.whenRouted {
                if (Connect.remote != null) Connect.setRemotePlaying(play)
                else if (cur?.player === deck) deck.playWhenReady = play
            }
        }

        // The controller's insertions arrive here after lookup. Connect edits, restored
        // queues and the picker itself go straight to the deck and never start this timer.
        override fun addMediaItems(index: Int, mediaItems: List<MediaItem>) {
            if (mediaItems.isEmpty() || !mediaItems.all { it.mediaMetadata.extras?.getBoolean(QUEUED) == true }) {
                super.addMediaItems(index, mediaItems)
                return listArrived(deck)
            }
            if (cur?.player !== deck || !Connect.mine() || following) return
            insertQueued(deck, mediaItems, mediaItems.first().mediaMetadata.extras?.getBoolean(PLAY_NEXT) == true)
            picks.moodSoon()
        }

        override fun addMediaItems(mediaItems: List<MediaItem>) {
            super.addMediaItems(mediaItems)
            listArrived(deck)
        }

        // Every skip by hand that reaches the session (the app's Next, the notification, lock screen, headphones,
        // the car) goes to the skip path's first song when the song is left early (QueuePicks.next, docs/mood.md).
        override fun seekToNext() { didHere("next"); if (cur?.player !== deck || !picks.next(deck)) super.seekToNext() }
        override fun seekToNextMediaItem() { didHere("next"); if (cur?.player !== deck || !picks.next(deck)) super.seekToNextMediaItem() }

        // Previous and the cover swiped back, from every control: to the song before, this one only gave way to it.
        override fun seekToPrevious() { didHere("prev"); if (cur?.player === deck) leavingBack(deck, item = false); super.seekToPrevious() }
        override fun seekToPreviousMediaItem() { didHere("prev"); if (cur?.player === deck) leavingBack(deck, item = true); super.seekToPreviousMediaItem() }
        private fun didHere(a: String) { if (cur?.player === deck) byNow()?.let { Touches.did(a, it) } }

        // A song further down Up next chosen (a row, a car's queue): Still's songs before it were passed over (docs/signals.md).
        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            val past = if (cur?.player === deck && Connect.mine() && !following) Touches.jumping(deck, mediaItemIndex) else emptyList()
            super.seekTo(mediaItemIndex, positionMs)
            Touches.passed(past)
        }
        override fun seekToDefaultPosition(mediaItemIndex: Int) {
            val past = if (cur?.player === deck && Connect.mine() && !following) Touches.jumping(deck, mediaItemIndex) else emptyList()
            super.seekToDefaultPosition(mediaItemIndex)
            Touches.passed(past)
        }
    }

    /**
     * Who sent the command the session is handling now, for the diary: the app, the notification or the lock screen (the
     * same controller; the screen being locked tells them apart), a car, or another app. Null when nothing asked (the
     * player's own steps).
     */
    private fun byNow(): String? {
        val s = session ?: return null
        val c = runCatching { s.controllerForCurrentRequest }.getOrNull() ?: return null
        return when {
            s.isMediaNotificationController(c) ->
                if (getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true) "lock" else "notification"
            s.isAutomotiveController(c) || s.isAutoCompanionController(c) -> "car"
            c.packageName == packageName -> "app"
            else -> "other"
        }
    }

    /**
     * The rest of a list arrives around a tapped song (Playback.startHere) while shuffle is on: the tapped song plays
     * first, the rest in its list's round (ShuffleMemory). Both halves arrive a moment apart, so it is ordered once.
     */
    private fun listArrived(deck: ExoPlayer) {
        if (cur?.player !== deck || !Connect.mine() || following) return
        if (!deck.shuffleModeEnabled) {
            // A radio starts with its seed alone. Its first next slot, and its two paths on, are there only now.
            if (Stats.radioSeed != null) { picks.keepPair(); picks.listArrived() }
            return
        }
        main.removeCallbacks(reshuffle)
        main.postDelayed(reshuffle, 120)
    }
    private val reshuffle = Runnable { cur?.player?.takeIf { it.shuffleModeEnabled && !following && Connect.mine() }?.let(::spreadShuffle) }

    private fun route() {
        val s = session ?: return
        if (Build.VERSION.SDK_INT >= 34) outputs?.refresh()
        val remote = Connect.remote != null
        if (remote) remoteState.refresh()
        val target = if (remote) remotePlayer else localPlayer
        if (s.player !== target) {
            s.player = target
            if (remote) Connect.hold("remote") else Connect.release("remote")
        }
        refreshLike()
        card.soon()
    }

    /** What Still Control's and Still Launcher's music card shows and does (docs/session.md). */
    private val card by lazy { SessionCard(this, { session }, { cur?.player }) }

    override fun onCreate() {
        super.onCreate()
        repeat(2) { decks += makeDeck(focus = it == 0) }
        val first = decks[0]
        cur = first
        val player = first.player
        restore(player)
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) })
        // At rest while another device plays: no notification for a player that has nothing to say.
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)
        localPlayer = local(player)
        session = MediaSession.Builder(this, localPlayer)
            .setCallback(callback)
            // Home's covers are read here, so the token in their address never goes into the session (MediaArt.uri).
            .setBitmapLoader(androidx.media3.session.CacheBitmapLoader(SessionArt(androidx.media3.datasource.DataSourceBitmapLoader(this))))
            .setSessionActivity(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        Connect.onRouteChanged = ::route
        Connect.onWatchedChanged = { decks.forEach(::wakeFor) }
        RemoteVolume.controller = android.media.session.MediaController(this, session!!.platformToken)
        route()
        Sound.listen(soundChanged)
        Speed.listen(speedChanged)
        Xfade.listen(xfadeChanged)
        picks.start()
        Touches.replan = { ms -> picks.touched(ms) }
        ShuffleMemory.onChange = { card.soon() }
        MoodTree.onChange = { card.soon() }
        PlayerShown.onChange = { card.soon() }
        SignalLog.warm()
        nextHere = { p -> picks.next(p) }
        queuedHere = { picks.moodSoon() }
        levelReference = lib.now.levelReference
        lib.listen(libraryChanged)
        refreshLike()
        mediaControlsChanged()
        here = PlayerHere(this, { cur }) { cur!!.player }.also(Connect::attach)
        if (Build.VERSION.SDK_INT >= 34) outputs = ConnectRouter(applicationContext).also { it.refresh() }
    }

    /** One deck: an ExoPlayer whose sound passes the song's own settings, the blend and the reverb on its way out. */
    private fun makeDeck(focus: Boolean): PlayerDeck {
        val blend = app.still.music.audio.BlendProcessor { job -> main.post { blendDone(job) } }
        lateinit var deck: PlayerDeck
        val visualClock = VisualClock()
        val space = app.still.music.audio.SpaceProcessor { deck.reverb }
        val song = SongSoundProcessor(level = { id -> Sound.levelFor(lib.now.track(id), deck.eqTop) })
        // Last, so it hears what is heard: the playing bars' and the mark's levels (LiveLevels), analysed only while drawn.
        val tap = app.still.music.audio.LevelTap()
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink =
                // Each song's own sound first (SongSound.kt), then the blend and the space. Speed is the audio
                // output's own (no drain of the processors at every step of a glide).
                soundSink(context, enableFloatOutput = false, enableAudioOutputPlaybackParams = true, sound = song, blend, space, tap)
            // The player wakes about once a second while the output buffer is full, and checks its clock and its
            // timed messages only then. In the seconds before a blend starts it looks every 10 ms, so the start
            // lands on the planned millisecond; the rest of the time it sleeps as before.
            override fun buildAudioRenderers(context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                                             enableDecoderFallback: Boolean, audioSink: androidx.media3.exoplayer.audio.AudioSink, eventHandler: android.os.Handler,
                                             eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener, out: ArrayList<androidx.media3.exoplayer.Renderer>) {
                out.add(object : androidx.media3.exoplayer.audio.MediaCodecAudioRenderer(context, codecAdapterFactory, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, audioSink) {
                    // Media3 samples elapsed realtime just after updating currentPosition.
                    // Renderer positionUs has a different origin from song time.
                    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
                        visualClock.renderedAtMs = elapsedRealtimeUs / 1000
                        super.render(positionUs, elapsedRealtimeUs)
                    }
                    override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long, isOnBufferAvailableListenerRegistered: Boolean): Long {
                        val d = super.getDurationToProgressUs(positionUs, elapsedRealtimeUs, isOnBufferAvailableListenerRegistered)
                        return if (deck.precise || deck.priming) minOf(d, 10_000L) else d
                    }
                })
            }
        }
        // Every byte this deck reads, so a load that has gone silent is noticed (loadWatch).
        val loaded = java.util.concurrent.atomic.AtomicLong()
        val player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(attrs, /* handleAudioFocus = */ focus)
            .setHandleAudioBecomingNoisy(focus)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // Previews read from the home or a plugin on this phone (PreviewSource); home songs from their stored
            // copy when there is one, else streamed through the cache (Streaming); quick retries after a blip.
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(PreviewSource.Factory(this, Streaming.sources(this, loaded)))
                .setLoadErrorHandlingPolicy(Streaming.Retry()))
            // A stream loads the whole song ahead in one go and keeps a cushion after running dry (Streaming.loadControl).
            .setLoadControl(Streaming.loadControl())
            .build()
        // Offload and the high-resolution float path bypass the custom PCM processors.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setAudioOffloadPreferences(AudioOffloadPreferences.Builder()
                .setAudioOffloadMode(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED).build())
            .build()
        deck = PlayerDeck(player, song, blend, space, visualClock)
        wakeFor(deck)
        deck.loaded = loaded
        val source = LiveLevels.Source(
            tap.ring,
            playing = { player.isPlaying },
            positionMs = { visualClock.positionMs(player.currentPosition, player.playbackParameters.speed, SystemClock.elapsedRealtime()) },
            currentId = { if (deck === cur) player.currentMediaItem?.mediaId else null },
            audioId = { player.currentMediaItem?.mediaId },
            gain = { player.volume },
            speed = { player.playbackParameters.speed },
        )
        deck.levels = source
        LiveLevels.add(source)
        if (BuildConfig.DEBUG) blend.trace = { m -> android.util.Log.d("StillBlend", "deck ${decks.indexOf(deck)}: $m") }
        deck.glide = Glide(deck)
        player.addListener(DeckListener(deck))
        // Timing of a song's start (tools: StillPerf in the log): the decoder and the first data.
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioDecoderInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                if (deck === cur) Perf.lap("play", "decoder-$decoderName-${initializationDurationMs}ms")
            }
            override fun onLoadCompleted(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo, mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData) {
                if (deck === cur) Perf.lap("play", "loaded")
                // A song streamed to its end: kept on the phone, so it plays offline from now on.
                Streaming.songId(loadEventInfo.uri)?.let { Streaming.keepSoon(this@PlaybackService, it) }
                    ?: Streaming.songId(loadEventInfo.dataSpec.uri)?.let { Streaming.keepSoon(this@PlaybackService, it) }
            }
            override fun onAudioUnderrun(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
                if (BuildConfig.DEBUG) android.util.Log.d("StillBlend", "underrun deck ${if (deck === cur) "cur" else "other"} at ${eventTime.currentPlaybackPositionMs} ms, buffer $bufferSizeMs ms, fed $elapsedSinceLastFeedMs ms ago")
            }
            override fun onAudioPositionAdvancing(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                if (deck === cur) here?.outputAdvancing()
                // How late the new deck really sounded after its start: the next starts move by that.
                if (deck === cur && firedWall != 0L) {
                    val late = ((playoutStartSystemTimeMs - firedWall) / 1000.0).coerceIn(0.0, 0.5)
                    firedWall = 0L
                    latency = latency * 0.7 + late * 0.3
                    if (BuildConfig.DEBUG) android.util.Log.d("StillBlend", "sounded ${"%.3f".format(late)} s after the start, latency now ${"%.3f".format(latency)} s")
                }
            }
        })
        attach(deck, player.audioSessionId)
        return deck
    }

    /**
     * The locks a deck holds while it plays: the CPU always (WAKE_MODE_LOCAL), Wi-Fi at full power (WAKE_MODE_NETWORK)
     * only while it may be needed: this song or the next streams (from home, a preview, a plugin), or another device is
     * open and may steer this phone over the live line, so its taps land at once. A song read from its stored copy
     * needs no network, and without the lock Wi-Fi keeps its power saving between the few packets that still come.
     */
    private fun wakeFor(d: PlayerDeck) {
        val p = d.player
        val next = p.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let(p::getMediaItemAt)
        val mode = wakeMode(p.currentMediaItem, next, Connect.watched)
        if (d.wake != mode) { d.wake = mode; p.setWakeMode(mode) }
    }

    /** What a deck hears from its player; only the current deck speaks for the session, the queue and Connect. */
    private inner class DeckListener(val deck: PlayerDeck) : Player.Listener {
        private val player get() = deck.player
        private val isCur get() = deck === cur
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            wakeFor(deck)
            if (!isCur) return
            deck.watch.reset()
            watchLoad()
            // Smooth FX transition: a song that follows on by itself, or a skip while playing, glides from what was heard.
            val glides = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK && player.playWhenReady
            arrived(deck, item, repeat = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
                from = if (glides) Fx(player.playbackParameters.speed, deck.reverb) else null)
            xf.jumped(key(player), player.currentPosition / 1000.0, bySeek = false)
        }
        override fun onAudioSessionIdChanged(audioSessionId: Int) = attach(deck, audioSessionId)
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            deck.visualClock.reset(SystemClock.elapsedRealtime(), player.currentPosition)
            if (!isCur) return
            if (isPlaying) Perf.end("play")
            heard(player)
            // Not playing (paused, a call, focus lost, headphones out): the volume says nothing about a song now.
            Touches.playing = isPlaying && Connect.mine()
            if (!isPlaying) saveNow(player)
            main.removeCallbacks(keepPlace)
            if (isPlaying) { main.postDelayed(keepPlace, 10_000); xf.tick(); main.removeCallbacks(markHeard); main.postDelayed(markHeard, 1000) }
            Connect.playing(isPlaying)
            StillMusicApp.instance.updater.playingChanged(isPlaying)
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (deck === old && playbackState == Player.STATE_ENDED) { xf.outDone(); return }
            if (!isCur) return
            watchLoad()
            if (playbackState == Player.STATE_READY) { Perf.lap("play", "ready"); xf.tick() }
        }
        // Every transport controls the current deck. Transient focus loss can suppress it
        // while playWhenReady stays true. Buffering alone is not a pause.
        private fun updatePause() {
            if (!isCur || !Connect.mine() || player.playbackState == Player.STATE_ENDED) return
            val paused = !player.playWhenReady || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
            Profile.paused(player.currentMediaItem?.mediaId, paused)
            Touches.paused(player.currentMediaItem?.mediaId, paused, player.currentPosition)
        }
        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = updatePause()
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!isCur) return
            watchLoad()
            updatePause()
            if (playWhenReady) Connect.started() else { xf.paused(); Connect.changed(force = true) }
        }
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            deck.visualClock.reset(SystemClock.elapsedRealtime(), newPosition.positionMs)
            if (!isCur) return
            // Time heard (Profile): what played up to a jump counts, the jump itself does not.
            val was = oldPosition.mediaItem?.mediaId
            if (Connect.mine()) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK && newPosition.mediaItemIndex == oldPosition.mediaItemIndex && newPosition.mediaItem?.mediaId == was) {
                    // A move within the song, from any control, says something about it (Touches); back to the start right
                    // after Previous is a new listen instead.
                    if (!Profile.seeked(was, oldPosition.positionMs, newPosition.positionMs, ::durationOf) && !following)
                        Touches.seeked(was, oldPosition.positionMs, newPosition.positionMs)
                }
                else Profile.at(was, oldPosition.positionMs)
            }
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                Connect.changed(force = true)
                // A seek within the song ends a glide of speed and reverb at the song's own.
                if (newPosition.mediaItemIndex == oldPosition.mediaItemIndex) fxGlide.seeked()
                if (newPosition.mediaItemIndex == oldPosition.mediaItemIndex) xf.jumped(key(player), newPosition.positionMs / 1000.0, bySeek = true)
            }
        }
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (!isCur) return
            // Shuffle turned on here (not another device's order arriving): the song playing first, one artist's songs apart.
            if (shuffleModeEnabled && !following) spreadShuffle(player)
            Connect.changed(force = true)
            xf.replan()
            card.soon()
        }
        override fun onRepeatModeChanged(repeatMode: Int) {
            if (isCur) { Connect.changed(force = true); xf.replan(); if (Connect.mine() && !following) Touches.repeatChanged(repeatMode); card.soon() }
        }
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            wakeFor(deck)
            if (!isCur) return
            save(player); Connect.changed(); refreshLike(); card.soon()
            // What comes next may have changed: a blend planned for another song is planned again.
            val c = xf.cued
            if (c != null && (xf.live == null) && (nextIndex(player) != c.next || player.getMediaItemAt(c.next).mediaId != c.nextId)) xf.replan()
        }
        override fun onPlayerError(error: PlaybackException) {
            if (deck === old) { xf.outDone(); return }
            if (!isCur) { if (xf.cued != null) xf.replan(); return }
            Profile.failed(player.currentMediaItem?.mediaId)
            // A load a pause or another song cut short is not a song that cannot play: nothing to say,
            // and the next play prepares it again (Playback.toggleHere).
            if (!player.playWhenReady) return
            val item = player.currentMediaItem
            // A stored copy that will not play (cut short or damaged): the same song from home, at the same place, once.
            // (Songs kept only on this phone have no copy at home to fall back to.)
            if (item != null && Streaming.fromFile(item) && Streaming.trusted(item.mediaId) && !OwnSongs.has(item.mediaId) && streamInstead(deck, item)) return
            // Home could not be reached for a song that is not on the phone: on to one that is, or wait here.
            if (item != null && Streaming.fromHome(item) && error.errorCode in 2000..2999) { cannotReach(deck); return }
            // A song that cannot play (home away and no copy here): say so and go on, but never spin through a dead queue.
            val title = item?.mediaMetadata?.title?.toString().orEmpty()
            // With the source's own reason when it gave one (a found song its source could not fetch: PreviewSource).
            Toasts.show(PlayFailure.reason(error)?.let { StillMusicApp.text(R.string.cant_play_why, title, it) } ?: StillMusicApp.text(R.string.cant_play, title))
            val now = System.currentTimeMillis()
            failures = if (now - failedAt < 10_000) failures + 1 else 1
            failedAt = now
            if (failures < 3 && player.hasNextMediaItem()) { player.seekToNextMediaItem(); player.prepare(); player.play() }
        }
    }

    /**
     * The spinner never runs forever: while the current deck wants to play and waits for a song that streams
     * (or reads a file), this looks once a second whether bytes still come (LoadWatch); when none came for
     * Streaming.SILENT_MS, or the wait passed Streaming.PATIENCE_MS, the load is given up (cannotReach).
     */
    private val loadWatch = object : Runnable {
        override fun run() {
            val d = cur ?: return
            val p = d.player
            val item = p.currentMediaItem
            val waiting = p.playWhenReady && p.playbackState == Player.STATE_BUFFERING && (Streaming.fromHome(item) || Streaming.fromFile(item))
            if (d.watch.check(SystemClock.elapsedRealtime(), waiting, d.loaded.get())) { d.watch.reset(); cannotReach(d); return }
            if (waiting) main.postDelayed(this, 1000)
        }
    }

    private fun watchLoad() {
        main.removeCallbacks(loadWatch)
        main.post(loadWatch)
    }

    /**
     * A song that is not on the phone and home does not answer (or too slowly): the load stops, a quiet toast
     * says so, and the next song in the queue that is on the phone plays. Mid-song, or with none on the phone,
     * the song pauses where it is; the toast's Try again (or Play) loads it again.
     */
    private fun cannotReach(d: PlayerDeck) {
        val p = d.player
        val item = p.currentMediaItem ?: return
        val title = item.mediaMetadata.title?.toString().orEmpty()
        val now = System.currentTimeMillis()
        failures = if (now - failedAt < 10_000) failures + 1 else 1
        failedAt = now
        val started = p.currentPosition > 1_000
        p.stop()
        val next = if (started || failures >= 3) null else Streaming.nextOnPhone(p)
        if (next != null) {
            Toasts.show(StillMusicApp.text(R.string.cant_reach_next, title))
            p.seekTo(next, 0)
            p.prepare()
            p.play()
        } else {
            p.pause()
            Toasts.show(StillMusicApp.text(R.string.cant_reach, title), StillMusicApp.text(R.string.try_again)) { Playback.toggle() }
        }
    }

    /** The stored copy failed: home's stream for it instead (and from now on, until a whole copy replaces it). */
    private fun streamInstead(d: PlayerDeck, item: MediaItem): Boolean {
        val url = Streaming.streamUrl(item.mediaId) ?: return false
        val p = d.player
        Streaming.distrust(item.mediaId)
        val at = p.currentMediaItemIndex
        val pos = p.currentPosition
        p.replaceMediaItem(at, item.buildUpon().setUri(Uri.parse(url)).build())
        p.seekTo(at, pos)
        p.prepare()
        p.play()
        return true
    }

    /**
     * A new song on the current deck (or the deck handed over): sound, history, queue, Connect and the media controls follow.
     * `from` is what was heard just before, when its speed and reverb may glide into the new song's (FxGlide): over
     * the blend (`blendS`, wall s) with the old deck `with` on the same glide, or over a moment.
     */
    private fun arrived(deck: PlayerDeck, item: MediaItem?, repeat: Boolean = false, from: Fx? = null, blendS: Double? = null, with: PlayerDeck? = null) {
        applySound(deck)
        if (!glideIn(deck, from, blendS, with)) applySpeed(deck, glide = false)
        measureAhead(deck.player)
        listened(deck.player, item?.mediaId, repeat)
        // Songs another device plays are its history, not this phone's.
        if (Connect.mine()) item?.mediaId?.let { lib.played(it) }
        if (Connect.mine()) {
            ShuffleMemory.arrived(item?.mediaId)
            main.removeCallbacks(markHeard)
            main.postDelayed(markHeard, 1000)
        }
        save(deck.player)
        Connect.changed()
        mediaControlsChanged()
    }

    private fun key(p: Player): String? = p.currentMediaItem?.mediaId?.let { "${p.currentMediaItemIndex}:$it" }

    private fun nextIndex(p: Player): Int {
        if (p.repeatMode == Player.REPEAT_MODE_ONE) return -1
        val tl = p.currentTimeline
        if (tl.isEmpty) return -1
        return tl.getNextWindowIndex(p.currentMediaItemIndex, p.repeatMode, p.shuffleModeEnabled)
    }

    /* ------------------------------------------------------------ the crossfade's hands */

    /** Smoothed time from play() to the new deck's first sound, measured at every handover. */
    private var latency = 0.06
    private var cuedAt = 0.0
    /** Wall clock of the last start, until the new deck reports when its sound began (the latency above). */
    private var firedWall = 0L

    private inner class Decks : XfDecks {
        private val p get() = cur!!.player
        override fun post(delayMs: Long, r: Runnable) { main.postDelayed(r, delayMs) }
        override fun cancel(r: Runnable) = main.removeCallbacks(r)
        private var fireMsg: androidx.media3.exoplayer.PlayerMessage? = null
        private var fireLate: Runnable? = null
        override fun fireAt(at: Double, r: Runnable) {
            cancelFire()
            val pl = p
            val ms = (at * 1000).toLong()
            // The playback thread checks its messages every few ms against what is sounding; the position seen here
            // lags by up to a second, so a start already due (or nearly) also gets a plain timer as a backstop.
            fireMsg = pl.createMessage { _, _ -> r.run() }.setLooper(main.looper)
                .setPosition(pl.currentMediaItemIndex, ms.coerceAtLeast(0)).setDeleteAfterDelivery(true).send()
            val wait = ((ms - pl.currentPosition) / pl.playbackParameters.speed).toLong()
            val d = cur!!
            if (wait <= 3000) d.precise = true
            else fineSoon = Runnable { d.precise = true }.also { main.postDelayed(it, wait - 2500) }
            fireLate = Runnable { r.run() }.also { main.postDelayed(it, (wait + 1200).coerceAtLeast(0)) }
        }
        private var fineSoon: Runnable? = null
        override fun cancelFire() {
            fireMsg?.cancel(); fireMsg = null
            fineSoon?.let { main.removeCallbacks(it) }; fineSoon = null
            decks.forEach { it.precise = false }
            fireLate?.let { main.removeCallbacks(it) }; fireLate = null
        }
        override fun playing() = p.isPlaying
        override fun currentKey() = key(p)
        override fun currentId() = p.currentMediaItem?.mediaId
        override fun position() = p.currentPosition / 1000.0
        override fun duration(): Double? = p.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { it / 1000.0 }
            ?: lib.now.track(currentId())?.duration?.takeIf { it > 0 }
        override fun speedNow() = p.playbackParameters.speed.toDouble()
        override fun speedOf(id: String) = Speed.of(id).toDouble()
        override fun inSpeed(a: String, b: String) = FxGlide.inSpeed(Speed.glides(), Speed.of(a).toDouble(), Speed.of(b).toDouble())
        override fun nextIndex() = nextIndex(p)
        override fun idAt(index: Int) = if (index in 0 until p.mediaItemCount) p.getMediaItemAt(index).mediaId else null
        override fun song(id: String) = lib.now.track(id)?.let { Blend.Song.of(it.raw, Peaks.of(it)) } ?: Blend.Song(null, null, null, null)
        override fun crossfades(a: String, b: String) = Xfade.on && !Crossfade.sameAlbum(lib.now.track(a), lib.now.track(b), p.shuffleModeEnabled)
        override fun level() = Sound.level
        override fun target() = Sound.target
        override fun crest() = Sound.crest
        override fun style() = Xfade.style to Xfade.amount
        override fun latency() = latency
        override fun setOut(job: app.still.music.audio.BlendJob?) {
            val d = cur!!
            val silenced = d.blend.silenced
            d.blend.job = job
            // Called off after the deck already went silent over the next song (read ahead): it plays it again from here.
            if (job == null && silenced) d.player.seekTo(d.player.currentMediaItemIndex, d.player.currentPosition)
        }

        override fun cue(index: Int, id: String, offset: Double, job: app.still.music.audio.BlendJob, speed: Double): Boolean {
            val c = cur!!
            val s = spare ?: return false
            if (s === old) retire(quick = true)
            s.blend.ringOut = false; s.space.ringOut = false
            s.blend.job = job
            val items = (0 until c.player.mediaItemCount).map { c.player.getMediaItemAt(it) }
            if (index !in items.indices || items[index].localConfiguration == null) return false
            val sp = s.player
            sp.setMediaItems(items, index, (offset * 1000).toLong())
            sp.repeatMode = c.player.repeatMode
            if (c.player.shuffleModeEnabled) sp.setShuffleOrder(DefaultShuffleOrder(playOrder(c.player).toIntArray(), Random.nextLong()))
            sp.shuffleModeEnabled = c.player.shuffleModeEnabled
            sp.playWhenReady = false
            setSpeed(s, speed.toFloat())
            // Smooth FX transition: the new song comes in with the old one's reverb too, and glides from there.
            if (Speed.glides()) { s.reverb = c.reverb; s.blend.space = c.reverb }
            applySound(s)
            sp.prepare()
            cuedAt = offset
            return true
        }

        override fun recue(job: app.still.music.audio.BlendJob) {
            val s = spare ?: return
            s.blend.job = job
            s.player.seekTo((cuedAt * 1000).toLong())
        }

        override fun dropCue() {
            val s = spare ?: return
            if (s === old) return
            s.blend.job = null
            s.player.stop()
            s.player.clearMediaItems()
        }

        override fun cueReady() = spare?.player?.playbackState == Player.STATE_READY

        override fun start() { cancelFire(); handOver() }

        override fun stopOld(quick: Boolean) {
            retire(quick)
            // Paused mid-blend: the new deck's sound is already worked out a few seconds ahead with its curve on it.
            // While it is silent anyway, it starts over from where it is, so it comes back at its own full level.
            val c = cur
            if (quick && c != null && !c.player.playWhenReady) c.player.seekTo(c.player.currentMediaItemIndex, c.player.currentPosition)
        }
    }

    /**
     * The spare deck starts and becomes the current one in one go: the session, audio focus and the
     * headphone pause move over to it, its queue is the old deck's, and the old deck keeps only its song.
     */
    private fun handOver() {
        val a = cur ?: return
        val b = spare ?: return
        firedWall = System.currentTimeMillis()
        b.player.play()
        // The queue as it is now (it may have changed since the cue), around the song that plays.
        syncQueue(a.player, b.player)
        cur = b
        old = a
        localPlayer = local(b.player)
        route()
        // Focus goes from one deck to the other: the old one lets go first, the new one asks a moment after,
        // so the old one never hears a loss from its own app (each player asks on its own thread).
        a.player.setAudioAttributes(attrs, false)
        a.player.setHandleAudioBecomingNoisy(false)
        main.postDelayed({ if (cur === b) { b.player.setAudioAttributes(attrs, true); b.player.setHandleAudioBecomingNoisy(true) } }, 150)
        // The old deck's queue is left as it is: touching it this close to its song's end would reset its sound
        // (the player already reads the next song for gapless). Its blend part sounds only its own song.
        a.blend.ringOut = true; a.space.ringOut = true
        // The song blending out was heard up to here; its tail under the new one is not counted.
        if (Connect.mine()) Profile.at(a.player.currentMediaItem?.mediaId, a.player.currentPosition)
        arrived(b, b.player.currentMediaItem, from = Fx(a.player.playbackParameters.speed, a.reverb), blendS = xf.live?.out?.curveDur, with = a)
        if (BuildConfig.DEBUG) xf.live?.plan.let { p -> android.util.Log.d("StillBlend", "handover to ${b.player.currentMediaItem?.mediaId} at ${b.player.currentPosition} ms, old at ${a.player.currentPosition} ms, plan ${p?.kind} at ${p?.at} end ${p?.end} offset ${p?.offset} out ${p?.outDur} in ${p?.inDur} swap ${p?.swap}") }
    }

    /** The new deck's queue made the old deck's again, without touching the song it plays. */
    private fun syncQueue(from: ExoPlayer, to: ExoPlayer) {
        val ids = (0 until from.mediaItemCount).map { from.getMediaItemAt(it).mediaId }
        val have = (0 until to.mediaItemCount).map { to.getMediaItemAt(it).mediaId }
        if (ids != have) {
            val at = to.currentMediaItemIndex
            val want = from.currentMediaItemIndex.let { nextIndex(from) }
            if (want >= 0 && ids.getOrNull(want) == to.currentMediaItem?.mediaId) {
                if (at + 1 < to.mediaItemCount) to.removeMediaItems(at + 1, to.mediaItemCount)
                if (at > 0) to.removeMediaItems(0, at)
                val items = (0 until from.mediaItemCount).map { from.getMediaItemAt(it) }
                to.addMediaItems(items.subList(want + 1, items.size))
                to.addMediaItems(0, items.subList(0, want))
            }
        }
        to.repeatMode = from.repeatMode
        if (from.shuffleModeEnabled && to.mediaItemCount == from.mediaItemCount) to.setShuffleOrder(DefaultShuffleOrder(playOrder(from).toIntArray(), Random.nextLong()))
        to.shuffleModeEnabled = from.shuffleModeEnabled
    }

    /** The old deck after a handover: only its own song left, so it ends where the song ends. */

    /** The old deck stops and lets go of its song (at once, or its curve and tail are over: a moment later, for what is still in its buffer). */
    private fun retire(quick: Boolean) {
        val a = old ?: return
        old = null
        a.blend.ringOut = false; a.space.ringOut = false
        val stop = Runnable {
            if (a === cur) return@Runnable
            a.blend.job = null
            a.player.stop()
            a.player.clearMediaItems()
        }
        if (quick) { a.player.pause(); stop.run() } else main.postDelayed(stop, 800)
    }

    private fun blendDone(job: app.still.music.audio.BlendJob) {
        if (job.role == app.still.music.audio.BlendJob.Role.OUT) { if (old != null && old?.blend?.job.let { it === job || it?.alt === job }) xf.outDone() }
        else xf.inDone()
    }

    /* ------------------------------------------------------------ speed and reverb */

    private val speedChanged: () -> Unit = {
        val c = cur
        val held = fxGlide.decks
        // A glide between songs goes on through other settings; a hand on the slider or the setting off ends it where it is.
        val goesOn = c != null && fxGlide.running && !fxGlide.settingsChanged(Speed.fxOf(c.player.currentMediaItem?.mediaId), Speed.glides())
        if (!goesOn) {
            decks.forEach { d -> if (d !in held) d.reverb = Speed.reverbOf(d.player.currentMediaItem?.mediaId) }
            c?.let { applySpeed(it, glide = true) }
            // The old song still blending out on the same glide follows the new one's slider, so the two stay on one speed.
            if (c != null) held.filter { it !== c && it === old }.forEach { applySpeed(it, glide = true, fx = Speed.fxOf(c.player.currentMediaItem?.mediaId)) }
        }
        // The next song's speed or the old one's changes the plan.
        main.removeCallbacks(replanSoon); main.postDelayed(replanSoon, 600)
    }
    private val xfadeChanged: () -> Unit = { xf.replan() }
    private val replanSoon = Runnable { xf.replan() }

    /** The song's speed on its deck; a change while it plays glides over 160 ms on Still's ease, so it never clicks. */
    private fun applySpeed(d: PlayerDeck, glide: Boolean, fx: Fx = Speed.fxOf(d.player.currentMediaItem?.mediaId)) {
        d.reverb = fx.reverb
        d.blend.space = d.reverb
        val to = fx.speed
        main.removeCallbacks(d.glide)
        val from = d.player.playbackParameters.speed
        if (!glide || abs(from - to) < 0.001f) { setSpeed(d, to); return }
        d.glideFrom = from; d.glideTo = to; d.glideStart = android.os.SystemClock.uptimeMillis()
        main.post(d.glide)
    }

    /**
     * Smooth FX transition (FxGlide): speed and reverb glide across a change of song, the same values on every
     * deck it holds, one step a frame. Speed is the output's own, so a step drains nothing.
     */
    private val fxGlide = FxGlider(object : FxGlider.Host<PlayerDeck> {
        override fun now() = SystemClock.uptimeMillis()
        override fun post(r: Runnable, delayMs: Long) { main.postDelayed(r, delayMs) }
        override fun cancel(r: Runnable) = main.removeCallbacks(r)
        override fun apply(deck: PlayerDeck, fx: Fx) {
            setSpeed(deck, fx.speed)
            deck.reverb = fx.reverb
            deck.blend.space = fx.reverb
        }
        override fun holds(deck: PlayerDeck) = deck === cur || deck === old
        override fun landed() { val c = cur; if (c != null && c.player.isPlaying) Connect.changed(force = true) }
    })

    /** Starts the glide into `d`'s song from `from` (with the old deck `with` on it in a blend); false when there is none to make. */
    private fun glideIn(d: PlayerDeck, from: Fx?, blendS: Double?, with: PlayerDeck?): Boolean {
        fxGlide.stop()
        if (from == null || !Connect.mine()) return false
        val g = FxGlide.of(Speed.glides(), from, Speed.fxOf(d.player.currentMediaItem?.mediaId), SystemClock.uptimeMillis(), blendS) ?: return false
        main.removeCallbacks(d.glide)
        with?.let { main.removeCallbacks(it.glide) }
        fxGlide.start(g, listOfNotNull(d, with))
        return true
    }

    private fun setSpeed(d: PlayerDeck, s: Float) {
        val p = androidx.media3.common.PlaybackParameters(s, if (Speed.keepPitch) 1f else s)
        if (d.player.playbackParameters != p) d.player.playbackParameters = p
    }

    private inner class Glide(val d: PlayerDeck) : Runnable {
        override fun run() {
            val k = ((android.os.SystemClock.uptimeMillis() - d.glideStart) / GLIDE_MS).coerceIn(0.0, 1.0)
            // Still's ease out: most of the move at once, landing softly.
            val e = 1 - (1 - k) * (1 - k) * (1 - k)
            setSpeed(d, (d.glideFrom + (d.glideTo - d.glideFrom) * e).toFloat())
            if (k < 1) main.postDelayed(this, 16)
            else if (d === cur && d.player.isPlaying) Connect.changed(force = true)
        }
    }

    /*
     * Listening back (app.js noteListen, steerRadio): each song that leaves counts as a play or a skip on this
     * phone (Stats), and a skip in a radio picks what is still to come again, away from it. Songs another
     * device plays are not this phone's listening.
     */
    private val picks = QueuePicks { cur?.player }

    private fun listened(player: Player, id: String?, repeat: Boolean) {
        if (!Connect.mine()) { Profile.forget(); return }
        // The same song again without a repeat (its queue changed around it): the same listen goes on.
        if (id != null && id == Profile.meter.id && !repeat) return
        val queued = player.currentMediaItem?.mediaMetadata?.extras?.getBoolean(QUEUED) == true
        val wasExploring = Stats.exploring
        val still = player.currentMediaItem?.let { Touches.stills(it, player.getMediaItemAt(0).mediaId) } == true
        val skipped = Profile.arrived(id, player.currentPosition, queued, Playback.from, ::durationOf, still)
        MoodSession.began(id, player.currentMediaItem?.mediaMetadata?.extras?.getBoolean(PROBE) == true)
        val startedExploring = !wasExploring && Stats.exploring
        if (id != null || startedExploring) picks.arrived(skipped, startedExploring)
    }

    private fun durationOf(id: String): Double = lib.now.track(id)?.duration ?: 0.0

    /** Where the song that plays is, for the time heard (a pause, a resume, every 10 s while it plays). */
    private fun heard(player: Player) {
        if (!Connect.mine()) return
        Profile.at(player.currentMediaItem?.mediaId, player.currentPosition, player.duration.takeIf { it != C.TIME_UNSET } ?: 0L)
    }

    /**
     * app.js setShuffle and playQueue: the song playing first, then the rest in the order its list's round gives
     * (ShuffleMemory: songs not heard this round first, the last 12 hours last, goosebumps pairs together), one
     * artist's songs spread apart. With Shuffle remembers off, a plain shuffle, still spread.
     */
    private fun spreadShuffle(player: ExoPlayer) {
        val n = player.mediaItemCount
        if (n < 2) return
        val cur = player.currentMediaItemIndex
        val snap = lib.now
        val ids = (0 until n).map { player.getMediaItemAt(it).mediaId }
        val order = ShuffleMemory.order(ids, Playback.listKey, first = ids[cur]) { snap.track(it)?.artist }
        // Back to places: the playing one first, a song in the list twice keeps both of its places.
        val places = HashMap<String, ArrayDeque<Int>>()
        places.getOrPut(ids[cur]) { ArrayDeque() }.addLast(cur)
        for (i in 0 until n) if (i != cur) places.getOrPut(ids[i]) { ArrayDeque() }.addLast(i)
        val indices = order.mapNotNull { places[it]?.removeFirstOrNull() }
        if (indices.size != n || indices[0] != cur) return
        player.setShuffleOrder(DefaultShuffleOrder(indices.toIntArray(), Random.nextLong()))
    }

    /** A song counts as played for shuffle once heard for 3 s here (ShuffleMemory.markPlayed); a skip after that too. */
    private val markHeard = object : Runnable {
        override fun run() {
            val p = cur?.player ?: return
            val id = p.currentMediaItem?.mediaId ?: return
            if (ShuffleMemory.unheard != id || !Connect.mine()) return
            ShuffleMemory.heard(id, Profile.meter.heardNow(id, p.currentPosition))
            if (ShuffleMemory.unheard == id && p.isPlaying) main.postDelayed(this, 1000)
        }
    }

    /** A thread of its own, so a song never waits behind covers or sync in the shared pool. */
    private val lookups = com.google.common.util.concurrent.MoreExecutors.listeningDecorator(
        java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "song-lookup").apply { priority = Thread.MAX_PRIORITY } })

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        Sound.unlisten(soundChanged)
        Speed.unlisten(speedChanged)
        fxGlide.stop()
        Xfade.unlisten(xfadeChanged)
        xf.end()
        lib.unlisten(libraryChanged)
        StillMusicApp.instance.main.removeCallbacks(artCheck)
        Connect.onRouteChanged = null
        Connect.onWatchedChanged = null
        RemoteVolume.controller = null
        Connect.release("remote")
        here?.let(Connect::detach)
        if (Build.VERSION.SDK_INT >= 34) outputs?.close()
        here = null
        decks.forEach { d -> d.levels?.let(LiveLevels::remove) }
        StillMusicApp.instance.main.removeCallbacks(keepPlace)
        main.removeCallbacks(markHeard)
        main.removeCallbacks(reshuffle)
        StillMusicApp.instance.main.removeCallbacks(loadWatch)
        Connect.playing(false)
        StillMusicApp.instance.main.removeCallbacks(saveSoon)
        lookups.shutdown()
        picks.close()
        Touches.replan = null
        ShuffleMemory.onChange = null
        MoodTree.onChange = null
        PlayerShown.onChange = null
        card.close()
        Touches.playing = false
        nextHere = null
        queuedHere = null
        MoodSession.flush()
        SignalLog.soon()
        cur?.player?.let(::saveNow)
        session?.release()
        session = null
        for (d in decks) { main.removeCallbacks(d.glide); d.player.release(); runCatching { d.eq?.release() } }
        decks.clear(); cur = null; old = null
        super.onDestroy()
    }

    /* ------------------------------------------------ the system's media player */

    private lateinit var levelReference: Leveling.Reference
    private val libraryChanged: () -> Unit = {
        main.post {
            if (session == null) return@post
            val next = lib.now.levelReference
            if (next != levelReference) {
                levelReference = next
                if (Sound.level) {
                    // Glide to the new reference without resetting a Connect handoff's deck volume.
                    decks.forEach { it.song.relevel() }
                    xf.replan()
                }
            }
            mediaControlsChanged()
        }
    }
    private var likeShown: Pair<String, Boolean>? = null
    private var artTried: String? = null
    private val artCheck = object : Runnable {
        override fun run() { refreshArt(); card.soon(); StillMusicApp.instance.main.postDelayed(this, 5_000) }
    }

    /** The song, its likes or its picture changed: the gem and the cover follow. */
    private fun mediaControlsChanged() {
        refreshLike()
        refreshArt()
        card.soon()
        // The sound space or home can bring a different picture without the library changing: looked at again now and then.
        StillMusicApp.instance.main.removeCallbacks(artCheck)
        StillMusicApp.instance.main.postDelayed(artCheck, 5_000)
    }

    /** The gem: filled when the song playing is liked, an outline when not; none when nothing plays. */
    internal fun refreshLike() {
        val s = session ?: return
        val id = s.player.currentMediaItem?.mediaId
        val now = id?.let { it to lib.isLiked(it) }
        if (now == likeShown) return
        likeShown = now
        s.setMediaButtonPreferences(if (now == null) ImmutableList.of() else ImmutableList.of(MediaControls.likeButton(this, now.second)))
    }

    /** The song playing carries the picture the app shows for it; drawn ones are made off the main thread, then put in. */
    internal fun refreshArt() {
        val player = cur?.player ?: return
        val item = player.currentMediaItem ?: return
        val t = lib.now.track(item.mediaId) ?: return
        val sig = MediaArt.signature(t)
        if (item.mediaMetadata.extras?.getString(ART_SIG) == sig || artTried == item.mediaId + sig) return
        artTried = item.mediaId + sig
        StillMusicApp.io {
            if (!MediaArt.real(t)) kotlinx.coroutines.runBlocking { MediaArt.make(t) }
            StillMusicApp.instance.main.post {
                val p = cur?.player ?: return@post
                val at = p.currentMediaItemIndex
                val now = p.currentMediaItem ?: return@post
                if (now.mediaId != item.mediaId || MediaArt.signature(t) != sig) return@post
                // Only the picture changes: the player keeps the song, its source and its place. The source is
                // taken from the item playing, so a song that finished arriving meanwhile is never re-prepared.
                resolve(this, now)?.let { p.replaceMediaItem(at, now.buildUpon().setMediaMetadata(it.mediaMetadata).build()) }
            }
        }
    }

    /** Every item comes in as a song id; here it gets its file (or stream) and what the lock screen shows. */
    internal val callback: MediaSession.Callback by lazy { Callback() }
    private inner class Callback : MediaSession.Callback {
        override fun onMediaButtonEvent(session: MediaSession, controller: MediaSession.ControllerInfo, intent: Intent): Boolean {
            // Media3's notification pending intents address a session URI. Leave those to Media3.
            if (intent.action != Intent.ACTION_MEDIA_BUTTON || intent.data != null) return false
            val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
            // A key on headphones or a car's wheel: the command it becomes says where it came from (the diary).
            if (key != null && key.action == android.view.KeyEvent.ACTION_DOWN) Touches.via(if (PhoneOutput.current.kind == PhoneOutput.Kind.Car) "car" else "headset")
            return key != null && Connect.headsetButton(key)
        }

        // Each song's file is looked up off the main thread (a long list takes a moment), so the screen never waits for it.
        override fun onConnect(mediaSession: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            // The gem for everyone the system lets near a session (its own player's button); the rest only for Still apps.
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(MediaControls.likeCommand)
                .apply { if (StillApps.trusted(this@PlaybackService, controller.packageName, controller.uid)) SessionCard.sessionCommands.forEach(::add) }.build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(mediaSession)
                .setAvailableSessionCommands(commands)
                .setMediaButtonPreferences(mediaSession.mediaButtonPreferences)
                .build()
        }

        override fun onCustomCommand(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            val still = StillApps.trusted(this@PlaybackService, controller.packageName, controller.uid)
            val result = (if (still || customCommand.customAction == MediaControls.LIKE) card.run(customCommand.customAction, args, still) else null) ?: SessionResult.RESULT_ERROR_NOT_SUPPORTED
            refreshLike()
            return Futures.immediateFuture(SessionResult(result))
        }

        override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> {
            Perf.lap("play", "service")
            return lookups.submit(java.util.concurrent.Callable { mediaItems.mapNotNull { resolve(this@PlaybackService, it) }.toMutableList().also { Perf.lap("play", "resolved-" + (it.firstOrNull()?.localConfiguration?.uri?.scheme ?: "none")) } })
        }

        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val (items, index, position) = saved(this@PlaybackService)
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(items.mapNotNull { resolve(this@PlaybackService, it) }, index, position))
        }
    }

    /* ------------------------------------------------------------ sound */

    /** Each deck has its own audio session; the EQ is laid over both alike. */
    private fun attach(d: PlayerDeck, id: Int) {
        runCatching { d.eq?.release() }
        d.eq = null
        d.eqTop = 0.0
        if (id == C.AUDIO_SESSION_ID_UNSET) return
        d.eq = runCatching { Equalizer(0, id) }.getOrNull()
        applySound(d)
    }

    private fun applySound() = decks.forEach { applySound(it) }

    /** The song starting and the next two: their peaks measured ahead, those that would be turned up. */
    private fun measureAhead(p: Player) {
        val tl = p.currentTimeline
        if (tl.isEmpty || p.mediaItemCount == 0) return
        val ids = ArrayList<String>(3)
        var i = p.currentMediaItemIndex
        while (i != C.INDEX_UNSET && i in 0 until p.mediaItemCount && ids.size < 3) {
            ids += p.getMediaItemAt(i).mediaId
            i = tl.getNextWindowIndex(i, if (p.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else p.repeatMode, p.shuffleModeEnabled)
        }
        val now = lib.now
        Peaks.want(ids.mapNotNull { now.byId[it] })
    }

    /**
     * Lays the preset over the phone's bands and tells the deck's sound to read its level again. The
     * level itself is a static gain per song in [SongSoundProcessor] (turning down and up alike); the
     * player's own volume stays at full. Nothing reacts to how loud the music is.
     */
    private fun applySound(d: PlayerDeck) {
        val player = d.player
        d.eq?.let { e ->
            runCatching {
                val (lo, hi) = e.bandLevelRange.let { it[0] to it[1] }
                for (b in 0 until e.numberOfBands) {
                    val db = Sound.gainAt(e.getCenterFreq(b.toShort()) / 1000f)
                    e.setBandLevel(b.toShort(), (db * 100).toInt().coerceIn(lo.toInt(), hi.toInt()).toShort())
                }
                e.enabled = Sound.preset != "flat"
            }
        }
        // Use the six settings as on desktop, before interpolation to the phone's bands.
        d.eqTop = if (d.eq == null) 0.0 else maxOf(0f, Sound.gains.maxOrNull() ?: 0f).toDouble()
        player.volume = 1f
        d.song.relevel()
    }

    /* ------------------------------------------------- queue across restarts */

    private val saveSoon = Runnable { cur?.player?.let { saveNow(it) } }
    /** Many changes come at once (a list arriving, a skip): the queue is written once they settle. */
    private fun save(@Suppress("UNUSED_PARAMETER") player: Player) {
        StillMusicApp.instance.main.removeCallbacks(saveSoon)
        StillMusicApp.instance.main.postDelayed(saveSoon, 400)
    }

    private fun saveNow(player: Player) {
        val ids = JSONArray()
        val queued = JSONArray()
        val auto = JSONArray()
        val previews = JSONObject()
        for (i in 0 until player.mediaItemCount) {
            val it = player.getMediaItemAt(i)
            ids.put(it.mediaId)
            if (it.mediaMetadata.extras?.getBoolean(QUEUED) == true) queued.put(i)
            if (it.mediaMetadata.extras?.getBoolean(AUTO) == true) auto.put(i)
            if (Previews.isPreview(it.mediaId)) Previews.song(it.mediaId)?.let { x -> previews.put(it.mediaId, JSONObject().put("title", x.title).put("artist", x.artist).put("cover", x.cover ?: "")) }
        }
        getSharedPreferences("still", MODE_PRIVATE).edit()
            .putString("queue", JSONObject().put("ids", ids).put("queued", queued).put("auto", auto).put("previews", previews).put("index", player.currentMediaItemIndex)
                .put("position", player.currentPosition).put("shuffle", player.shuffleModeEnabled).put("repeat", player.repeatMode)
                // The shuffled order too, so the same songs come next after a restart; and when, for Still Connect.
                .put("order", JSONArray(playOrder(player))).put("at", Connect.stamp()).toString())
            .apply()
    }

    /** After the app was closed: the last queue, paused where it was. */
    private fun restore(player: ExoPlayer) {
        // Looking up a long queue's files takes a moment: done off the main thread, then handed to the player
        // there, unless something was played meanwhile.
        StillMusicApp.io {
            val t0 = android.os.SystemClock.uptimeMillis()
            val (items, index, position) = saved(this)
            if (items.isEmpty()) return@io
            val q = runCatching { JSONObject(getSharedPreferences("still", MODE_PRIVATE).getString("queue", "{}")!!) }.getOrNull()
            val playable = items.mapNotNull { resolve(this, it) }
            Perf.log("service.restore ${android.os.SystemClock.uptimeMillis() - t0}ms off the main thread, ${playable.size} songs")
            StillMusicApp.instance.main.post {
                if (cur?.player !== player || Connect.remote != null || player.mediaItemCount > 0) return@post
                restoreNow(player, items, playable, index, position, q)
            }
        }
    }

    private fun restoreNow(player: ExoPlayer, items: List<MediaItem>, playable: List<MediaItem>, index: Int, position: Long, q: JSONObject?) {
        player.setMediaItems(playable, index.coerceIn(0, (items.size - 1).coerceAtLeast(0)), position)
        val order = q?.optJSONArray("order")?.let { a -> IntArray(a.length()) { a.optInt(it) } }
        if (order != null && playable.size == items.size && order.sorted() == playable.indices.toList()) player.setShuffleOrder(DefaultShuffleOrder(order, Random.nextLong()))
        player.shuffleModeEnabled = q?.optBoolean("shuffle") == true
        player.repeatMode = q?.optInt("repeat") ?: Player.REPEAT_MODE_OFF
        // Freeplay goes on as Freeplay after a restart: its songs are still picked a few at a time.
        if (getSharedPreferences("still", MODE_PRIVATE).getString("from-key", null) == "freeplay") Playback.resumeFree()
        player.prepare()
    }

    companion object {
        /** How long a change of speed glides (ms). */
        const val GLIDE_MS = 160.0
        const val QUEUED = "queued"
        private const val PLAY_NEXT = "playNext"
        const val AUTO = "autoplay"
        /** Something risky Still tried (docs/mood.md, rule 6): a skip of it is followed by the safest pick. */
        const val PROBE = "probe"
        /** Every Next that is not the session's (Still Connect's): the skip path (QueuePicks.next); false lets the player skip as usual. */
        @Volatile internal var nextHere: ((ExoPlayer) -> Boolean)? = null

        /**
         * Previous from any control (the app, the cover swiped back, the notification, headset keys, another device):
         * when it goes to the song before ([item], or near the start), this one is left for it (back), and that one is
         * chosen: a skip of it just before was a slip (MoodSession.picked takes it back).
         */
        internal fun leavingBack(p: Player, item: Boolean) {
            if (!Connect.mine() || following || !p.hasPreviousMediaItem()) return
            if (!item && p.currentPosition > p.maxSeekToPreviousPosition) return
            Touches.back()
            val before = p.getMediaItemAt(p.previousMediaItemIndex).mediaId
            Profile.chose(before)
            MoodSession.picked(before)
        }
        /** A song queued here from another device: the mood follows it (QueuePicks.moodSoon). */
        @Volatile internal var queuedHere: (() -> Unit)? = null
        const val ENTRY_ID = "queueEntryId"
        private val entries = java.util.concurrent.atomic.AtomicLong()
        private fun newEntryId() = "${Connect.run}_${entries.incrementAndGet()}"
        /** What a song's picture in the session was made from (MediaArt.signature). */
        const val ART_SIG = "artSig"

        /** The queue's window indices in the order they play (shuffled or not). */
        /** The wake mode for a deck playing [cur] then [next] (see wakeFor): Wi-Fi held only when one streams or another device watches. */
        internal fun wakeMode(cur: MediaItem?, next: MediaItem?, watched: Boolean): Int =
            if (watched || listOfNotNull(cur, next).any { !Streaming.onPhone(it) }) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL

        fun playOrder(p: Player): List<Int> {
            val tl = p.currentTimeline
            if (tl.isEmpty) return emptyList()
            val out = ArrayList<Int>(tl.windowCount)
            var i = tl.getFirstWindowIndex(p.shuffleModeEnabled)
            while (i != C.INDEX_UNSET && out.size < tl.windowCount) { out += i; i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled) }
            return out
        }

        /** Another device's queue is being taken over: its shuffled order stays as it is. */
        @Volatile var following = false

        /** The audio sink the player plays through, with each song's own sound in it (tests build the same one). */
        fun soundSink(context: Context, enableFloatOutput: Boolean = false, enableAudioOutputPlaybackParams: Boolean = false, sound: SongSoundProcessor = SongSoundProcessor(),
                      vararg after: androidx.media3.common.audio.AudioProcessor) =
            androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                .setAudioProcessors(arrayOf(sound, *after))
                .build()

        /** The controller previews the insertion. The deck checks again after resolving the songs,
         * using the actual play order and including earlier adds in a burst. */
        internal fun queueSlot(p: Player, next: Boolean, order: List<Int>? = null): Int {
            if (p.mediaItemCount == 0) return 0
            var at = (order?.indexOf(p.currentMediaItemIndex) ?: p.currentMediaItemIndex) + 1
            while (!next && at < p.mediaItemCount) {
                if (p.getMediaItemAt(order?.get(at) ?: at).mediaMetadata.extras?.getBoolean(QUEUED) != true) break
                at++
            }
            return at
        }

        /** ExoPlayer otherwise assigns new entries random positions in a shuffle. */
        internal fun insertQueued(p: ExoPlayer, items: List<MediaItem>, next: Boolean) {
            val order = if (p.shuffleModeEnabled) playOrder(p).toMutableList() else null
            val at = queueSlot(p, next, order)
            if (order == null) p.addMediaItems(at, items)
            else {
                order.addAll(at, items.indices.map { p.mediaItemCount + it })
                p.addMediaItems(items)
                p.setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), Random.nextLong()))
            }
        }

        fun item(id: String, queued: Boolean = false, entryId: String = newEntryId(), auto: Boolean = false, playNext: Boolean = false, probe: Boolean = false): MediaItem = MediaItem.Builder().setMediaId(id)
            .setMediaMetadata(MediaMetadata.Builder().setExtras(Bundle().apply {
                putBoolean(QUEUED, queued)
                if (playNext) putBoolean(PLAY_NEXT, true)
                if (probe) putBoolean(PROBE, true)
                putBoolean(AUTO, auto)
                putString(ENTRY_ID, entryId)
            }).build()).build()

        /** A song id with what it needs to play: the stored copy, else home's stream; title, artist, cover for the lock screen. */
        fun resolve(context: Context, item: MediaItem): MediaItem? {
            val t = StillMusicApp.instance.library.now.track(item.mediaId) ?: return null
            // A song only listened to from search streams from home's preview cache, which serves while it arrives.
            val uri = if (t.preview) { if (Previews.song(t.id)?.let(Sources::canPlay) == true) PreviewSource.uri(t.id) else return null }
                else Mirror.localFile(t.id, t.ext)?.let(Uri::fromFile) ?: if (Sync.connected) Uri.parse(Sync.songUrl(t.id)) else return null
            // A real cover is an address the player loads; a drawn one travels inside the session (MediaArt).
            val real = MediaArt.real(t)
            val drawn = if (real) null else MediaArt.cached(t)
            val art = if (!real) null else MediaArt.uri(t)
            val queued = item.mediaMetadata.extras?.getBoolean(QUEUED) == true
            return item.buildUpon().setUri(uri).setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(t.title).setArtist(t.artist.ifBlank { null }).setAlbumTitle(t.album.ifBlank { null })
                    .setArtworkUri(art).apply { if (drawn != null) setArtworkData(drawn, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }.setIsPlayable(true).setIsBrowsable(false)
                    .setDurationMs(if (t.duration > 0) (t.duration * 1000).toLong() else null)
                    .setExtras(Bundle().apply {
                        putBoolean(QUEUED, queued)
                        if (item.mediaMetadata.extras?.getBoolean(PLAY_NEXT) == true) putBoolean(PLAY_NEXT, true)
                        putBoolean(AUTO, item.mediaMetadata.extras?.getBoolean(AUTO) == true)
                        if (item.mediaMetadata.extras?.getBoolean(PROBE) == true) putBoolean(PROBE, true)
                        putString(ENTRY_ID, item.mediaMetadata.extras?.getString(ENTRY_ID) ?: newEntryId())
                        if (real || drawn != null) putString(ART_SIG, MediaArt.signature(t))
                    })
                    .build()
            ).build()
        }

        fun saved(context: Context): Triple<List<MediaItem>, Int, Long> {
            val q = runCatching { JSONObject(context.getSharedPreferences("still", MODE_PRIVATE).getString("queue", "{}")!!) }.getOrNull()
                ?: return Triple(emptyList(), 0, 0)
            val ids = q.optJSONArray("ids") ?: return Triple(emptyList(), 0, 0)
            q.optJSONObject("previews")?.let { p -> p.keys().forEach { k -> p.optJSONObject(k)?.let { o -> Previews.remember(k, o.optString("title"), o.optString("artist"), o.optString("cover").ifBlank { null }) } } }
            val queued = q.optJSONArray("queued")?.let { a -> (0 until a.length()).map { a.optInt(it) }.toSet() }.orEmpty()
            val auto = q.optJSONArray("auto")?.let { a -> (0 until a.length()).map { a.optInt(it) }.toSet() }.orEmpty()
            val items = (0 until ids.length()).map { item(ids.optString(it), it in queued, auto = it in auto) }
            return Triple(items, q.optInt("index"), q.optLong("position"))
        }
    }
}

/* ---------------------------------------------------------- Still Connect */

/** PlaybackService's player as Still Connect drives it (Connect.kt). */
@OptIn(UnstableApi::class)
internal class PlayerHere(
    private val context: Context,
    private val current: () -> PlayerDeck?,
    private val deck: () -> ExoPlayer,
) : Here {
    constructor(context: Context, player: ExoPlayer) : this(context, { null }, { player })
    /** The deck that plays now (it changes at every crossfade). */
    val player: ExoPlayer get() = deck()
    private val lib get() = StillMusicApp.instance.library
    private fun resolve(id: String) = PlaybackService.resolve(context, PlaybackService.item(id))

    private val playing get() = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null

    override fun state(): HereState? {
        val p = player
        if (p.mediaItemCount == 0) return null
        val order = PlaybackService.playOrder(p)
        val qi = order.indexOf(p.currentMediaItemIndex).coerceAtLeast(0)
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { it / 1000.0 } ?: lib.now.track(p.currentMediaItem?.mediaId)?.duration ?: 0.0
        val queue = order.map { p.getMediaItemAt(it).mediaId }
        val original = if (p.shuffleModeEnabled) (0 until p.mediaItemCount).map { p.getMediaItemAt(it).mediaId } else null
        val entries = order.mapNotNull { p.getMediaItemAt(it).mediaMetadata.extras?.getString(PlaybackService.ENTRY_ID) }
            .takeIf { it.size == order.size }
        // Sample after walking the queue. The output may be hundreds of milliseconds
        // past the last render. Use the same audible clock as the cover and PCM reader.
        val audible = LiveLevels.coverPositionMs(p.currentMediaItem?.mediaId) ?: p.currentPosition
        return HereState(
            queue, qi, original, audible / 1000.0, dur, playing, p.shuffleModeEnabled, p.repeatMode != Player.REPEAT_MODE_OFF,
            entries, rate = p.playbackParameters.speed.toDouble(),
        )
    }

    /** Resolve both ends against the live player, in play order. An intervening insert, skip
     * or duplicate must never turn a stale slot number into a move of a different song. */
    override fun editQueue(edit: QueueEdit): Boolean {
        val p = player
        val order = PlaybackService.playOrder(p).toMutableList()
        val qi = order.indexOf(p.currentMediaItemIndex)
        if (qi < 0) return false
        fun key(i: Int) = p.getMediaItemAt(i).mediaMetadata.extras?.getString(PlaybackService.ENTRY_ID)
        when (edit.op) {
            "remove", "move" -> {
                val from = order.indexOfFirst { key(it) == edit.entry }
                if (edit.entry == null || from <= qi) return false
                val index = order.removeAt(from)
                if (edit.op == "remove") {
                    // One of Still's songs taken out of Up next (here or from another device): not that, for now.
                    Touches.removing(p, index)
                    p.removeMediaItem(index)
                    return true
                }
                val after = if (edit.after == null) qi else order.indexOfFirst { key(it) == edit.after }
                if (after < qi) return false
                val to = after + 1
                if (p.shuffleModeEnabled) {
                    order.add(to, index)
                    p.setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), Random.nextLong()))
                } else p.moveMediaItem(index, to)
            }
            "add", "playNext" -> {
                if (order.any { key(it) == edit.editId }) return false
                val item = PlaybackService.item(edit.id ?: return false, queued = true, entryId = edit.editId)
                val resolved = PlaybackService.resolve(context, item) ?: return false
                PlaybackService.insertQueued(p, listOf(resolved), next = edit.op == "playNext")
                // Queued by hand on another device into this phone's queue: picked, and the mood follows it.
                MoodSession.picked(resolved.mediaId)
                PlaybackService.queuedHere?.invoke()
            }
            else -> return false
        }
        return true
    }

    private fun applyRepeat(p: ExoPlayer, repeat: Boolean) {
        p.repeatMode = when {
            !repeat -> Player.REPEAT_MODE_OFF
            p.repeatMode == Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_ALL
        }
    }

    override fun follow(q: ConnectQueue, posSec: Double, ready: Boolean) {
        val p = player
        if (playing && p.playbackState != Player.STATE_IDLE) return
        // Songs this phone cannot play (not synced yet) are left out; the place moves to the next one it has.
        val known = q.ids.map { resolve(it) != null }
        val keep = q.ids.indices.filter { known[it] }
        if (keep.isEmpty()) return
        val ids = keep.map { q.ids[it] }
        val qi = keep.indexOfFirst { it >= q.qi }.let { if (it < 0) keep.size - 1 else it }
        val ms = (posSec * 1000).toLong().coerceAtLeast(0)
        if (PlaybackService.playOrder(p).map { p.getMediaItemAt(it).mediaId } != ids || p.shuffleModeEnabled != q.shuffle) try {
            PlaybackService.following = true
            // Shuffled elsewhere: the list as it was underneath and that device's order on top, so shuffle off here goes back to the list.
            val natural = q.order?.filter { id -> q.ids.indexOf(id).let { it >= 0 && known[it] } }?.takeIf { q.shuffle && it.sorted() == ids.sorted() }
            val list = natural ?: ids
            val used = BooleanArray(list.size)
            val shuffled = IntArray(ids.size) { i -> list.indices.first { !used[it] && list[it] == ids[i] }.also { used[it] = true } }
            p.setMediaItems(list.mapNotNull { resolve(it) }, shuffled[qi], ms)
            if (q.shuffle) p.setShuffleOrder(DefaultShuffleOrder(shuffled, Random.nextLong()))
            p.shuffleModeEnabled = q.shuffle
        } finally { PlaybackService.following = false } else {
            val target = PlaybackService.playOrder(p)[qi]
            if (p.currentMediaItemIndex != target || abs(p.currentPosition - ms) > 1500) p.seekTo(target, ms)
        }
        applyRepeat(p, q.repeat)
        if (ready) { if (p.playbackState == Player.STATE_IDLE) p.prepare() }
        else { if (p.playWhenReady) p.pause(); if (p.playbackState != Player.STATE_IDLE) p.stop() }
    }

    override fun play() {
        val p = player
        if (p.mediaItemCount == 0) return
        if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }
    override fun pause() = player.pause()
    override fun toggle() = if (playing) pause() else play()
    // The deck listener applies the same spread and reports the change as for local presses.
    override fun shuffle(on: Boolean) { player.shuffleModeEnabled = on }
    override fun repeat(on: Boolean) { player.repeatMode = if (on) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF }
    // Still Connect's next from another device is a skip by hand too: the skip path when the song is left early.
    override fun next() { if (player.hasNextMediaItem() && PlaybackService.nextHere?.invoke(player) != true) player.seekToNextMediaItem() }
    override fun prev() { PlaybackService.leavingBack(player, item = false); player.seekToPrevious() }
    override fun seek(sec: Double) = player.seekTo((sec * 1000).toLong().coerceAtLeast(0))

    /* Handing the music over (Connect.kt bringHere): readied silently while the other device plays on, started
     * at its place with the sound rising, heard before Connect claims; giving it up, the sound falls first. */

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** The wait for the player to be ready (its player and listener), or for it to be heard. */
    private var waiting: Pair<ExoPlayer, Player.Listener>? = null
    private var listening: Runnable? = null
    private var ramp: Runnable? = null
    private var onAdvancing: (() -> Unit)? = null

    /** Media3's sink has the earliest confirmation. Polling still covers a
     * reused output that does not issue another position-advancing event. */
    fun outputAdvancing() {
        val then = onAdvancing ?: return
        if (!player.isPlaying) return
        stopWaiting()
        then()
    }

    override fun warm(track: String, posSec: Double): (() -> Unit)? {
        val p = player
        val item = p.currentMediaItem ?: return null
        if (p.playWhenReady || p.playbackState != Player.STATE_IDLE || item.mediaId != track ||
            item.localConfiguration?.uri?.scheme != "file") return null
        p.seekTo(Math.round(posSec * 1000))
        p.prepare()
        return {
            if (p === player && !p.playWhenReady && p.currentMediaItem?.mediaId == track) p.stop()
        }
    }

    override fun preload(q: ConnectQueue, posSec: Double, immediate: Boolean, ready: () -> Unit): Boolean {
        val p = player
        val target = Math.round(posSec * 1000)
        // The resting deck normally already mirrors this queue. Avoid resolving the
        // artwork and file of every song again on the tap. Seek before prepare so
        // Media3 starts reading the right range immediately, including short seeks.
        val index = p.currentMediaItemIndex
        val order = PlaybackService.playOrder(p)
        if (!playing && order.getOrNull(q.qi) == index && p.shuffleModeEnabled == q.shuffle &&
            order.size == q.ids.size && order.indices.all { p.getMediaItemAt(order[it]).mediaId == q.ids[it] }) {
            val item = p.getMediaItemAt(index)
            // A download can finish while the computer plays. Prefer it to a cold stream.
            if (item.localConfiguration?.uri?.scheme in listOf("https", "http")) {
                val track = lib.now.track(item.mediaId)
                track?.let { Mirror.localFile(it.id, it.ext) }?.let {
                    p.replaceMediaItem(index, item.buildUpon().setUri(Uri.fromFile(it)).build())
                }
            }
            applyRepeat(p, q.repeat)
        } else follow(q, posSec, ready = true)
        // Not the song that plays there (this phone does not have it): nothing to take over with.
        if (p.mediaItemCount == 0 || p.currentMediaItem?.mediaId != q.ids.getOrNull(q.qi)) return false
        // follow() tolerates small differences while merely watching.
        // A paused transfer must claim the exact place, even on the same song.
        if (abs(p.currentPosition - target) > 1) p.seekTo(target)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        if (immediate) ready() else whenReady(p, ready)
        return true
    }

    private var primed: ExoPlayer? = null

    private fun muteForHandoff(p: ExoPlayer, rate: Double) {
        stopWaiting()
        ramp?.let(main::removeCallbacks)
        ramp = null
        primed = p
        current()?.priming = true
        p.volume = 0f
        val speed = rate.toFloat()
        p.playbackParameters = androidx.media3.common.PlaybackParameters(speed, if (Speed.keepPitch) 1f else speed)
    }

    override fun prime(posSec: Double, rate: Double, moving: () -> Unit) {
        val p = player
        muteForHandoff(p, rate)
        val ms = Math.round(posSec * 1000)
        if (abs(p.currentPosition - ms) > 1) p.seekTo(ms)
        whenReady(p) {
            p.play()
            // Never count a seek as progress. Keep the gain at zero until
            // PCM is advancing and there is enough ahead for the whole fade.
            listening = heardCheck(p, { listening = null }, {
                // A codec may move to a frame boundary while the output is
                // still parked. Discard extrapolation from that seek landing.
                current()?.visualClock?.let { it.reset(it.renderedAtMs) }
                moving()
            }, buffered = true).also { main.post(it) }
        }
    }

    override fun fadeAt(startMs: Long, incoming: Boolean, done: () -> Unit) {
        val p = player
        stopWaiting()
        primed = null
        current()?.priming = false
        fade(p, if (incoming) 0f else p.volume, if (incoming) 1f else 0f,
            Connect.OVERLAP_MS, startMs) {
            if (!incoming) { p.pause(); p.volume = 1f }
            done()
        }
    }

    override fun startMuted(posSec: Double, rate: Double, moving: () -> Unit) {
        val p = player
        muteForHandoff(p, rate)
        val ms = Math.round(posSec * 1000).coerceAtLeast(0)
        if (abs(p.currentPosition - ms) > START_SLACK_MS) p.seekTo(ms)
        // A slow decoder or Bluetooth sink must not consume the fade while
        // silent. Start as soon as the seek permits, without another ready loop.
        p.play()
        whenHeard(p, moving)
    }

    override fun fadeIn(ms: Int) {
        primed = null
        current()?.priming = false
        fade(player, 0f, 1f, ms) {}
    }

    override fun fadeOut(ms: Int, done: () -> Unit) {
        val p = player
        stopWaiting()
        fade(p, p.volume, 0f, ms) { p.pause(); p.volume = 1f; done() }
    }

    override fun cancel() {
        stopWaiting()
        ramp?.let(main::removeCallbacks)
        ramp = null
        primed?.let { it.pause(); it.volume = 1f }
        primed = null
        current()?.priming = false
        // Silent and at rest: its sound back at full for the next start. Still playing (a fade out follows): left as it sounds.
        if (!playing) player.volume = 1f
    }

    private fun stopWaiting() {
        onAdvancing = null
        waiting?.let { (p, l) -> p.removeListener(l) }
        waiting = null
        listening?.let(main::removeCallbacks)
        listening = null
    }

    private fun whenReady(p: ExoPlayer, then: () -> Unit) {
        stopWaiting()
        if (p.playbackState == Player.STATE_READY) { then(); return }
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState != Player.STATE_READY) return
                stopWaiting()
                then()
            }
        }
        waiting = p to l
        p.addListener(l)
    }

    /**
     * Heard: playing, ready and its place past 0 (app.js takeHere's test) and moving on from where it started (ExoPlayer
     * counts the place from the audio output's own clock, so it moves only once sound comes out), looked at every frame.
     */
    private fun whenHeard(p: ExoPlayer, then: () -> Unit) {
        stopWaiting()
        // A small decoder seek correction can look like motion even though
        // the hardware is parked. Require two successive advancing samples.
        onAdvancing = then
        listening = heardCheck(p, ::stopWaiting, then, steady = true).also { it.run() }
    }

    /**
     * The heard test above, looked at every frame until it passes: [done] then [then]. A jump between two frames (a
     * seek, more than [JUMP_MS]) is not sound: the place has to move on from where it landed.
     */
    private fun heardCheck(p: ExoPlayer, done: () -> Unit, then: () -> Unit, buffered: Boolean = false, steady: Boolean = buffered): Runnable {
        var from = p.currentPosition
        var last = from
        var advances = 0
        return object : Runnable {
            override fun run() {
                val at = p.currentPosition
                val jumped = abs(at - last) > JUMP_MS
                if (jumped || steady && (at <= last || !p.isPlaying)) { from = at; advances = 0 }
                else if (at > last) advances++
                last = at
                val primed = !buffered || (advances >= 3 && at - from >= 48 && (p.totalBufferedDuration >=
                    (Connect.OVERLAP_MS + 800) * p.playbackParameters.speed || p.duration > 0 && p.bufferedPosition >= p.duration))
                if (primed && (!steady || advances >= 2) && !jumped && p.isPlaying && p.playbackState == Player.STATE_READY && at > 0 && at > from) { done(); then() }
                else main.postDelayed(this, FRAME_MS)
            }
        }
    }

    /** A play pressed here: Connect tells the home once it is heard (the same test as a handoff's), on a wait of its own. */
    private var sound: Runnable? = null

    override fun whenHeard(heard: () -> Unit): Boolean {
        stopHeard()
        sound = heardCheck(player, { sound = null }, heard).also { main.post(it) }
        return true
    }

    override fun stopHeard() {
        sound?.let(main::removeCallbacks)
        sound = null
    }

    /** The player's volume from [from] to [to] over [ms], on equal power curves, so a fade in over a fade out never dips or swells. */
    private fun fade(p: ExoPlayer, from: Float, to: Float, ms: Int, startMs: Long = Connect.clock(), done: () -> Unit) {
        ramp?.let(main::removeCallbacks)
        p.volume = from
        val r = object : Runnable {
            override fun run() {
                val elapsed = Connect.clock() - startMs
                val k = (elapsed.toFloat() / ms.coerceAtLeast(1)).coerceIn(0f, 1f)
                p.volume = HandoffCurve.gain(from, to, k)
                if (k < 1f) main.postDelayed(this, if (elapsed < 0) -elapsed else minOf(FRAME_MS, ms - elapsed))
                else { ramp = null; done() }
            }
        }
        ramp = r
        r.run()
    }

    private companion object {
        /** A takeover's start is this close to its place (ms), or it seeks there first. */
        const val START_SLACK_MS = 40L
        const val FRAME_MS = 16L
        /** A place this much away from the frame before (ms) jumped there (a seek), it did not play there. */
        const val JUMP_MS = 500L
    }
}

/** The handoff's fades: equal power (sine in, cosine out), so the two devices' sound adds up to a steady level. */
object HandoffCurve {
    fun gain(from: Float, to: Float, k: Float): Float {
        val t = k.coerceIn(0f, 1f) * (Math.PI / 2)
        return if (to >= from) from + (to - from) * kotlin.math.sin(t).toFloat() else to + (from - to) * kotlin.math.cos(t).toFloat()
    }
}

/** One of the service's two players with what works on its sound (PlaybackService). */
@OptIn(UnstableApi::class)
internal class PlayerDeck(val player: ExoPlayer, val song: SongSoundProcessor, val blend: app.still.music.audio.BlendProcessor, val space: app.still.music.audio.SpaceProcessor, val visualClock: VisualClock) {
    var eq: Equalizer? = null
    /** Bytes this deck has read (any source), and when a load that will not come is given up (PlaybackService.loadWatch). */
    var loaded = java.util.concurrent.atomic.AtomicLong()
    val watch = LoadWatch()
    @Volatile var eqTop = 0.0
    /** The user's reverb on this deck's song (0..1), read by [space] for every buffer. */
    @Volatile var reverb = 0f
    /** A blend starts within seconds: the player checks its clock every 10 ms (see makeDeck). */
    @Volatile var precise = false
    @Volatile var priming = false
    /** Where the playing bars read this deck's sound (LiveLevels). */
    var levels: LiveLevels.Source? = null
    /** The wake mode set on [player] now (PlaybackService.wakeFor). */
    var wake = C.WAKE_MODE_NETWORK
    var glide: Runnable = Runnable {}
    var glideFrom = 1f
    var glideTo = 1f
    var glideStart = 0L
}
