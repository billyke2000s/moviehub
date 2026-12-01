package local.tv.home;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Downloads the MovieHub server's one channel list (docs/SERVER_API.md) and streams it into
 * {@link ChannelDatabase}, then the server's programme guide. The list is replaced atomically: a
 * failed, cancelled or offline refresh keeps the previous channels and guide.
 */
final class ChannelImporter {

    private ChannelImporter() {}

    private static final Object LOCK = new Object();
    private static volatile boolean running;
    private static volatile int progress;
    private static volatile boolean queued;

    static void markQueued() {
        queued = true;
    }

    static final class Status {

        final boolean running, queued;
        final int progress;
        final String message;
        final long lastSuccess;

        Status(boolean running, boolean queued, int progress, String message, long lastSuccess) {
            this.running = running;
            this.queued = queued;
            this.progress = progress;
            this.message = message;
            this.lastSuccess = lastSuccess;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("channelImport", Context.MODE_PRIVATE);
    }

    static Status status(Context context) {
        SharedPreferences p = prefs(context);
        return new Status(
            running,
            queued && !running,
            progress,
            p.getString("message", ""),
            p.getLong("lastSuccess", 0)
        );
    }

    /** The channel database's source name for the server's list. */
    static final String SOURCE = "server";
    static final String PLAYLIST = "/api/v1/live/playlist.m3u";
    /** The largest channel list accepted (docs/SERVER_API.md). */
    static final long MAX_PLAYLIST = 64L * 1024 * 1024;

    /** Returns true when the channel list (and guide, if any) refreshed or was already current. */
    static boolean run(Context context, ChannelDatabase.Cancel cancel) {
        synchronized (LOCK) {
            queued = false;
            running = true;
            progress = 0;
            ChannelDatabase db = ChannelDatabase.get(context);
            boolean configured = ServerSetup.configured(context);
            String problem = "";
            String guideNote = "";
            int total = 0;
            try {
                migrateLegacy(context, db, cancel);
                if (configured) {
                    ServerClient client = ServerSetup.client(context);
                    total = importServer(context, client, db, cancel);
                    cancel.check();
                    // The server's list replaces everything else, including old provider channels;
                    // the migrated cache stays until the first list from the server arrives.
                    List<String> keep = new ArrayList<>();
                    keep.add(SOURCE);
                    if (db.count() == 0) keep.add("legacy");
                    db.removeSourcesExcept(keep);
                    if (db.count() > 0) guideNote = refreshGuide(context, db, cancel);
                }
            } catch (ServerClient.Refused e) {
                problem = "The MovieHub server did not accept this box's token; previous channels kept.";
            } catch (ServerClient.Offline e) {
                problem = "MovieHub server is offline; previous channels kept.";
            } catch (Exception e) {
                problem = describe(e);
            } finally {
                running = false;
            }
            String message = !configured
                ? "No MovieHub server set up"
                : problem.isEmpty()
                  ? (total < 0
                        ? "Channel list is up to date"
                        : String.format(Locale.getDefault(), "%,d channels updated", total)) + guideNote
                  : problem;
            SharedPreferences.Editor edit = prefs(context)
                .edit()
                .putString("message", message)
                .putLong("lastAttempt", System.currentTimeMillis());
            if (configured && problem.isEmpty()) edit.putLong("lastSuccess", System.currentTimeMillis());
            // The app version that last finished a refresh, whatever its outcome: after an update,
            // ChannelSync refreshes once so fixes apply straight away.
            if (configured) edit.putInt("refreshedVersion", BuildConfig.VERSION_CODE).putLong(
                "lastFinished",
                System.currentTimeMillis()
            );
            edit.apply();
            return configured && problem.isEmpty();
        }
    }

    private static String refreshGuide(
        Context context,
        ChannelDatabase db,
        ChannelDatabase.Cancel cancel
    ) throws Exception {
        try {
            EpgImporter.Result guide = EpgImporter.run(context, db, cancel);
            return guide.programmes > 0
                ? String.format(Locale.getDefault(), " · programme guide for %,d channels", guide.channels)
                : " · no programme guide matched";
        } catch (ServerClient.Offline e) {
            return " · programme guide unavailable (server offline)";
        } catch (Exception e) {
            cancel.check();
            Diagnostics.recovered("Programme guide", e);
            return " · programme guide unavailable";
        }
    }

    /** Upgrade the previous UI cache without touching accounts, favourites or playback positions. */
    private static void migrateLegacy(
        Context context,
        ChannelDatabase db,
        ChannelDatabase.Cancel cancel
    ) throws Exception {
        java.io.File legacy = context.getDatabasePath("channels.db");
        if (!legacy.exists()) return;
        if (db.count() == 0) {
            ChannelDatabase.Writer writer = db.writer("legacy", cancel, n -> progress = n);
            try (
                android.database.sqlite.SQLiteDatabase old =
                    android.database.sqlite.SQLiteDatabase.openDatabase(
                        legacy.getPath(),
                        null,
                        android.database.sqlite.SQLiteDatabase.OPEN_READONLY
                    );
                android.database.Cursor rows = old.rawQuery(
                    "SELECT name,url,category,logo,epg FROM channels ORDER BY id",
                    null
                )
            ) {
                while (rows.moveToNext())
                    writer.accept(
                        new Playlist.Channel(
                            rows.getString(0),
                            rows.getString(1),
                            rows.getString(2),
                            rows.getString(3),
                            rows.getString(4)
                        )
                    );
                cancel.check();
                writer.commit();
            } finally {
                writer.abort();
            }
        }
        context.deleteDatabase("channels.db");
    }

    private static String describe(Exception e) {
        if (
            e instanceof java.util.concurrent.CancellationException
        ) return "update was interrupted; previous channels kept";
        return "refresh failed; previous channels kept.";
    }

    /**
     * Downloads the server's list to a file first (so a slow connection never holds the database),
     * then imports it in one transaction. Returns -1 when the server says the list has not changed
     * and the channels are already there.
     */
    private static int importServer(
        Context context,
        ServerClient client,
        ChannelDatabase db,
        ChannelDatabase.Cancel cancel
    ) throws Exception {
        SharedPreferences prefs = context.getSharedPreferences("serverPlaylist", Context.MODE_PRIVATE);
        File directory = new File(context.getFilesDir(), "channel-list");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException(
            "Channel cache unavailable"
        );
        File file = new File(directory, "playlist.m3u");
        Map<String, String> cache = new HashMap<>();
        if (db.hasSource(SOURCE)) {
            cache.put("etag", prefs.getString("etag", ""));
            cache.put("modified", prefs.getString("modified", ""));
        }
        boolean changed;
        try (OutputStream out = new FileOutputStream(file)) {
            changed = client.download(PLAYLIST, cache, out, MAX_PLAYLIST, cancel::check);
        }
        if (!changed) return -1;
        ChannelDatabase.Writer writer = db.writer(SOURCE, cancel, n -> progress = n);
        try {
            String base = ServerSetup.address(context) + PLAYLIST;
            try (Reader in = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
                // The server is the box's own; its channels may use http:// on the home network.
                Playlist.parse(in, base, true, writer::accept);
            }
            if (writer.count() == 0) throw new IOException("The server's channel list is empty");
            cancel.check();
            writer.commit();
            prefs
                .edit()
                .putString("etag", cache.get("etag"))
                .putString("modified", cache.get("modified"))
                .apply();
            return writer.count();
        } finally {
            writer.abort();
            if (!file.delete()) file.deleteOnExit();
        }
    }
}
