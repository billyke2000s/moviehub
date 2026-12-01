package local.tv.home;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * The box's only link to the MovieHub server (contract: docs/SERVER_API.md). The server finds every
 * link; the box asks for a channel list, a guide, or a playable link for a TMDB title, and tells the
 * server when a link fails. Plain Java, so it is tested on the JVM against MockMovieHubServer.
 *
 * <p>The box token goes only to the configured server, never to a media link, and API calls do not
 * follow redirects, so the token cannot be carried to another host.
 */
final class ServerClient {

    static final int API = 1;
    static final int CONNECT_MS = 5000;
    static final int READ_MS = 15000;
    static final int MAX_REPLY = 256 * 1024;

    /** The server could not be reached, timed out or failed (HTTP 5xx), or is not set up. */
    static class Offline extends IOException {

        Offline(String message) {
            super(message);
        }
    }

    /** The server answered but refused the box token (HTTP 401 or 403). */
    static final class Refused extends IOException {

        Refused() {
            super("The MovieHub server did not accept this box's token");
        }
    }

    interface Cancel {
        void check() throws Exception;
    }

    /** One playable link for a film or episode. */
    static final class Link {

        final String session, linkId, url, userAgent, referer;
        final List<String[]> subtitles;

        Link(
            String session,
            String linkId,
            String url,
            String userAgent,
            String referer,
            List<String[]> subs
        ) {
            this.session = session;
            this.linkId = linkId;
            this.url = url;
            this.userAgent = userAgent;
            this.referer = referer;
            this.subtitles = Collections.unmodifiableList(subs);
        }
    }

    /** What to play. {@code season} and {@code episode} are 0 for a film. */
    static final class Request {

        final int tmdb, season, episode;
        int maxHeight;
        String session = "";
        final List<String> failed = new ArrayList<>();

        Request(int tmdb, int season, int episode) {
            this.tmdb = tmdb;
            this.season = season;
            this.episode = episode;
        }

        boolean episode() {
            return season > 0 || episode > 0;
        }
    }

    /** Result of the last call, for the "MovieHub server is offline" message. */
    static volatile long lastOfflineAt;
    static volatile long lastOnlineAt;

    private final String base;
    private final String token;

    ServerClient(String address, String token) throws Offline {
        this.base = normalise(address);
        this.token = token == null ? "" : token.trim();
        if (this.token.isEmpty()) throw new Offline("No box token is set");
    }

    /** True when the last call failed to reach the server and no later call succeeded. */
    static boolean offline() {
        return lastOfflineAt > lastOnlineAt;
    }

    /**
     * Checks and tidies the server address typed in Settings: http or https, a host, no account
     * details, query or fragment. Plain http is allowed because the server can be on the home network.
     */
    static String normalise(String address) throws Offline {
        String value = address == null ? "" : address.trim();
        if (value.isEmpty()) throw new Offline("No MovieHub server is set");
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("https") && !scheme.equals("http")) throw new Offline(
                "The server address must start with https:// or http://"
            );
            if (uri.getHost() == null || uri.getHost().isEmpty()) throw new Offline(
                "The server address has no host name"
            );
            if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new Offline("The server address must not contain a login, ? or #");
            }
        } catch (URISyntaxException e) {
            throw new Offline("The server address is not valid");
        }
        return value;
    }

    /** {@code GET /api/v1/status}: the server's name, after checking its API version. */
    String status() throws IOException {
        Map<String, Object> reply = ServerJson.object(text(request("GET", "/api/v1/status", null), 200));
        long api = ServerJson.number(reply, "api", -1);
        if (api != API) throw new IOException("The MovieHub server speaks a different version (" + api + ")");
        return ServerJson.string(reply, "name");
    }

    /**
     * {@code POST /api/v1/play}: the next link to try, or null when the server has no (more) links.
     * Remembers the server's session in {@code request} so the next call continues the same search.
     */
    Link play(Request request) throws IOException {
        if (request.tmdb <= 0) throw new IllegalArgumentException("TMDB id required");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tmdb", request.tmdb);
        body.put("type", request.episode() ? "episode" : "movie");
        if (request.episode()) {
            body.put("season", request.season);
            body.put("episode", request.episode);
        }
        if (request.maxHeight > 0) body.put("max_height", request.maxHeight);
        if (!request.session.isEmpty()) body.put("session", request.session);
        if (!request.failed.isEmpty()) body.put("failed", request.failed);
        HttpURLConnection connection = request("POST", "/api/v1/play", ServerJson.write(body));
        int status = code(connection);
        if (status == 404) {
            connection.disconnect();
            return null;
        }
        Map<String, Object> reply = ServerJson.object(text(connection, 200));
        String url = ServerJson.string(reply, "url");
        if (!media(url)) throw new IOException("The server sent a link that is not http(s)");
        String session = ServerJson.string(reply, "session");
        if (!session.isEmpty()) request.session = session;
        List<String[]> subtitles = new ArrayList<>();
        Object list = reply.get("subtitles");
        if (list instanceof List) {
            for (Object item : (List<?>) list) {
                if (!(item instanceof Map)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> subtitle = (Map<String, Object>) item;
                String subtitleUrl = ServerJson.string(subtitle, "url");
                if (media(subtitleUrl)) subtitles.add(new String[] {
                    subtitleUrl,
                    ServerJson.string(subtitle, "language"),
                });
            }
        }
        return new Link(
            request.session,
            ServerJson.string(reply, "link_id"),
            url,
            ServerJson.string(reply, "user_agent"),
            ServerJson.string(reply, "referer"),
            subtitles
        );
    }

    /** {@code POST /api/v1/report}: tells the server a link failed. Records it in {@code request}. */
    void report(Request request, Link link, String reason, long positionMs) throws IOException {
        if (!link.linkId.isEmpty() && !request.failed.contains(link.linkId)) request.failed.add(link.linkId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("session", link.session);
        body.put("link_id", link.linkId);
        body.put("tmdb", request.tmdb);
        body.put("reason", reason == null || reason.isEmpty() ? "failed" : reason);
        body.put("position_ms", Math.max(0, positionMs));
        HttpURLConnection connection = request("POST", "/api/v1/report", ServerJson.write(body));
        int status = code(connection);
        connection.disconnect();
        if (status / 100 != 2) throw new IOException(
            "The server did not accept the report (HTTP " + status + ")"
        );
    }

    /**
     * Downloads {@code path} (the channel list or guide) into {@code out}, at most {@code max} bytes.
     * Returns false, writing nothing, when the server says the cached copy is current (HTTP 304).
     * {@code cache} holds the previous ETag/Last-Modified and receives the new ones.
     */
    boolean download(
        String path,
        Map<String, String> cache,
        OutputStream out,
        long max,
        Cancel cancel
    ) throws Exception {
        HttpURLConnection connection = request("GET", path, null);
        try {
            String etag = cache.get("etag"),
                modified = cache.get("modified");
            if (etag != null && !etag.isEmpty()) connection.setRequestProperty("If-None-Match", etag);
            if (modified != null && !modified.isEmpty()) connection.setRequestProperty(
                "If-Modified-Since",
                modified
            );
            connection.setRequestProperty("Accept-Encoding", "identity");
            cancel.check();
            int status = code(connection);
            if (status == 304) return false;
            if (status != 200) throw new IOException("The server returned HTTP " + status + " for " + path);
            if (connection.getContentLengthLong() > max) throw new IOException("Download too large");
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[65536];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    cancel.check();
                    total += count;
                    if (total > max) throw new IOException("Download too large");
                    out.write(buffer, 0, count);
                }
            } catch (SocketTimeoutException e) {
                throw offline("The MovieHub server stopped sending");
            }
            cache.put("etag", Objects.toString(connection.getHeaderField("ETag"), ""));
            cache.put("modified", Objects.toString(connection.getHeaderField("Last-Modified"), ""));
            return true;
        } finally {
            connection.disconnect();
        }
    }

    private static boolean media(String url) {
        String lower = url == null ? "" : url.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    private HttpURLConnection request(String method, String path, String json) throws IOException {
        HttpURLConnection connection;
        try {
            connection = (HttpURLConnection) URI.create(base + path)
                .toURL()
                .openConnection();
        } catch (IOException | IllegalArgumentException e) {
            throw offline("The MovieHub server address cannot be used");
        }
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(CONNECT_MS);
        connection.setReadTimeout(READ_MS);
        connection.setUseCaches(false);
        connection.setRequestMethod(method);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("X-MovieHub-Api", String.valueOf(API));
        if (json != null) {
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(bytes.length);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(bytes);
            } catch (IOException e) {
                connection.disconnect();
                throw offline("The MovieHub server is offline");
            }
        }
        return connection;
    }

    /** The status code, recording whether the server was reachable. */
    private static int code(HttpURLConnection connection) throws IOException {
        int status;
        try {
            status = connection.getResponseCode();
        } catch (IOException e) {
            connection.disconnect();
            throw offline("The MovieHub server is offline");
        }
        if (status >= 500) {
            connection.disconnect();
            throw offline("The MovieHub server has a problem (HTTP " + status + ")");
        }
        lastOnlineAt = System.nanoTime();
        if (status == 401 || status == 403) {
            connection.disconnect();
            throw new Refused();
        }
        return status;
    }

    private static Offline offline(String message) {
        lastOfflineAt = System.nanoTime();
        return new Offline(message);
    }

    private static String text(HttpURLConnection connection, int expected) throws IOException {
        try {
            int status = code(connection);
            if (status != expected) throw new IOException("The server returned HTTP " + status);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (out.size() + count > MAX_REPLY) throw new IOException("Server reply too large");
                    out.write(buffer, 0, count);
                }
            } catch (SocketTimeoutException e) {
                throw offline("The MovieHub server stopped answering");
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            connection.disconnect();
        }
    }
}
