package local.tv.home;

import static org.junit.Assert.*;

import android.content.*;
import android.os.SystemClock;
import android.view.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import org.junit.*;
import org.junit.runner.RunWith;

/**
 * The film player against a loopback stand-in for the MovieHub server (docs/SERVER_API.md) that
 * serves generated test video (assets/vod.mp4). Not a claim about any real server or website.
 */
@RunWith(AndroidJUnit4.class)
public class FilmPlayerTest {

    /** A hang fails with the test thread's stack instead of stopping the whole CI job. */
    @Rule
    public final org.junit.rules.Timeout timeout = org.junit.rules.Timeout.seconds(120);

    private final android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final Context context = instrumentation.getTargetContext();
    private byte[] movie;
    private ServerSocket server;
    private volatile boolean closed;
    private String root;
    private FilmPlayerActivity activity;
    /** Link ids the fixture hands out in order; "broken" points at a missing file. */
    private volatile List<String> links = Arrays.asList("good");
    private final List<String> plays = new CopyOnWriteArrayList<>();
    private final List<String> reports = new CopyOnWriteArrayList<>();

    private void await(String what, BooleanSupplier condition, long timeout) {
        long deadline = SystemClock.elapsedRealtime() + timeout;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition.getAsBoolean()) return;
            SystemClock.sleep(100);
        }
        assertTrue(what + " timed out", condition.getAsBoolean());
    }

    private boolean playing() {
        boolean[] result = new boolean[1];
        instrumentation.runOnMainSync(
            () -> result[0] = activity.player != null && activity.player.isPlaying()
        );
        return result[0];
    }

    private long position() {
        long[] result = new long[1];
        instrumentation.runOnMainSync(
            () -> result[0] = activity.player == null ? -1 : activity.player.getCurrentPosition()
        );
        return result[0];
    }

    private String panelTitle() {
        android.app.Dialog panel = SidePanel.current;
        if (panel == null || !panel.isShowing()) return null;
        View title = find(panel.getWindow().getDecorView());
        return title == null ? "" : ((android.widget.TextView) title).getText().toString();
    }

    /** The first text in a panel is its title. */
    private static View find(View view) {
        if (view instanceof android.widget.TextView) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = find(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Before
    public void prepare() throws Exception {
        try (
            InputStream input = instrumentation.getContext().getAssets().open("vod.mp4");
            ByteArrayOutputStream output = new ByteArrayOutputStream()
        ) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n);
            movie = output.toByteArray();
        }
        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        root = "http://127.0.0.1:" + server.getLocalPort();
        new Thread(() -> {
            while (!closed) {
                try {
                    Socket socket = server.accept();
                    new Thread(() -> serve(socket), "film-fixture-response").start();
                } catch (IOException ignored) {}
            }
        }, "film-fixture").start();
        ServerSetup.save(context, root, "fixture-token");
        context.getSharedPreferences("positions", 0).edit().clear().commit();
        context.getSharedPreferences("ui", 0).edit().putBoolean("autoUpdates", false).commit();
    }

    private void open() {
        Intent intent = new Intent(context, FilmPlayerActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("title", "Generated film")
            .putExtra("tmdb", 603)
            .putExtra("id", "server:title:movie:603")
            .putExtra("titleKey", "title:movie:603");
        activity = (FilmPlayerActivity) instrumentation.startActivitySync(intent);
    }

    private void serve(Socket socket) {
        try (Socket connection = socket) {
            connection.setSoTimeout(5000);
            InputStream raw = connection.getInputStream();
            BufferedReader reader = new BufferedReader(new InputStreamReader(raw, StandardCharsets.UTF_8));
            String request = reader.readLine(),
                line;
            int length = 0;
            long start = -1;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                String lower = line.toLowerCase(Locale.ROOT);
                if (lower.startsWith("content-length:")) length = Integer.parseInt(line.substring(15).trim());
                if (lower.startsWith("range: bytes=")) {
                    String from = line.substring(line.indexOf('=') + 1).split("-", 2)[0];
                    if (!from.isEmpty()) start = Long.parseLong(from);
                }
            }
            char[] body = new char[length];
            int read = 0;
            while (read < length) {
                int n = reader.read(body, read, length - read);
                if (n < 0) break;
                read += n;
            }
            String text = new String(body, 0, read);
            OutputStream out = connection.getOutputStream();
            if (request.startsWith("POST /api/v1/play ")) {
                plays.add(text);
                String reply = null;
                for (String id : links)
                    if (!text.contains("\"" + id + "\"")) {
                        String file = id.equals("broken") ? "/media/missing.mp4" : "/media/vod.mp4";
                        reply =
                            "{\"session\":\"s1\",\"link_id\":\"" + id + "\",\"url\":\"" + root + file + "\"}";
                        break;
                    }
                if (reply == null) send(out, 404, "application/json", "{\"error\":\"no_links\"}".getBytes());
                else send(out, 200, "application/json", reply.getBytes(StandardCharsets.UTF_8));
            } else if (request.startsWith("POST /api/v1/report ")) {
                reports.add(text);
                send(out, 204, "application/json", new byte[0]);
            } else if (request.startsWith("GET /media/vod.mp4 ")) {
                long from = Math.max(0, start);
                byte[] part = Arrays.copyOfRange(movie, (int) from, movie.length);
                String head =
                    (start >= 0 ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n") +
                    "Content-Type: video/mp4\r\nAccept-Ranges: bytes\r\nContent-Length: " +
                    part.length +
                    (start >= 0
                        ? "\r\nContent-Range: bytes " + from + "-" + (movie.length - 1) + "/" + movie.length
                        : "") +
                    "\r\nConnection: close\r\n\r\n";
                out.write(head.getBytes(StandardCharsets.US_ASCII));
                out.write(part);
                out.flush();
            } else {
                send(out, 404, "text/plain", "missing".getBytes());
            }
        } catch (Exception ignored) {}
    }

    private static void send(OutputStream out, int status, String type, byte[] body) throws IOException {
        out.write(
            (
                "HTTP/1.1 " +
                status +
                " Fixture\r\nContent-Type: " +
                type +
                "\r\nContent-Length: " +
                body.length +
                "\r\nConnection: close\r\n\r\n"
            ).getBytes(StandardCharsets.US_ASCII)
        );
        out.write(body);
        out.flush();
    }

    @Test
    public void playsTheServersLinkAndSkipsWithTheRemote() throws Exception {
        open();
        await("playing", this::playing, 30000);
        assertTrue("Asked the server for TMDB 603", plays.get(0).contains("\"tmdb\":603"));
        assertTrue("A film is asked for as a movie", plays.get(0).contains("\"type\":\"movie\""));
        long before = position();
        await("window focus", activity::hasWindowFocus, 5000);
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD);
        await("skipped forward", () -> position() >= before + 8000, 10000);
        UiEvidence.capture("film-player-playing");
    }

    @Test
    public void aBrokenLinkIsReportedAndTheNextOnePlays() throws Exception {
        links = Arrays.asList("broken", "good");
        open();
        await("next link playing", this::playing, 45000);
        assertEquals("One failed link reported", 1, reports.size());
        assertTrue(reports.get(0).contains("\"link_id\":\"broken\""));
        assertTrue("The retry lists the failed link", plays.get(1).contains("\"failed\":[\"broken\"]"));
        assertTrue("The retry continues the server's session", plays.get(1).contains("\"session\":\"s1\""));
    }

    @Test
    public void noLinksSaysSoInsteadOfRetryingForever() throws Exception {
        links = Collections.emptyList();
        open();
        await("panel", () -> "Can't play this".equals(panelTitle()), 20000);
        SystemClock.sleep(2000);
        assertEquals("Asked once", 1, plays.size());
        UiEvidence.capture("film-player-no-links");
    }

    @Test
    public void anOfflineServerSaysSo() throws Exception {
        int unused;
        try (ServerSocket socket = new ServerSocket(0)) {
            unused = socket.getLocalPort();
        }
        ServerSetup.save(context, "http://127.0.0.1:" + unused, "fixture-token");
        open();
        await("offline panel", () -> "MovieHub server is offline".equals(panelTitle()), 20000);
        UiEvidence.capture("film-player-server-offline");
    }

    @Test
    public void backHidesTheControlsThenAsksThenLeaves() throws Exception {
        open();
        await("playing", this::playing, 30000);
        await("window focus", activity::hasWindowFocus, 5000);
        instrumentation.runOnMainSync(activity::revealControls);
        instrumentation.waitForIdleSync();
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        instrumentation.waitForIdleSync();
        assertFalse("The first Back keeps playing", activity.isFinishing());
        assertEquals("The first Back hides the controls", View.GONE, activity.controls.getVisibility());
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        instrumentation.waitForIdleSync();
        assertFalse("The second Back still keeps playing", activity.isFinishing());
        assertEquals("The second Back asks", View.VISIBLE, activity.exitHint.getVisibility());
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        instrumentation.waitForIdleSync();
        assertTrue("Back again leaves", activity.isFinishing());
    }

    @After
    public void cleanup() throws Exception {
        if (activity != null) instrumentation.runOnMainSync(activity::finish);
        instrumentation.waitForIdleSync();
        closed = true;
        if (server != null) server.close();
        ServerSetup.clear(context);
        context.getSharedPreferences("positions", 0).edit().clear().commit();
    }
}
