package local.tv.home;

import android.app.*;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-screen film and series playback on Media3 ExoPlayer. The link comes from the MovieHub
 * server ({@link ServerClient#play}); when it fails, stalls or stops early the box tells the server
 * and asks for the next one, carrying on from the same place. Live TV plays in {@link LiveStage}.
 */
@OptIn(markerClass = UnstableApi.class)
public class FilmPlayerActivity extends Activity {

    /** Phone layout: the same scale as the rest of MovieHub (see DeviceMode). */
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        DeviceMode.scaleForPhone(this, base);
    }

    /** Links tried in one go before saying none works (the server normally says so first). */
    static final int MAX_LINKS = 10;
    /** How long a link may take to show a picture, and a buffering pause may last, before the next. */
    static final long START_MS = 30_000,
        STALL_MS = 30_000;
    /** A second Back within this time leaves the player. */
    static final long EXIT_WINDOW_MS = 3000;
    /** Settings → Playback's highest picture quality (720, 1080 or 2160; Help can lower it). */
    static final String QUALITY = "autoPlayQuality";

    final Handler overlayHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    /** Where the picture is drawn. */
    FrameLayout video;
    PlayerView picture;
    int resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT;
    /** The viewer chose a video quality in the Video panel. */
    boolean manualVideo;
    /** A side panel is open over the picture. */
    boolean dialogOpen;

    ExoPlayer player;
    /** The title at the top of the controls. */
    TextView titleView;
    final PlayerMenus menus = new PlayerMenus(this);
    private String id;
    /** The film or episode this is (see ResumePoint.titleKey), or null. */
    private String titleKey;
    private long position;
    boolean ended, foreground, dragging;
    /** Paused by the viewer. */
    boolean paused;
    private int reminderTicks;
    long sleepAt;
    final Runnable sleep = () -> {
        Toast.makeText(this, "Sleep timer finished", Toast.LENGTH_SHORT).show();
        finish();
    };
    View pause;
    ImageView pauseIcon;
    SeekBar timeline;
    TextView timeLeft, status, speed;
    android.view.View controls;
    TextView exitHint;
    private AudioManager audio;
    private AudioFocusRequest audioFocus;
    private AudioManager.OnAudioFocusChangeListener legacyFocusListener;
    private long backPressedAt;
    /** Playback has started on this link, so later buffering is a pause while watching. */
    private boolean playedOnce;
    /** The furthest position played or jumped to; decides whether an end is a real finish. */
    private long furthestMs;
    /** The resume point the link was opened at. */
    private long openedAtMs;
    private boolean nextPromptShown, nextCancelled;

    /** What the server is asked for, and the link playing now. */
    private ServerClient.Request request;
    private ServerClient.Link link;
    private int linksTried;
    /** Increases with every link asked for or opened, so a late answer for an old one is ignored. */
    private int generation;

    private final Runnable hideExitHint = () -> {
        if (exitHint != null) exitHint.setVisibility(View.GONE);
    };
    final Runnable hideOverlay = () -> {
        if (controls != null && !dragging && !dialogOpen && player != null && player.isPlaying()) {
            controls.setVisibility(View.GONE);
        }
    };
    private final Runnable startTimeout = () ->
        failover("start_timeout", "That link took too long to start.");
    private final Runnable stallTimeout = () -> failover("stalled", "That link stopped loading.");

    /** Film skips and seek-bar moves waiting to become one jump (see {@link SkipQueue}). */
    final SkipQueue skips = new SkipQueue();
    final Runnable applySkip = () -> {
        long target = skips.take();
        if (target >= 0) furthestMs = Math.max(furthestMs, target);
        if (target >= 0 && seekable()) player.seekTo(target);
    };

    boolean seekable() {
        return player != null && player.isCurrentMediaItemSeekable();
    }

    /** The length in milliseconds, or -1 when not known yet. */
    long length() {
        long duration = player == null ? C.TIME_UNSET : player.getDuration();
        return duration == C.TIME_UNSET || duration <= 0 ? -1 : duration;
    }

    private long time() {
        return player == null ? -1 : player.getCurrentPosition();
    }

    /** "1920 × 1080", or "Resolution unavailable". */
    String videoSize() {
        VideoSize size = player == null ? VideoSize.UNKNOWN : player.getVideoSize();
        return size.width > 0 ? size.width + " × " + size.height : "Resolution unavailable";
    }

    /**
     * Where playback really is: the player's time, but never more than was played or jumped to.
     * A link that closed early may report its full length as the time.
     */
    long playedPosition() {
        long reached = Math.max(furthestMs, openedAtMs);
        return PlaybackEnd.playedPosition(time(), reached);
    }

    private void launchNextEpisode() {
        if (ServerPlayback.Binge.metadata == null || isFinishing()) return;
        android.content.Intent next = new android.content.Intent(this, MainActivity.class);
        next.addFlags(
            android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
        );
        next.putExtra("bingeNext", true);
        startActivity(next);
        finish();
    }

    private boolean episode() {
        return getIntent().getStringExtra("episodeKey") != null;
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            if (player != null) {
                // While a skip is waiting, show where it will land.
                long length = length(),
                    time = skips.pending() ? skips.target() : Math.max(0, time());
                if (player.isPlaying()) furthestMs = Math.max(furthestMs, time());
                timeLeft.setText(length > 0 ? PlayerOverlay.timeLeft(Math.max(0, length - time)) : "—");
                if (
                    !nextPromptShown &&
                    length >= PlaybackEnd.MIN_LENGTH_MS &&
                    time > 0 &&
                    length - time <= 10000 &&
                    length - time > 0 &&
                    episode() &&
                    ServerPlayback.Binge.metadata != null
                ) {
                    nextPromptShown = true;
                    dialogOpen = true;
                    SidePanel.of(FilmPlayerActivity.this, "Up next")
                        .message("Ready for the next episode?")
                        .action("Play next episode", () -> launchNextEpisode())
                        .action("Keep watching", () -> nextCancelled = true)
                        .onDismiss(FilmPlayerActivity.this::panelClosed)
                        .show();
                }
                // A programme reminder that is due shows over the picture (checked every 15 s).
                if (++reminderTicks % 15 == 0 && !dialogOpen) showDueReminder();
                speed.setText(player.isPlaying() ? "" : "Loading…");
                timeline.setEnabled(seekable() && length > 0);
                if (!dragging && length > 0) timeline.setProgress(
                    (int) Math.min(1000, (time * 1000) / length)
                );
            }
            if (foreground) overlayHandler.postDelayed(this, 1000);
        }
    };

    int dp(int n) {
        return (int) (n * getResources().getDisplayMetrics().density + .5f);
    }

    void revealControls() {
        if (controls == null) return;
        boolean hidden = controls.getVisibility() != View.VISIBLE;
        controls.setVisibility(View.VISIBLE);
        if (hidden) pause.requestFocus();
        overlayHandler.removeCallbacks(hideOverlay);
        overlayHandler.postDelayed(hideOverlay, 4500);
    }

    private void immersive() {
        getWindow()
            .getDecorView()
            .setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN |
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            );
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) immersive();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            // Acted on when the key is released, so a held key counts as one press.
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) onBackKey();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int key = event.getKeyCode();
            if (key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                toggle();
                return true;
            }
            if (key == KeyEvent.KEYCODE_MEDIA_PLAY) {
                if (player != null) player.play();
                paused = false;
                revealControls();
                return true;
            }
            if (key == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                if (player != null) player.pause();
                paused = true;
                showPlaying(false);
                revealControls();
                return true;
            }
            if (key == KeyEvent.KEYCODE_MEDIA_REWIND) {
                seek(-10000);
                return true;
            }
            if (key == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                seek(10000);
                return true;
            }
            if (key >= KeyEvent.KEYCODE_DPAD_UP && key <= KeyEvent.KEYCODE_DPAD_CENTER) {
                if (controls.getVisibility() != View.VISIBLE) {
                    revealControls();
                    return true;
                }
                revealControls();
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        immersive();
        id = getIntent().getStringExtra("id");
        titleKey = getIntent().getStringExtra("titleKey");
        if (id == null) id = "media";
        int tmdb = getIntent().getIntExtra("tmdb", 0);
        if (tmdb <= 0) {
            Toast.makeText(this, "Nothing to play", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        request = new ServerClient.Request(
            tmdb,
            getIntent().getIntExtra("season", 0),
            getIntent().getIntExtra("episode", 0)
        );
        int screen = screenHeight(),
            wanted = getSharedPreferences("ui", MODE_PRIVATE).getInt(QUALITY, 1080);
        request.maxHeight = screen > 0 ? Math.min(screen, wanted) : wanted;
        position = state == null ? ResumePoint.load(this, id, titleKey) : state.getLong("position");
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        video = new FrameLayout(this);
        picture = new PlayerView(this);
        picture.setUseController(false);
        picture.setResizeMode(resizeMode);
        picture.setShutterBackgroundColor(Color.BLACK);
        picture.setKeepContentOnPlayerReset(true);
        picture.setFocusable(false);
        picture.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        video.addView(picture, new FrameLayout.LayoutParams(-1, -1));
        root.addView(video, new FrameLayout.LayoutParams(-1, -1));
        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(18);
        status.setShadowLayer(dp(6), 0, dp(1), 0xcc000000);
        status.setGravity(Gravity.CENTER);
        status.setText("Finding a link…");
        root.addView(status, new FrameLayout.LayoutParams(-1, -1));
        PlayerOverlay.build(this, root);
        // An air mouse's OK arrives as a click on the picture: same overlay as the OK key.
        root.setOnClickListener(v -> revealControls());
        setContentView(root);
        pause.requestFocus();
        revealControls();
    }

    /** The tallest picture this screen shows (1080, 2160 …), sent to the server; 0 when unknown. */
    @SuppressWarnings("deprecation")
    private int screenHeight() {
        try {
            Display display = getWindowManager().getDefaultDisplay();
            Display.Mode mode = display.getMode();
            return Math.min(mode.getPhysicalWidth(), mode.getPhysicalHeight());
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Shows the play or pause icon to match the player. */
    private void showPlaying(boolean playing) {
        if (pauseIcon == null) return;
        pauseIcon.setImageResource(playing ? R.drawable.ic_player_pause : R.drawable.ic_player_play);
        pause.setContentDescription(playing ? "Pause" : "Play");
    }

    @SuppressWarnings("deprecation")
    private int legacyRequestFocus(AudioManager.OnAudioFocusChangeListener listener) {
        return audio.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
    }

    @SuppressWarnings("deprecation")
    private void legacyAbandonFocus(AudioManager.OnAudioFocusChangeListener listener) {
        audio.abandonAudioFocus(listener);
    }

    @Override
    public void onStart() {
        super.onStart();
        foreground = true;
        if (request == null) return;
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        AudioManager.OnAudioFocusChangeListener onFocusChange = change -> {
            if (change < 0 && player != null) {
                player.pause();
                paused = true;
                showPlaying(false);
                revealControls();
            }
        };
        int focus;
        if (Build.VERSION.SDK_INT >= 26) {
            audioFocus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setOnAudioFocusChangeListener(onFocusChange)
                .build();
            focus = audio.requestAudioFocus(audioFocus);
        } else {
            // Android 7 (Fire OS 6): AudioFocusRequest does not exist yet, use the older call.
            legacyFocusListener = onFocusChange;
            focus = legacyRequestFocus(onFocusChange);
        }
        if (focus == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) startPlayer();
        else showError("Audio is in use by another app.", false);
        overlayHandler.post(tick);
    }

    /** A fresh attempt: the server starts its list of links again. */
    void startPlayer() {
        if (!foreground || request == null) return;
        release();
        request.session = "";
        request.failed.clear();
        linksTried = 0;
        findLink();
    }

    private void ensurePlayer() {
        if (player != null) return;
        player = new ExoPlayer.Builder(this).build();
        player.setAudioAttributes(
            new androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            false
        );
        ExoLive.applyLanguages(player, this);
        picture.setPlayer(player);
        ExoLive.styleSubtitles(picture);
        ExoPlayer opened = player;
        player.addListener(
            new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    if (player == opened) stateChanged(state);
                }

                @Override
                public void onIsPlayingChanged(boolean playing) {
                    if (player == opened && playing) playing();
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    if (player != opened) return;
                    Diagnostics.recovered("Film player " + error.getErrorCodeName(), error);
                    failover(error.getErrorCodeName(), "That link could not be played.");
                }
            }
        );
        player.addAnalyticsListener(
            new AnalyticsListener() {
                @Override
                public void onBandwidthEstimate(
                    EventTime time,
                    int loadMs,
                    long bytesLoaded,
                    long bitrateEstimate
                ) {
                    if (bitrateEstimate > 0) Timings.lastMbps = bitrateEstimate / 1_000_000f;
                }
            }
        );
    }

    /** Asks the server for the next link, off the main thread. */
    private void findLink() {
        if (!foreground) return;
        overlayHandler.removeCallbacks(startTimeout);
        overlayHandler.removeCallbacks(stallTimeout);
        if (++linksTried > MAX_LINKS) {
            noLinks();
            return;
        }
        status.setBackgroundColor(Color.TRANSPARENT);
        status.setText(linksTried == 1 ? "Finding a link…" : "That link didn't work. Trying another…");
        status.setVisibility(View.VISIBLE);
        int ticket = ++generation;
        android.content.Context app = getApplicationContext();
        ServerClient.Request asked = request;
        io.execute(() -> {
            ServerClient.Link found = null;
            String problem = null;
            boolean offline = false;
            try {
                found = ServerSetup.client(app).play(asked);
            } catch (ServerClient.Refused e) {
                problem =
                    "The MovieHub server did not accept this box. Check the box token in Settings → Accounts.";
            } catch (ServerClient.Offline e) {
                offline = true;
            } catch (Exception e) {
                Diagnostics.recovered("Asking the server for a link", e);
                problem = "The MovieHub server sent an answer the box could not use.";
            }
            ServerClient.Link result = found;
            String message = problem;
            boolean down = offline;
            runOnUiThread(() -> {
                if (ticket != generation || !foreground || isFinishing()) return;
                if (down) showOffline();
                else if (message != null) showError(message, false);
                else if (result == null) noLinks();
                else open(result);
            });
        });
    }

    /** Plays {@code found} from the resume point. */
    private void open(ServerClient.Link found) {
        ensurePlayer();
        link = found;
        generation++;
        playedOnce = false;
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000);
        if (!found.userAgent.isEmpty()) http.setUserAgent(found.userAgent);
        if (!found.referer.isEmpty()) {
            Map<String, String> headers = new HashMap<>();
            headers.put("Referer", found.referer);
            http.setDefaultRequestProperties(headers);
        }
        MediaItem.Builder item = new MediaItem.Builder().setUri(found.url);
        String lower = found.url.toLowerCase(Locale.ROOT);
        if (lower.contains(".m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8);
        else if (lower.contains(".mpd")) item.setMimeType(MimeTypes.APPLICATION_MPD);
        List<MediaItem.SubtitleConfiguration> subtitles = new ArrayList<>();
        for (String[] subtitle : found.subtitles) {
            String path = subtitle[0].toLowerCase(Locale.ROOT);
            String mime = path.contains(".srt")
                ? MimeTypes.APPLICATION_SUBRIP
                : path.contains(".ass") || path.contains(".ssa")
                  ? MimeTypes.TEXT_SSA
                  : MimeTypes.TEXT_VTT;
            subtitles.add(
                new MediaItem.SubtitleConfiguration.Builder(Uri.parse(subtitle[0]))
                    .setMimeType(mime)
                    .setLanguage(subtitle[1].isEmpty() ? null : subtitle[1])
                    .build()
            );
        }
        item.setSubtitleConfigurations(subtitles);
        player.setMediaSource(new DefaultMediaSourceFactory(http).createMediaSource(item.build()));
        if (position > 1000) {
            // Opened at the resume point instead of starting at 0:00 and then seeking.
            player.seekTo(position);
            openedAtMs = Math.max(openedAtMs, position);
        }
        player.prepare();
        if (!paused) player.play();
        status.setText("Opening…");
        overlayHandler.removeCallbacks(startTimeout);
        overlayHandler.postDelayed(startTimeout, START_MS);
    }

    private void stateChanged(int state) {
        if (!foreground || player == null) return;
        if (state == Player.STATE_BUFFERING) {
            if (!playedOnce) return;
            Timings.markOnce("stall");
            status.setText("Loading…");
            status.setVisibility(View.VISIBLE);
            overlayHandler.removeCallbacks(stallTimeout);
            if (!paused) overlayHandler.postDelayed(stallTimeout, STALL_MS);
        } else if (state == Player.STATE_READY) {
            overlayHandler.removeCallbacks(stallTimeout);
            Timings.finish("stall", "Buffering pause while watching");
            if (playedOnce || paused) status.setVisibility(View.GONE);
        } else if (state == Player.STATE_ENDED) {
            finishedOrCutOff();
        }
    }

    private void playing() {
        overlayHandler.removeCallbacks(startTimeout);
        overlayHandler.removeCallbacks(stallTimeout);
        status.setVisibility(View.GONE);
        showPlaying(true);
        if (playedOnce) return;
        playedOnce = true;
        Timings.finish("play", "Press play to picture");
        revealControls();
    }

    /** The link reached its end: a finished film, or a link that stopped early. */
    private void finishedOrCutOff() {
        // Only positions seen while playing (or jumped to) count.
        if (!PlaybackEnd.finished(length(), furthestMs)) {
            failover("ended_early", "That link stopped before the end.");
            return;
        }
        ended = true;
        ResumePoint.clear(this, id, titleKey);
        markWatched();
        if (!nextCancelled && ServerPlayback.Binge.metadata != null && episode()) launchNextEpisode();
        else finish();
    }

    private void markWatched() {
        String episode = getIntent().getStringExtra("episodeKey");
        if (episode == null || episode.isEmpty()) return;
        android.content.SharedPreferences prefs = getSharedPreferences("ui", MODE_PRIVATE);
        Set<String> watched = new HashSet<>(prefs.getStringSet("watchedEpisodes", Collections.emptySet()));
        watched.add(episode);
        prefs.edit().putStringSet("watchedEpisodes", watched).apply();
    }

    /** A failure that happened while a menu was open, handled when the menu closes. */
    private String[] pendingFailure;

    /**
     * The link playing failed ({@code reason} for the server, {@code message} for the viewer):
     * tell the server, then ask for the next link and carry on from the same place.
     */
    void failover(String reason, String message) {
        if (!foreground || isFinishing() || request == null) return;
        if (dialogOpen) {
            pendingFailure = new String[] { reason, message };
            return;
        }
        overlayHandler.removeCallbacks(startTimeout);
        overlayHandler.removeCallbacks(stallTimeout);
        long played = playedPosition();
        if (played > 0) position = played;
        ServerClient.Link failed = link;
        link = null;
        if (player != null) player.stop();
        if (failed != null) {
            ServerClient.Request asked = request;
            long at = position;
            android.content.Context app = getApplicationContext();
            // Reported first (the same thread), so the next request already lists it as failed.
            io.execute(() -> {
                try {
                    ServerSetup.client(app).report(asked, failed, reason, at);
                } catch (Exception e) {
                    if (!failed.linkId.isEmpty() && !asked.failed.contains(failed.linkId)) asked.failed.add(
                        failed.linkId
                    );
                    Diagnostics.recovered("Reporting a failed link", e);
                }
            });
        }
        findLink();
    }

    /** "Try another link" in the player's menus. */
    void nextLink(String reason) {
        failover(reason, "Trying another link.");
    }

    private void noLinks() {
        showError("No working link was found for this right now. Try again later.", false);
    }

    private void showOffline() {
        if (!foreground || isFinishing()) return;
        if (player != null) player.pause();
        showPlaying(false);
        status.setText("MovieHub server is offline");
        status.setVisibility(View.VISIBLE);
        dialogOpen = true;
        SidePanel.of(this, "MovieHub server is offline")
            .message(
                "Films and series come from your MovieHub server, which can't be reached right now. " +
                    "Home, Live TV and your other apps still work."
            )
            .action("Try again", this::startPlayer)
            .action("Close player", this::finish)
            .onDismiss(this::panelClosed)
            .show();
    }

    private void showError(String message, boolean anotherLink) {
        if (!foreground || isFinishing()) return;
        overlayHandler.removeCallbacks(startTimeout);
        overlayHandler.removeCallbacks(stallTimeout);
        if (player != null) {
            long played = playedPosition();
            if (played > 0) position = played;
            player.pause();
        }
        showPlaying(false);
        status.setText("Playback unavailable");
        status.setVisibility(View.VISIBLE);
        dialogOpen = true;
        SidePanel panel = SidePanel.of(this, "Can't play this")
            .message(message)
            .action("Try again", this::startPlayer);
        if (anotherLink) panel.action("Try another link", () -> nextLink("viewer"));
        panel.action("Close player", this::finish).onDismiss(this::panelClosed).show();
    }

    /** A side panel over the video closed: show the controls again. */
    void panelClosed() {
        dialogOpen = false;
        if (pendingFailure != null) {
            String[] failure = pendingFailure;
            pendingFailure = null;
            overlayHandler.post(() -> failover(failure[0], failure[1]));
        }
        revealControls();
    }

    /**
     * Back first puts the controls away, then asks "Press Back again", and only leaves on another
     * press within {@link #EXIT_WINDOW_MS}, so a stray press does not stop the film.
     */
    private void onBackKey() {
        long now = SystemClock.elapsedRealtime();
        if (ended || player == null || now - backPressedAt < EXIT_WINDOW_MS) {
            finish();
            return;
        }
        if (controls != null && controls.getVisibility() == View.VISIBLE) {
            overlayHandler.removeCallbacks(hideOverlay);
            controls.setVisibility(View.GONE);
            return;
        }
        backPressedAt = now;
        exitHint.setVisibility(View.VISIBLE);
        overlayHandler.removeCallbacks(hideExitHint);
        overlayHandler.postDelayed(hideExitHint, EXIT_WINDOW_MS);
    }

    void toggle() {
        revealControls();
        if (player == null) return;
        if (player.isPlaying()) {
            player.pause();
            paused = true;
            overlayHandler.removeCallbacks(stallTimeout);
            showPlaying(false);
        } else {
            player.play();
            paused = false;
            showPlaying(true);
        }
        revealControls();
    }

    /** Skips back or forward, combining quick presses into one jump ({@link SkipQueue}). */
    void seek(long delta) {
        revealControls();
        if (!seekable()) return;
        long length = length();
        showSkipTarget(skips.skip(time(), delta, length), length);
    }

    /** Shows a waiting film jump on the controls and jumps once the presses stop. */
    void showSkipTarget(long target, long length) {
        if (length > 0) {
            timeline.setProgress((int) Math.min(1000, (target * 1000) / length));
            timeLeft.setText(PlayerOverlay.timeLeft(Math.max(0, length - target)));
        }
        overlayHandler.removeCallbacks(applySkip);
        overlayHandler.postDelayed(applySkip, SkipQueue.DELAY_MS);
    }

    /** "Watch now" on a reminder leaves for the guide, which opens the channel. */
    private void showDueReminder() {
        Reminders.show(this, reminder -> {
            Reminders.pending = reminder;
            finish();
        });
    }

    private void release() {
        generation++;
        skips.clear();
        overlayHandler.removeCallbacks(applySkip);
        overlayHandler.removeCallbacks(startTimeout);
        overlayHandler.removeCallbacks(stallTimeout);
        link = null;
        if (player != null) {
            if (picture != null) picture.setPlayer(null);
            player.release();
            player = null;
        }
    }

    @Override
    public void onStop() {
        overlayHandler.removeCallbacksAndMessages(null);
        sleepAt = 0;
        foreground = false;
        if (player != null) {
            // Never more than was played or jumped to (see playedPosition). Before playback starts
            // the time is 0, and the resume point the link opened at is kept.
            long played = playedPosition();
            if (played > 0) position = played;
            long length = length();
            boolean completed = ended || PlaybackEnd.watchedWhenLeaving(position, length);
            ResumePoint.save(this, id, titleKey, position, length, completed);
            if (completed) markWatched();
        }
        release();
        if (audio != null) {
            if (Build.VERSION.SDK_INT >= 26) {
                if (audioFocus != null) audio.abandonAudioFocusRequest(audioFocus);
            } else if (legacyFocusListener != null) legacyAbandonFocus(legacyFocusListener);
        }
        super.onStop();
    }

    @Override
    public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong("position", Math.max(position, playedPosition()));
    }

    @Override
    public void onDestroy() {
        SidePanel.closeFor(this);
        overlayHandler.removeCallbacksAndMessages(null);
        release();
        io.shutdownNow();
        super.onDestroy();
    }
}
