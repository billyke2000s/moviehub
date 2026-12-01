package local.tv.home;

import static org.junit.Assert.*;

import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.*;
import org.junit.runner.RunWith;

/** The channel list from the MovieHub server (docs/SERVER_API.md), against a loopback fixture. */
@RunWith(AndroidJUnit4.class)
public class ChannelImporterTest {

    private Context context;
    private ChannelDatabase db;
    private ServerSocket server;
    private volatile boolean closed, broken, rejected;
    private volatile String lastRequest = "",
        lastAuth = "";
    private final AtomicInteger requests = new AtomicInteger();
    private String root;

    @Before
    public void prepare() throws Exception {
        context = ApplicationProvider.getApplicationContext();
        db = ChannelDatabase.get(context);
        db.clear();
        ServerSetup.clear(context);
        context.getSharedPreferences("serverPlaylist", 0).edit().clear().commit();
        EpgImporter.guideUrl = ""; // no programme-guide download in these tests
        server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        root = "http://127.0.0.1:" + server.getLocalPort();
        new Thread(() -> {
            while (!closed)
                try {
                    serve(server.accept());
                } catch (IOException ignored) {}
        }, "server-fixture").start();
    }

    private void serve(Socket socket) {
        try (Socket connection = socket) {
            connection.setSoTimeout(5000);
            BufferedReader reader = new BufferedReader(
                new InputStreamReader(connection.getInputStream(), StandardCharsets.US_ASCII)
            );
            String request = reader.readLine(),
                line,
                match = "";
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                String lower = line.toLowerCase(Locale.ROOT);
                if (lower.startsWith("if-none-match:")) match = line.substring(14).trim();
                if (lower.startsWith("authorization:")) lastAuth = line.substring(14).trim();
            }
            lastRequest = request;
            requests.incrementAndGet();
            int status = broken ? 503 : rejected ? 401 : match.equals("\"list-1\"") ? 304 : 200;
            String body =
                status == 200
                    ? "#EXTM3U\n#EXTINF:-1 tvg-id=\"News.uk\" group-title=\"News\",Server channel\n" +
                      root +
                      "/stream.m3u8\n"
                    : "";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            OutputStream output = connection.getOutputStream();
            output.write(
                (
                    "HTTP/1.1 " +
                    status +
                    " Fixture\r\nContent-Length: " +
                    bytes.length +
                    "\r\nETag: \"list-1\"\r\nConnection: close\r\n\r\n"
                ).getBytes(StandardCharsets.US_ASCII)
            );
            output.write(bytes);
            output.flush();
        } catch (Exception ignored) {}
    }

    private String message() {
        return ChannelImporter.status(context).message;
    }

    @Test
    public void withoutAServerNothingIsDownloaded() {
        assertFalse(ChannelImporter.run(context, () -> {}));
        assertEquals("No MovieHub server set up", message());
        assertEquals(0, requests.get());
    }

    @Test
    public void importsTheServerListThenReusesItAndKeepsItWhenTheServerFails() throws Exception {
        ServerSetup.save(context, root, "fixture-token");
        assertTrue(ChannelImporter.run(context, () -> {}));
        assertEquals("GET " + ChannelImporter.PLAYLIST + " HTTP/1.1", lastRequest);
        assertEquals("Bearer fixture-token", lastAuth);
        assertEquals(1, db.count());
        ChannelDatabase.Row row = db.all(0).get(0);
        assertEquals(root + "/stream.m3u8", db.url(row.id, row.key));
        assertEquals("News", row.group);
        assertEquals(ChannelImporter.SOURCE, row.source);
        // A finished refresh records this app version, so the next update refreshes once.
        assertEquals(
            BuildConfig.VERSION_CODE,
            context.getSharedPreferences("channelImport", 0).getInt("refreshedVersion", -1)
        );
        assertFalse(ChannelSync.updatedSinceRefresh(BuildConfig.VERSION_CODE, BuildConfig.VERSION_CODE));
        assertTrue(ChannelSync.updatedSinceRefresh(BuildConfig.VERSION_CODE - 1, BuildConfig.VERSION_CODE));
        assertTrue("A version never recorded counts as updated", ChannelSync.updatedSinceRefresh(-1, 7));

        // Unchanged on the server: HTTP 304, nothing re-imported.
        assertTrue(ChannelImporter.run(context, () -> {}));
        assertTrue(message(), message().startsWith("Channel list is up to date"));
        assertEquals(1, db.count());

        broken = true;
        assertFalse(ChannelImporter.run(context, () -> {}));
        assertTrue(message(), message().startsWith("MovieHub server is offline"));
        assertEquals("Channels are kept while the server is offline", 1, db.count());

        broken = false;
        rejected = true;
        assertFalse(ChannelImporter.run(context, () -> {}));
        assertTrue(message(), message().contains("token"));
        assertEquals(1, db.count());
    }

    @Test
    public void oldProviderChannelsGoOnceTheServerListArrives() throws Exception {
        ChannelDatabase.Writer writer = db.writer("xtream", () -> {}, n -> {});
        try {
            writer.accept(new Playlist.Channel("Old", "https://example.org/live.m3u8", "", "", ""));
            writer.commit();
        } finally {
            writer.abort();
        }
        ServerSetup.save(context, root, "fixture-token");
        broken = true;
        assertFalse(ChannelImporter.run(context, () -> {}));
        assertEquals("Nothing is removed while the server is offline", 1, db.count());
        broken = false;
        assertTrue(ChannelImporter.run(context, () -> {}));
        assertEquals(1, db.count());
        assertEquals(ChannelImporter.SOURCE, db.all(0).get(0).source);
    }

    @Test
    public void legacyCacheMigratesWithoutLosingFavouriteIdentity() throws Exception {
        Playlist.Channel channel = new Playlist.Channel(
            "Legacy channel",
            "https://legacy.example/live/user/password/42.ts",
            "News",
            "",
            ""
        );
        try (ChannelStore old = new ChannelStore(context)) {
            old.replace(java.util.Collections.singletonList(channel));
        }
        String key = ChannelQuery.key(channel.url);
        java.util.Set<String> previous = new java.util.HashSet<>(
            context.getSharedPreferences("ui", 0).getStringSet("favourites", java.util.Collections.emptySet())
        );
        try {
            context
                .getSharedPreferences("ui", 0)
                .edit()
                .putStringSet("favourites", java.util.Collections.singleton(key))
                .commit();
            ServerSetup.save(context, root, "fixture-token");
            broken = true;
            assertFalse(ChannelImporter.run(context, () -> {}));
            assertFalse(context.getDatabasePath("channels.db").exists());
            assertEquals(1, db.count());
            ChannelDatabase.Row row = db.all(0).get(0);
            assertEquals(key, row.key);
            assertEquals(channel.url, db.url(row.id, key));
            // The old database is already gone: another outage must still retain its migrated copy.
            assertFalse(ChannelImporter.run(context, () -> {}));
            assertEquals(1, db.count());
            assertNotNull(db.byKey(key));
            assertTrue(
                context
                    .getSharedPreferences("ui", 0)
                    .getStringSet("favourites", java.util.Collections.emptySet())
                    .contains(key)
            );
        } finally {
            context.getSharedPreferences("ui", 0).edit().putStringSet("favourites", previous).commit();
            context.deleteDatabase("channels.db");
        }
    }

    @After
    public void cleanup() throws Exception {
        EpgImporter.guideUrl = EpgImporter.COMBINED_GUIDE;
        closed = true;
        if (server != null) server.close();
        ServerSetup.clear(context);
        context.getSharedPreferences("serverPlaylist", 0).edit().clear().commit();
        db.clear();
    }
}
