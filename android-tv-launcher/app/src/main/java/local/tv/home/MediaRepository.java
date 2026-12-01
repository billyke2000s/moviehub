package local.tv.home;

import java.util.*;
import org.json.*;

final class MediaRepository {

    final Secrets secrets;
    private final CatalogueCache catalogue = new CatalogueCache();

    MediaRepository(Secrets secrets) {
        this.secrets = secrets;
    }

    static String tmdbUrl(String path, String key) throws Exception {
        if (!key.matches("(?i)[0-9a-f]{32}")) throw new IllegalArgumentException(
            "Enter the 32-character TMDB API key (v3), not the Read Access Token"
        );
        return (
            "https://api.themoviedb.org/3/" +
            path +
            (path.contains("?") ? "&" : "?") +
            "api_key=" +
            Network.q(key)
        );
    }

    JSONObject tmdb(String path) throws Exception {
        String key = secrets.get("tmdb");
        if (key.isEmpty()) throw new Exception("Connect TMDB first");
        String request = tmdbUrl(path + (path.contains("?") ? "&" : "?") + "language=en-US", key);
        String body = catalogue.get(request, () -> {
            long started = Timings.start();
            String response = Network.text(request, null, false);
            // Parse before caching: a malformed response must not make repeated visits fail.
            new JSONObject(response);
            Timings.record("TMDB request", started);
            return response;
        });
        // Callers receive independent objects: episode/detail decoration must not mutate the cache.
        return new JSONObject(body);
    }

    void trimMemory() {
        catalogue.clear();
    }
}
