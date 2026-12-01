package local.tv.home;

import android.content.Intent;
import org.json.JSONObject;

/**
 * Starts a film or episode: the player asks the MovieHub server for a link itself (see
 * {@link FilmPlayerActivity}), so nothing is searched for on the box. Also remembers the episode
 * playing, so the player can offer the next one ("Up next").
 */
final class ServerPlayback {

    private ServerPlayback() {}

    /** The episode playing, for "Up next"; null for a film. */
    static final class Binge {

        static volatile JSONObject metadata;

        static void next(MainActivity activity) {
            new SeriesPlayback(activity).next();
        }
    }

    /** The TMDB id of a title or recent-playback record, or 0. */
    static int tmdbId(JSONObject metadata) {
        return metadata == null ? 0 : metadata.optInt("tmdbId", metadata.optInt("id"));
    }

    /** The id progress is saved under (ResumePoint also keeps it by title). */
    static String id(JSONObject metadata) {
        String key = ResumePoint.titleKey(metadata);
        return key == null ? "server:" + tmdbId(metadata) : "server:" + key;
    }

    /**
     * Plays {@code metadata} (a TMDB film, or a series with "season", "episode" and "episodeKey")
     * under the on-screen {@code title}.
     */
    static void play(MainActivity activity, JSONObject metadata, String title) {
        int tmdb = tmdbId(metadata);
        if (tmdb <= 0) {
            activity.toast("This title cannot be played: it has no TMDB id");
            return;
        }
        if (!ServerSetup.configured(activity)) {
            SidePanel.of(activity, "No MovieHub server")
                .message("Films and series come from your MovieHub server. Set it up in Settings → Accounts.")
                .action("Open Settings", activity.settingsScreens::settings)
                .action("Close", null)
                .show();
            return;
        }
        boolean episode = metadata.has("episodeKey");
        String id = id(metadata);
        activity.saveRecent(title, id, metadata);
        Binge.metadata = episode ? metadata : null;
        SeriesPlayback.prefetch(activity, metadata);
        try {
            activity.startActivity(
                new Intent(activity, FilmPlayerActivity.class)
                    .putExtra("title", title)
                    .putExtra("tmdb", tmdb)
                    .putExtra("season", episode ? metadata.optInt("season") : 0)
                    .putExtra("episode", episode ? metadata.optInt("episode") : 0)
                    .putExtra("id", id)
                    .putExtra("episodeKey", episode ? metadata.optString("episodeKey") : null)
                    .putExtra("titleKey", ResumePoint.titleKey(metadata))
            );
        } catch (Exception e) {
            Diagnostics.recovered("Opening the film player", e);
            activity.toast("Could not open the player");
        }
    }
}
