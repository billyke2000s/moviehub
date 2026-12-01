package local.tv.home;

import android.os.SystemClock;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.AspectRatioFrameLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * The film player's side panels: audio and subtitle tracks, video quality, picture size, the
 * sleep timer and "Try another link". Split out of {@link FilmPlayerActivity}.
 */
@OptIn(markerClass = UnstableApi.class)
final class PlayerMenus {

    private final FilmPlayerActivity a;

    PlayerMenus(FilmPlayerActivity activity) {
        a = activity;
    }

    private boolean ready() {
        return a.player != null;
    }

    /** Audio and subtitles on one panel, as streaming apps do: both lists, the current ones ticked. */
    void audioAndSubtitles() {
        if (!ready()) return;
        List<String> audio = ExoLiveTracks.audioTracks(a.player);
        List<String> subtitles = new ArrayList<>();
        subtitles.add("Off");
        subtitles.addAll(ExoLiveTracks.subtitleTracks(a.player));
        a.dialogOpen = true;
        SidePanel.of(a, "Audio & Subtitles")
            .group(
                "Audio",
                audio.toArray(new String[0]),
                ExoLiveTracks.selectedAudioTrack(a.player),
                "No audio tracks reported yet",
                which -> {
                    if (ready()) ExoLiveTracks.selectAudioTrack(a.player, which);
                }
            )
            .group(
                "Subtitles",
                subtitles.toArray(new String[0]),
                ExoLiveTracks.selectedSubtitleTrack(a.player) + 1,
                "This video has no subtitles",
                which -> {
                    if (ready()) ExoLiveTracks.selectSubtitleTrack(a.player, which - 1);
                }
            )
            .onDismiss(a::panelClosed)
            .show();
    }

    /** The Video button: the picture qualities the link offers, or a way to try another link. */
    void resolution() {
        if (!ready()) return;
        String size = a.videoSize();
        List<String> tracks = ExoLiveTracks.videoTracks(a.player);
        if (tracks.size() < 2) {
            a.dialogOpen = true;
            SidePanel.of(a, "Video · " + size)
                .message("This link has one picture quality. Try another link for a different one.")
                .action("Try another link", () -> a.nextLink("viewer"))
                .action("Close", null)
                .onDismiss(a::panelClosed)
                .show();
            return;
        }
        String[] names = new String[tracks.size() + 1];
        names[0] = "Automatic (recommended)";
        for (int i = 0; i < tracks.size(); i++) names[i + 1] = tracks.get(i);
        options(
            "Video · " + size,
            names,
            a.manualVideo ? ExoLiveTracks.selectedVideoTrack(a.player) + 1 : 0,
            which -> {
                if (!ready()) return;
                a.manualVideo = which > 0;
                if (which == 0) ExoLiveTracks.automaticVideo(a.player);
                else ExoLiveTracks.selectVideoTrack(a.player, which - 1);
            }
        );
    }

    /** The More button: the film's playback options. */
    void moreControls() {
        List<String> labels = new ArrayList<>();
        labels.add("Try another link");
        labels.add("Picture size");
        labels.add(
            a.sleepAt > 0
                ? "Sleep timer · " +
                      Math.max(1, (a.sleepAt - SystemClock.elapsedRealtime()) / 60000) +
                      " min left"
                : "Sleep timer"
        );
        a.dialogOpen = true;
        SidePanel panel = SidePanel.of(a, "Playback options").onDismiss(a::panelClosed);
        for (String label : labels)
            panel.option(label, () -> {
                if (label.equals("Try another link")) a.nextLink("viewer");
                else if (label.equals("Picture size")) choosePicture();
                else chooseSleep();
            });
        panel.show();
    }

    void options(String title, String[] labels, int selected, java.util.function.IntConsumer action) {
        a.dialogOpen = true;
        SidePanel.of(a, title).choices(labels, selected, action).onDismiss(a::panelClosed).show();
    }

    /** How the picture fills the screen: as made (bars kept), zoomed to fill, or stretched. */
    void choosePicture() {
        int[] modes = {
            AspectRatioFrameLayout.RESIZE_MODE_FIT,
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            AspectRatioFrameLayout.RESIZE_MODE_FILL,
        };
        int selected = 0;
        for (int i = 0; i < modes.length; i++) if (modes[i] == a.resizeMode) selected = i;
        options(
            "Picture size",
            new String[] { "Original · Fit", "Zoom to fill", "Stretch" },
            selected,
            which -> {
                a.resizeMode = modes[which];
                if (a.picture != null) a.picture.setResizeMode(a.resizeMode);
            }
        );
    }

    /** The sleep timer choice last made (0 = Off), so the list ticks it while it runs. */
    private int sleepChoice;

    void chooseSleep() {
        if (a.sleepAt == 0) sleepChoice = 0;
        long left = a.sleepAt == 0 ? 0 : Math.max(1, (a.sleepAt - SystemClock.elapsedRealtime()) / 60000);
        options(
            a.sleepAt == 0 ? "Sleep timer" : "Sleep timer · " + left + " min left",
            new String[] { "Off", "15 minutes", "30 minutes", "60 minutes", "90 minutes" },
            sleepChoice,
            which -> {
                a.overlayHandler.removeCallbacks(a.sleep);
                int[] minutes = { 0, 15, 30, 60, 90 };
                sleepChoice = which;
                a.sleepAt = which == 0 ? 0 : SystemClock.elapsedRealtime() + minutes[which] * 60000L;
                if (a.sleepAt > 0) a.overlayHandler.postDelayed(a.sleep, minutes[which] * 60000L);
            }
        );
    }
}
