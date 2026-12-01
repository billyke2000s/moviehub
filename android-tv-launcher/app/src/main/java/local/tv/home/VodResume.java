package local.tv.home;

import org.json.JSONObject;

/** Resume a title or episode: fresh TMDB details, then a fresh link from the MovieHub server. */
final class VodResume {

    private VodResume() {}

    interface Metadata {
        JSONObject get(String path) throws Exception;
    }

    static JSONObject refresh(JSONObject recent, Metadata metadata) throws Exception {
        int tmdb = recent.optInt("tmdbId");
        if (tmdb <= 0) throw new IllegalArgumentException("Title identity unavailable");
        boolean series = recent.has("season") || "tv".equals(recent.optString("media_type"));
        JSONObject title = metadata.get(
            (series ? "tv/" : "movie/") + tmdb + "?append_to_response=external_ids,alternative_titles"
        );
        title.put("tmdbId", tmdb).put("media_type", series ? "tv" : "movie");
        if (series) {
            int season = recent.optInt("season", -1),
                episode = recent.optInt("episode", -1);
            if (season < 0 || episode < 1) throw new IllegalArgumentException("Episode identity unavailable");
            JSONObject detail = metadata.get("tv/" + tmdb + "/season/" + season + "/episode/" + episode);
            title
                .put("season", season)
                .put("episode", episode)
                .put("episodeKey", tmdb + ":" + season + ":" + episode)
                .put("episodeTitle", detail.optString("name"))
                .put("runtime", detail.optInt("runtime"))
                .put("air_date", detail.optString("air_date"));
        }
        return title;
    }

    static void start(MainActivity activity, JSONObject recent, boolean restart) {
        if (restart) ResumePoint.clear(activity, recent.optString("id"), ResumePoint.titleKey(recent));
        if (recent.optInt("tmdbId") <= 0) {
            // An old cloud or direct file: it has no title the MovieHub server can find again.
            activity.toast("This can no longer be played: it was not a film or episode from the catalogue");
            return;
        }
        activity.screen("Getting ready", activity.libraryScreens::continueWatching);
        activity.page.addView(activity.muted("Checking this title…", 16));
        activity.async(
            () -> refresh(recent, activity.media::tmdb),
            title -> {
                boolean series = title.has("episode");
                activity.playbackTitle = title;
                String label = series
                    ? title.optString("name") +
                      String.format(
                          java.util.Locale.ROOT,
                          " S%02dE%02d",
                          title.getInt("season"),
                          title.getInt("episode")
                      )
                    : title.optString("title");
                activity.libraryScreens.continueWatching();
                ServerPlayback.play(activity, title, label);
            }
        );
    }
}
