package local.tv.home;

import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;
import java.util.Locale;

/**
 * The one Live TV player, on Media3 ExoPlayer, drawn by Media3's own
 * {@link PlayerView} (the standard Android TV picture: correct shape, subtitles, surface lifecycle).
 * There is one view for all of Live TV ({@link LiveStage}); it is resized, never handed over.
 *
 * <p>A channel's address comes from the MovieHub server's channel list and plays as it is; the
 * server handles finding and renewing links. Live playback uses ExoPlayer's own handling (live
 * edge, quality switching, device workarounds).
 * Errors reopen the channel at most twice; after that the owner keeps trying (see LiveStage).
 *
 * <p>An event log records what the player did (decoder, video formats, quality switches, dropped
 * frames, errors, and the picture stopping while sound plays) so a freeze can be explained. It only
 * records; it never repairs.
 */
@OptIn(markerClass = UnstableApi.class)
final class ExoLive {

    interface Listener {
        void playing();

        void buffering(boolean buffering);

        void failed(String reason);

        /**
         * Whether another source of this channel is waiting to be tried. A failing source then
         * moves on at once instead of being reopened, as the standard player does.
         */
        default boolean hasAlternative() {
            return false;
        }
    }

    /** Reopens per selection before the owner is told it failed (see {@link LiveStallRules}). */
    static final int MAX_REOPENS = 2;
    /** Events kept for the log. */
    static final int LOG_SIZE = ExoLiveLog.SIZE;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static ExoPlayer player;
    private static PlayerView view;
    private static Context app;
    private static String url;
    private static Object owner;
    private static Listener listener;
    private static int generation;
    /** Buffering, dead-stream and reconnect rules ported from the LibVLC live player. */
    private static final LiveStallRules rules = new LiveStallRules();
    private static Runnable pendingReopen;
    /** A device-test hook held this opening: nothing plays and no stall is judged. */
    private static boolean held;

    /** Device tests: sees each opening and may hold it so nothing plays. Never assigned by app code. */
    interface TestOpen {
        boolean hold(String locator);
    }

    static volatile TestOpen testOpen;
    private static boolean hlsRetried;
    private static String status = "Idle";
    /** Paused by the viewer since the stream last joined the live edge (see {@link #behindLive}). */
    private static boolean behindLive;
    private static final Runnable watch = new Runnable() {
        @Override
        public void run() {
            ExoLiveLog.checkPicture(player);
            checkStalls();
            main.postDelayed(this, 1000);
        }
    };

    private ExoLive() {}

    /** The one picture for Live TV: Media3's PlayerView, without its own on-screen controls. */
    static View createVideoView(Context context) {
        PlayerView picture = new PlayerView(context);
        picture.setUseController(false);
        picture.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        picture.setShutterBackgroundColor(Color.BLACK);
        picture.setKeepContentOnPlayerReset(true);
        picture.setFocusable(false);
        picture.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        return picture;
    }

    /**
     * Plays {@code locator} (a channel address from the server's list). When it is already
     * playing and {@code restart} is false it carries on and this returns true.
     */
    static boolean play(Context context, String locator, boolean restart) {
        app = context.getApplicationContext();
        ensurePlayer();
        if (!restart && locator.equals(url) && active()) {
            player.play();
            return true;
        }
        if (!locator.equals(url)) {
            hlsRetried = false;
            event("New channel");
        }
        // A new channel, or the owner asked to start this one again: a fresh reconnect budget.
        newSelection();
        cancelReopen();
        url = locator;
        open();
        return false;
    }

    private static void ensurePlayer() {
        if (player != null) return;
        player = new ExoPlayer.Builder(app).build();
        player.setAudioAttributes(
            new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true
        );
        if (view != null) view.setPlayer(player);
        player.addListener(
            new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_BUFFERING) {
                        if (!"Buffering".equals(status) && !"Opening".equals(status)) event("Buffering");
                        status = "Buffering";
                        if (listener != null) listener.buffering(true);
                        if (
                            rules.buffering(
                                SystemClock.elapsedRealtime(),
                                true,
                                player.getPlayWhenReady(),
                                hasAlternative()
                            )
                        ) stalled("This source kept buffering");
                    } else if (state == Player.STATE_READY) {
                        status = "Playing";
                        if (listener != null) listener.buffering(false);
                        rules.buffering(
                            SystemClock.elapsedRealtime(),
                            false,
                            player.getPlayWhenReady(),
                            hasAlternative()
                        );
                    } else if (state == Player.STATE_ENDED) {
                        event("Stream ended");
                        reopen("The live stream ended");
                    }
                }

                @Override
                public void onRenderedFirstFrame() {
                    // Reconnects are refilled by 30 s of moving picture (LiveStallRules), not by
                    // one frame: a stream that plays briefly and dies must not reopen forever.
                    rules.firstPicture();
                    if (listener != null) listener.playing();
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    Diagnostics.recovered("ExoPlayer live " + error.getErrorCodeName(), error);
                    event("Error " + error.getErrorCodeName());
                    if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                        // Fell behind the live window: rejoin live without reopening the channel.
                        behindLive = false;
                        player.seekToDefaultPosition();
                        player.prepare();
                        return;
                    }
                    if (
                        !hlsRetried &&
                        (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)
                    ) {
                        // An address without an extension may still be an HLS playlist.
                        hlsRetried = true;
                        open();
                        return;
                    }
                    reopen("This source could not be played (" + error.getErrorCodeName() + ")");
                }
            }
        );
        player.addAnalyticsListener(ExoLiveLog.analytics());
        main.removeCallbacks(watch);
        main.postDelayed(watch, 1000);
    }

    /**
     * Once a second: the buffering and dead-stream rules (see {@link LiveStallRules}). Nothing is
     * judged while a link is being looked up or a reopen is waiting.
     */
    private static void checkStalls() {
        if (player == null || url == null || listener == null || pendingReopen != null || held) return;
        long frames = -1;
        DecoderCounters counters = player.getVideoDecoderCounters();
        if (counters != null) {
            counters.ensureUpdated();
            frames = counters.renderedOutputBufferCount;
        }
        if (
            rules.tick(
                SystemClock.elapsedRealtime(),
                player.getCurrentPosition(),
                frames,
                player.isPlaying(),
                player.getPlayWhenReady(),
                hasAlternative()
            )
        ) stalled(rules.lastWasBuffering() ? "This source kept buffering" : "This source stopped playing");
    }

    /** A rule above says this source is stuck: another source when one waits, else a reconnect. */
    private static void stalled(String reason) {
        event(reason);
        reopen(reason);
    }

    private static boolean hasAlternative() {
        return listener != null && listener.hasAlternative();
    }

    private static void event(String text) {
        ExoLiveLog.event(text);
    }

    /** The event log, newest first. */
    static String eventLog() {
        return ExoLiveLog.eventLog();
    }

    private static void newSelection() {
        rules.newSelection();
    }

    /**
     * Reopens the channel (a fresh link lookup), or tells the owner once the reconnect budget
     * ({@link #MAX_REOPENS}, refilled after 30 s of moving picture) is used.
     */
    private static void reopen(String reason) {
        if (url == null) return;
        // Another copy is waiting: go to it now. Reopening a failed source (a fresh lookup each
        // time) before trying the others kept the picture black for a long time.
        if (listener != null && listener.hasAlternative()) {
            status = "Failed: " + reason;
            event("Moving to another source (" + reasonShort(reason) + ")");
            listener.failed(reason);
            return;
        }
        if (!rules.reconnect()) {
            status = "Failed: " + reason;
            if (listener != null) listener.failed(reason);
            return;
        }
        status = "Reopening (" + rules.reconnects() + " of " + MAX_REOPENS + ")";
        event("Reopening the channel (" + reasonShort(reason) + ")");
        cancelReopen();
        int ticket = generation;
        pendingReopen = () -> {
            pendingReopen = null;
            if (ticket == generation && url != null && player != null) open();
        };
        main.postDelayed(pendingReopen, 1000);
    }

    private static String reasonShort(String reason) {
        return reason.length() > 60 ? reason.substring(0, 60) + "…" : reason;
    }

    private static void cancelReopen() {
        if (pendingReopen != null) main.removeCallbacks(pendingReopen);
        pendingReopen = null;
    }

    /** Opens {@code url} again from the start: the server may answer with a different link. */
    private static void open() {
        cancelReopen();
        int ticket = ++generation;
        String locator = url;
        if (locator == null || player == null) return;
        player.stop();
        applyLanguages();
        status = "Opening";
        TestOpen hook = testOpen;
        held = hook != null && hook.hold(locator);
        if (!held) start(ticket, locator);
    }

    private static void start(int ticket, String stream) {
        if (ticket != generation || player == null) return;
        // A fresh opening starts at the live edge.
        behindLive = false;
        rules.opened();
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000);
        MediaItem.Builder item = new MediaItem.Builder().setUri(stream);
        String lower = stream.toLowerCase(Locale.ROOT);
        if (hlsRetried || lower.contains(".m3u8") || lower.contains("m3u8?")) item.setMimeType(
            MimeTypes.APPLICATION_M3U8
        );
        player.setMediaSource(new DefaultMediaSourceFactory(http).createMediaSource(item.build()));
        player.prepare();
        player.play();
        status = "Opening";
    }

    /** Draws the picture in {@code picture} (the view from {@link #createVideoView}) for {@code who}. */
    static void attach(Object who, View picture, Listener events) {
        owner = who;
        listener = events;
        if (picture instanceof PlayerView && picture != view) {
            if (view != null) view.setPlayer(null);
            view = (PlayerView) picture;
            if (app == null) app = picture.getContext().getApplicationContext();
        }
        if (app != null) ensurePlayer();
        if (view != null && view.getPlayer() != player) view.setPlayer(player);
        if (view != null) styleSubtitles(view);
    }

    /**
     * Settings → Playback's audio and subtitle languages, as films and series use them: audio
     * prefers the chosen language ("Original / default" leaves the stream's own choice), and
     * subtitles in the chosen language are shown when a channel has them. "Off" leaves subtitles
     * as the stream sets them, so forced subtitles still appear. A choice made in the player's
     * menu lasts until the next channel opens.
     */
    private static void applyLanguages() {
        applyLanguages(player, app);
    }

    /** As {@link #applyLanguages()}, for any ExoPlayer (the film player uses it too). */
    static void applyLanguages(ExoPlayer player, Context app) {
        if (player == null || app == null) return;
        android.content.SharedPreferences prefs = app.getSharedPreferences("ui", Context.MODE_PRIVATE);
        String audio = prefs.getString("audioLanguage", "eng,en"),
            subtitles = prefs.getString("subtitleLanguage", "none");
        androidx.media3.common.TrackSelectionParameters.Builder wanted = player
            .getTrackSelectionParameters()
            .buildUpon()
            .clearOverrides()
            .setPreferredAudioLanguages(audio.isEmpty() ? new String[0] : audio.split(","));
        if (subtitles.equals("none")) wanted
            .setPreferredTextLanguages()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
        else wanted
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setPreferredTextLanguages(subtitles.split(","));
        player.setTrackSelectionParameters(wanted.build());
    }

    /** Subtitle size and background from Settings → Playback ({@link SubtitleStyle}). */
    static void styleSubtitles(PlayerView picture) {
        SubtitleView subtitles = picture.getSubtitleView();
        if (subtitles == null) return;
        android.content.SharedPreferences prefs = picture.getContext().getSharedPreferences("ui", 0);
        int size = prefs.getInt(SubtitleStyle.SIZE, SubtitleStyle.NORMAL);
        boolean background = prefs.getBoolean(SubtitleStyle.BACKGROUND, false);
        subtitles.setFractionalTextSize(
            SubtitleStyle.exoFraction(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION, size)
        );
        subtitles.setStyle(
            new CaptionStyleCompat(
                Color.WHITE,
                SubtitleStyle.exoBackground(background),
                Color.TRANSPARENT,
                background ? CaptionStyleCompat.EDGE_TYPE_NONE : CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                Color.BLACK,
                null
            )
        );
    }

    /** {@code who} is leaving: stops playback only if nothing else has taken the picture over. */
    static void stopIfOwner(Object who) {
        if (owner != who) return;
        stop();
    }

    static void stop() {
        generation++;
        cancelReopen();
        main.removeCallbacks(watch);
        listener = null;
        owner = null;
        if (view != null) view.setPlayer(null);
        view = null;
        if (player != null) {
            player.release();
            player = null;
        }
        ExoLiveLog.reset();
        rules.newSelection();
        hlsRetried = false;
        held = false;
        url = null;
        owner = null;
        listener = null;
        status = "Stopped";
    }

    /** Package-private playback evidence for the ExoLiveTest instrumentation suite. */
    static ExoPlayer player() {
        return player;
    }

    static PlayerView picture() {
        return view;
    }

    static boolean retryPending() {
        return pendingReopen != null;
    }

    static boolean active() {
        return player != null && url != null && player.getPlaybackState() != Player.STATE_IDLE;
    }

    static boolean isPlaying() {
        return player != null && player.isPlaying();
    }

    /** Paused by the viewer: the picture is now behind the live broadcast until Back to live. */
    static void pause() {
        if (player == null) return;
        player.pause();
        behindLive = true;
    }

    /** Paused by the viewer (the player is not set to play). */
    static boolean paused() {
        return player != null && !player.getPlayWhenReady();
    }

    /** The picture is behind the live broadcast after a pause, until Back to live or a new channel. */
    static boolean behindLive() {
        return player != null && behindLive;
    }

    /**
     * Catches up with the broadcast: jumps to the live edge when the stream keeps a live window
     * (HLS and DASH live), and returns false when it does not (the owner then reopens the channel).
     */
    static boolean backToLive() {
        if (player == null) return false;
        if (!player.isCurrentMediaItemLive() || !player.isCurrentMediaItemDynamic()) return false;
        behindLive = false;
        event("Back to live");
        player.seekToDefaultPosition();
        player.play();
        return true;
    }

    static void resume() {
        if (player != null) player.play();
    }

    static String currentUrl() {
        return active() ? url : null;
    }

    /**
     * The picture playing, for the information panel: size, frame rate, codec and bitrate, or ""
     * before the first video frame. The frame rate is the one measured on screen when known, as
     * many live streams do not state theirs.
     */
    static String videoDetails() {
        if (player == null) return "";
        Format format = player.getVideoFormat();
        if (format == null) return "";
        // The stream's own rate when it states one; otherwise the rate measured on screen.
        float fps = format.frameRate > 0 ? format.frameRate : Math.round(ExoLiveLog.drawnFps());
        int bitrate = format.bitrate > 0 ? format.bitrate : format.averageBitrate;
        String codec = format.sampleMimeType != null ? format.sampleMimeType : format.codecs;
        return VideoDetails.describe(format.width, format.height, fps, codec, bitrate);
    }

    static String status() {
        String decoder = ExoLiveLog.decoder();
        return status + (decoder.isEmpty() ? "" : " · " + decoder);
    }
}
