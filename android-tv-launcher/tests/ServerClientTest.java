package local.tv.home;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** ServerClient against MockMovieHubServer: the whole server contract in docs/SERVER_API.md. */
public final class ServerClientTest {

    private static int checks;

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }

    private interface Call {
        void run() throws Exception;
    }

    private static void fails(Class<? extends Exception> type, Call call, String message) {
        try {
            call.run();
        } catch (Exception e) {
            check(type.isInstance(e), message + " (got " + e.getClass().getSimpleName() + ")");
            return;
        }
        check(false, message + " (no failure)");
    }

    public static void main(String[] args) throws Exception {
        addresses();
        json();
        try (MockMovieHubServer mock = new MockMovieHubServer()) {
            contract(mock);
        }
        offline();
        System.out.println(checks + " server client checks passed");
    }

    private static void addresses() throws Exception {
        check(ServerClient.normalise(" https://tv.example.org/ ").equals("https://tv.example.org"), "Trims");
        check(ServerClient.normalise("http://192.168.1.10:8080").startsWith("http://"), "Home http allowed");
        check(ServerClient.normalise("https://example.org/moviehub").endsWith("/moviehub"), "Path kept");
        fails(ServerClient.Offline.class, () -> ServerClient.normalise(""), "Empty address");
        fails(ServerClient.Offline.class, () -> ServerClient.normalise("ftp://x.org"), "Other scheme");
        fails(ServerClient.Offline.class, () -> ServerClient.normalise("https://u:p@x.org"), "Login");
        fails(ServerClient.Offline.class, () -> ServerClient.normalise("https://x.org/?t=1"), "Query");
        fails(ServerClient.Offline.class, () -> new ServerClient("https://x.org", " "), "No token");
    }

    private static void json() throws Exception {
        Map<String, Object> value = ServerJson.object(
            "{\"a\":\"x\\\"y\\u00e9\",\"n\":12,\"b\":true,\"z\":null,\"l\":[1,{\"k\":[]}]}"
        );
        check(ServerJson.string(value, "a").equals("x\"yé"), "Escapes");
        check(ServerJson.number(value, "n", 0) == 12, "Number");
        check(value.get("b") == Boolean.TRUE && value.containsKey("z"), "Literals");
        check(((List<?>) value.get("l")).size() == 2, "Nested list");
        fails(IOException.class, () -> ServerJson.object("[1]"), "Not an object");
        fails(IOException.class, () -> ServerJson.object("{\"a\":1} x"), "Trailing text");
        fails(IOException.class, () -> ServerJson.object("{\"a\":\"open}"), "Unfinished string");
        fails(IOException.class, () -> ServerJson.object("[".repeat(40) + "]".repeat(40)), "Depth limit");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("s", "a\"b\n");
        out.put("n", 3);
        out.put("skip", null);
        out.put("l", Arrays.asList("x", "y"));
        String written = ServerJson.write(out);
        check(written.equals("{\"s\":\"a\\\"b\\u000a\",\"n\":3,\"l\":[\"x\",\"y\"]}"), "Write: " + written);
        check(ServerJson.string(ServerJson.object(written), "s").equals("a\"b\n"), "Round trip");
    }

    private static void contract(MockMovieHubServer mock) throws Exception {
        ServerClient client = new ServerClient(mock.address() + "/", MockMovieHubServer.TOKEN);
        check(client.status().equals("Mock MovieHub server"), "Status name");
        check(!ServerClient.offline(), "Online after status");

        ServerClient wrong = new ServerClient(mock.address(), "wrong");
        fails(ServerClient.Refused.class, wrong::status, "Wrong token refused");

        // Live TV: channel list, then 304 when unchanged; guide is gzip XMLTV.
        Map<String, String> cache = new HashMap<>();
        ByteArrayOutputStream playlist = new ByteArrayOutputStream();
        check(client.download("/api/v1/live/playlist.m3u", cache, playlist, 1 << 20, () -> {}), "Playlist");
        String m3u = playlist.toString(StandardCharsets.UTF_8.name());
        check(m3u.startsWith("#EXTM3U") && m3u.contains("tvg-chno=\"101\""), "Playlist content");
        check(cache.get("etag").equals("\"playlist-1\""), "ETag kept");
        ByteArrayOutputStream again = new ByteArrayOutputStream();
        check(!client.download("/api/v1/live/playlist.m3u", cache, again, 1 << 20, () -> {}), "304");
        check(again.size() == 0, "Nothing written on 304");
        fails(
            IOException.class,
            () ->
                client.download(
                    "/api/v1/live/playlist.m3u",
                    new HashMap<>(),
                    new ByteArrayOutputStream(),
                    10,
                    () -> {}
                ),
            "Size limit"
        );
        ByteArrayOutputStream guide = new ByteArrayOutputStream();
        check(
            client.download("/api/v1/live/guide.xml.gz", new HashMap<>(), guide, 1 << 20, () -> {}),
            "Guide"
        );
        String xml = new String(
            new GZIPInputStream(new java.io.ByteArrayInputStream(guide.toByteArray())).readAllBytes(),
            StandardCharsets.UTF_8
        );
        check(xml.contains("<programme") && xml.contains("BBCOne.uk"), "Guide content");
        fails(
            Exception.class,
            () ->
                client.download(
                    "/api/v1/live/guide.xml.gz",
                    new HashMap<>(),
                    new ByteArrayOutputStream(),
                    1 << 20,
                    () -> {
                        throw new InterruptedException("cancelled");
                    }
                ),
            "Cancel stops a download"
        );

        // Films: first link, report it, second link, report it, then no more links.
        ServerClient.Request film = new ServerClient.Request(603, 0, 0);
        film.maxHeight = 1080;
        ServerClient.Link first = client.play(film);
        check(first != null && first.linkId.equals("first"), "First link");
        check(first.url.startsWith(mock.address() + "/media/"), "Link URL");
        check(first.userAgent.equals("MovieHubTest/1") && first.referer.isEmpty(), "Headers");
        check(first.subtitles.size() == 1 && first.subtitles.get(0)[1].equals("en"), "Only http subtitles");
        check(film.session.equals("s-603"), "Session remembered");
        check(
            mock.plays.get(0).contains("\"type\":\"movie\"") &&
                mock.plays.get(0).contains("\"max_height\":1080"),
            "Film request"
        );
        check(!mock.plays.get(0).contains("season"), "No season for a film");
        client.report(film, first, "decoder_error", 1234);
        check(
            mock.reports.size() == 1 && mock.reports.get(0).contains("\"link_id\":\"first\""),
            "Report sent"
        );
        check(mock.reports.get(0).contains("\"position_ms\":1234"), "Report position");
        ServerClient.Link second = client.play(film);
        check(second != null && second.linkId.equals("second"), "Next link after failure");
        check(
            mock.plays.get(1).contains("\"session\":\"s-603\"") &&
                mock.plays.get(1).contains("\"failed\":[\"first\"]"),
            "Retry request"
        );
        client.report(film, second, "", -5);
        check(
            mock.reports.get(1).contains("\"reason\":\"failed\"") &&
                mock.reports.get(1).contains("\"position_ms\":0"),
            "Report defaults"
        );
        check(client.play(film) == null, "No more links");

        // Episodes carry season and episode.
        ServerClient.Request episode = new ServerClient.Request(1399, 1, 1);
        ServerClient.Link link = client.play(episode);
        check(link != null && link.linkId.equals("episode"), "Episode link");
        String sent = mock.plays.get(mock.plays.size() - 1);
        check(
            sent.contains("\"type\":\"episode\"") &&
                sent.contains("\"season\":1") &&
                sent.contains("\"episode\":1"),
            "Episode request"
        );
        check(client.play(new ServerClient.Request(999, 0, 0)) == null, "Unknown title has no links");

        // A failing server counts as offline, and recovers.
        mock.broken = true;
        fails(ServerClient.Offline.class, client::status, "HTTP 503 is offline");
        check(ServerClient.offline(), "Offline recorded");
        mock.broken = false;
        client.status();
        check(!ServerClient.offline(), "Online again");
    }

    private static void offline() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        ServerClient client = new ServerClient("http://127.0.0.1:" + port, "t");
        fails(ServerClient.Offline.class, client::status, "Nothing listening is offline");
        fails(
            ServerClient.Offline.class,
            () -> client.play(new ServerClient.Request(1, 0, 0)),
            "Play offline"
        );
        check(ServerClient.offline(), "Offline flag set");
    }
}
