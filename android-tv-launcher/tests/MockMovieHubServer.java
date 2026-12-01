package local.tv.home;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.GZIPOutputStream;

/**
 * A stand-in MovieHub server for tests (contract: docs/SERVER_API.md). It serves fixed fixtures only:
 * it finds no links and contacts no website. Uses the JDK's built-in HTTP server, no dependencies.
 *
 * <p>Run on a PC for emulator testing:
 * {@code java -cp build/core-tests local.tv.home.MockMovieHubServer 8090 test-token [media-folder]}
 * then set the box's server to {@code http://10.0.2.2:8090} (the emulator's address for the PC).
 */
public final class MockMovieHubServer implements AutoCloseable {

    static final String TOKEN = "test-token";

    /** Films and episodes the mock knows: key "tmdb" or "tmdb/season/episode" → link ids in order. */
    final Map<String, List<String>> links = new LinkedHashMap<>();
    final List<String> reports = new CopyOnWriteArrayList<>();
    final List<String> plays = new CopyOnWriteArrayList<>();
    volatile boolean broken;
    volatile int guideRequests;

    private final HttpServer server;
    private final String token;
    private final Path media;

    MockMovieHubServer(int port, String token, Path media) throws IOException {
        this.token = token;
        this.media = media;
        links.put("603", Arrays.asList("first", "second"));
        links.put("1399/1/1", Collections.singletonList("episode"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    MockMovieHubServer() throws IOException {
        this(0, TOKEN, null);
    }

    String address() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8090;
        String token = args.length > 1 ? args[1] : TOKEN;
        Path media = args.length > 2 ? Paths.get(args[2]) : null;
        MockMovieHubServer mock = new MockMovieHubServer(port, token, media);
        System.out.println("Mock MovieHub server on " + mock.address() + " (token " + token + ")");
    }

    static String playlist(String base) {
        return (
            "#EXTM3U\n" +
            "#EXTINF:-1 tvg-id=\"BBCOne.uk\" tvg-name=\"BBC One\" tvg-chno=\"101\" group-title=\"Entertainment\"," +
            "BBC One\n" +
            base +
            "/live/bbc1.m3u8\n" +
            "#EXTINF:-1 tvg-id=\"ITV1.uk\" tvg-name=\"ITV1\" tvg-chno=\"103\" group-title=\"Entertainment\",ITV1\n" +
            "#EXTVLCOPT:http-user-agent=MovieHubTest/1\n" +
            base +
            "/live/itv1.m3u8\n" +
            "#EXTINF:-1 tvg-id=\"TVE.es\" tvg-name=\"La 1\" group-title=\"International\",La 1\n" +
            base +
            "/live/la1.m3u8\n"
        );
    }

    static String guide() {
        return (
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n" +
            "<channel id=\"BBCOne.uk\"><display-name>BBC One</display-name></channel>\n" +
            "<channel id=\"ITV1.uk\"><display-name>ITV1</display-name></channel>\n" +
            "<programme start=\"20260101000000 +0000\" stop=\"20991231000000 +0000\" channel=\"BBCOne.uk\">" +
            "<title>Test Programme</title></programme>\n</tv>\n"
        );
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            if (path.startsWith("/media/")) {
                media(exchange, path.substring(7));
                return;
            }
            if (broken) {
                send(exchange, 503, "application/json", "{\"error\":\"broken\"}");
                return;
            }
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (!("Bearer " + token).equals(auth)) {
                send(exchange, 401, "application/json", "{\"error\":\"token\"}");
                return;
            }
            String method = exchange.getRequestMethod();
            if (method.equals("GET") && path.equals("/api/v1/status")) {
                send(exchange, 200, "application/json", "{\"api\":1,\"name\":\"Mock MovieHub server\"}");
            } else if (method.equals("GET") && path.equals("/api/v1/live/playlist.m3u")) {
                String etag = "\"playlist-1\"";
                if (etag.equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
                    exchange.sendResponseHeaders(304, -1);
                    return;
                }
                exchange.getResponseHeaders().set("ETag", etag);
                send(exchange, 200, "audio/x-mpegurl", playlist(address()));
            } else if (method.equals("GET") && path.equals("/api/v1/live/guide.xml.gz")) {
                guideRequests++;
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
                    gzip.write(guide().getBytes(StandardCharsets.UTF_8));
                }
                send(exchange, 200, "application/gzip", bytes.toByteArray());
            } else if (method.equals("POST") && path.equals("/api/v1/play")) {
                play(exchange);
            } else if (method.equals("POST") && path.equals("/api/v1/report")) {
                reports.add(body(exchange));
                exchange.sendResponseHeaders(204, -1);
            } else {
                send(exchange, 404, "application/json", "{\"error\":\"not_found\"}");
            }
        } finally {
            exchange.close();
        }
    }

    private void play(HttpExchange exchange) throws IOException {
        String text = body(exchange);
        plays.add(text);
        Map<String, Object> request = ServerJson.object(text);
        long tmdb = ServerJson.number(request, "tmdb", 0);
        String key = ServerJson.string(request, "type").equals("episode")
            ? tmdb +
              "/" +
              ServerJson.number(request, "season", 0) +
              "/" +
              ServerJson.number(request, "episode", 0)
            : String.valueOf(tmdb);
        List<?> failed = request.get("failed") instanceof List ? (List<?>) request.get("failed") : List.of();
        for (String id : links.getOrDefault(key, List.of())) {
            if (failed.contains(id)) continue;
            String session = ServerJson.string(request, "session");
            Map<String, Object> reply = new LinkedHashMap<>();
            reply.put("session", session.isEmpty() ? "s-" + key.replace('/', '-') : session);
            reply.put("link_id", id);
            reply.put("url", address() + "/media/" + id + ".mp4");
            reply.put("user_agent", "MovieHubTest/1");
            String json = ServerJson.write(reply);
            json =
                json.substring(0, json.length() - 1) +
                ",\"subtitles\":[{\"url\":\"" +
                address() +
                "/media/" +
                id +
                ".en.vtt\",\"language\":\"en\"},{\"url\":\"file:///etc/passwd\",\"language\":\"x\"}]}";
            send(exchange, 200, "application/json", json);
            return;
        }
        send(exchange, 404, "application/json", "{\"error\":\"no_links\"}");
    }

    private void media(HttpExchange exchange, String name) throws IOException {
        Path file = media == null || name.contains("/") || name.contains("..") ? null : media.resolve(name);
        if (file == null || !Files.isRegularFile(file)) {
            send(exchange, 404, "text/plain", "missing");
            return;
        }
        exchange.sendResponseHeaders(200, Files.size(file));
        try (OutputStream out = exchange.getResponseBody()) {
            Files.copy(file, out);
        }
    }

    private static String body(HttpExchange exchange) throws IOException {
        try (InputStream input = exchange.getRequestBody()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void send(HttpExchange exchange, int status, String type, String text) throws IOException {
        send(exchange, status, type, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(
        HttpExchange exchange,
        int status,
        String type,
        byte[] bytes
    ) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
