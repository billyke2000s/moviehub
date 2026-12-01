package local.tv.home;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import java.util.ArrayList;
import java.util.List;

/**
 * Audio, subtitle and video tracks of an ExoPlayer: the Live TV channel playing on {@link ExoLive}
 * (the methods without a player) or a film in {@link FilmPlayerActivity}.
 */
@OptIn(markerClass = UnstableApi.class)
final class ExoLiveTracks {

    private ExoLiveTracks() {}

    /** Audio tracks of the channel playing, in words: "English · Stereo · AAC" (see TrackNames). */
    static List<String> audioTracks() {
        return audioTracks(ExoLive.player());
    }

    static List<String> audioTracks(ExoPlayer player) {
        List<String> names = new ArrayList<>();
        for (Format format : formats(player, C.TRACK_TYPE_AUDIO))
            names.add(
                TrackNames.audio(
                    names.size() + 1,
                    format.language,
                    format.label,
                    format.channelCount,
                    format.sampleMimeType
                )
            );
        return names;
    }

    static int selectedAudioTrack() {
        return selected(ExoLive.player(), C.TRACK_TYPE_AUDIO);
    }

    static int selectedAudioTrack(ExoPlayer player) {
        return selected(player, C.TRACK_TYPE_AUDIO);
    }

    static void selectAudioTrack(int wanted) {
        select(ExoLive.player(), C.TRACK_TYPE_AUDIO, wanted);
    }

    static void selectAudioTrack(ExoPlayer player, int wanted) {
        select(player, C.TRACK_TYPE_AUDIO, wanted);
    }

    /** Subtitle tracks, as "English" (with the stream's label when it gives one). */
    static List<String> subtitleTracks() {
        return subtitleTracks(ExoLive.player());
    }

    static List<String> subtitleTracks(ExoPlayer player) {
        List<String> names = new ArrayList<>();
        for (Format format : formats(player, C.TRACK_TYPE_TEXT))
            names.add(TrackNames.subtitle(names.size() + 1, format.language, format.label));
        return names;
    }

    /** The subtitle track shown, or -1 when subtitles are off. */
    static int selectedSubtitleTrack() {
        return selectedSubtitleTrack(ExoLive.player());
    }

    static int selectedSubtitleTrack(ExoPlayer player) {
        if (
            player == null ||
            player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        ) {
            return -1;
        }
        return selected(player, C.TRACK_TYPE_TEXT);
    }

    /** Shows subtitle track {@code wanted}, or turns subtitles off when it is -1. */
    static void selectSubtitleTrack(int wanted) {
        selectSubtitleTrack(ExoLive.player(), wanted);
    }

    static void selectSubtitleTrack(ExoPlayer player, int wanted) {
        if (player == null) return;
        player.setTrackSelectionParameters(
            player
                .getTrackSelectionParameters()
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, wanted < 0)
                .build()
        );
        if (wanted >= 0) select(player, C.TRACK_TYPE_TEXT, wanted);
    }

    /** Video tracks as "1920 × 1080", for the film player's Video panel. */
    static List<String> videoTracks(ExoPlayer player) {
        List<String> names = new ArrayList<>();
        for (Format format : formats(player, C.TRACK_TYPE_VIDEO))
            names.add(
                format.width > 0 && format.height > 0
                    ? format.width + " \u00d7 " + format.height
                    : "Video " + (names.size() + 1)
            );
        return names;
    }

    static int selectedVideoTrack(ExoPlayer player) {
        return selected(player, C.TRACK_TYPE_VIDEO);
    }

    static void selectVideoTrack(ExoPlayer player, int wanted) {
        select(player, C.TRACK_TYPE_VIDEO, wanted);
    }

    /** Lets the player choose the video quality again (after a manual choice). */
    static void automaticVideo(ExoPlayer player) {
        if (player == null) return;
        player.setTrackSelectionParameters(
            player.getTrackSelectionParameters().buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
        );
    }

    private static List<Format> formats(ExoPlayer player, int type) {
        List<Format> formats = new ArrayList<>();
        if (player == null) return formats;
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != type) continue;
            for (int i = 0; i < group.length; i++) formats.add(group.getTrackFormat(i));
        }
        return formats;
    }

    private static int selected(ExoPlayer player, int type) {
        if (player == null) return -1;
        int index = 0;
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != type) continue;
            for (int i = 0; i < group.length; i++, index++) if (group.isTrackSelected(i)) return index;
        }
        return -1;
    }

    private static void select(ExoPlayer player, int type, int wanted) {
        if (player == null) return;
        int index = 0;
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != type) continue;
            for (int i = 0; i < group.length; i++, index++) {
                if (index != wanted) continue;
                player.setTrackSelectionParameters(
                    player
                        .getTrackSelectionParameters()
                        .buildUpon()
                        .setOverrideForType(new TrackSelectionOverride(group.getMediaTrackGroup(), i))
                        .build()
                );
                return;
            }
        }
    }
}
