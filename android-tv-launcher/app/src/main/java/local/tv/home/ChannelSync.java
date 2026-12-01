package local.tv.home;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;

/** Schedules channel imports with WorkManager so they run off the UI thread and survive leaving the screen. */
final class ChannelSync {

    private ChannelSync() {}

    static final long REFRESH_HOURS = 12;
    /** Opening Home or Live TV checks the list when it is older than this. */
    static final long STALE_HOURS = 1;
    private static final String PERIODIC = "channel-refresh",
        NOW = "channel-import";

    private static Constraints network() {
        return new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
    }

    /** Keeps an automatic refresh scheduled. Safe to call repeatedly. */
    static void schedule(Context context) {
        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
            Job.class,
            REFRESH_HOURS,
            TimeUnit.HOURS
        )
            .setConstraints(network())
            .setInitialDelay(REFRESH_HOURS, TimeUnit.HOURS)
            .build();
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        );
    }

    /** Starts an import now, replacing one that is queued or running. */
    static void refreshNow(Context context) {
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(Job.class)
            .setConstraints(network())
            .build();
        ChannelImporter.markQueued();
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, request);
    }

    /**
     * Checks the server's channel list when it was last checked more than {@link #STALE_HOURS}
     * ago (the server answers "unchanged" cheaply), or after an app update. Nothing happens
     * until a MovieHub server is set up. {@code liveTvOpened} is kept for callers.
     */
    static void refreshIfStale(Context context, boolean liveTvOpened) {
        if (!ServerSetup.configured(context)) return;
        ChannelImporter.Status status = ChannelImporter.status(context);
        // A refresh that finished counts, even when some services failed: lastSuccess needs no
        // failures at all, so with a US-only service failing from the UK it was never set, and
        // every home or Live TV visit started a new full refresh.
        long last = Math.max(
            status.lastSuccess,
            context.getSharedPreferences("channelImport", 0).getLong("lastFinished", 0)
        );
        // Failed regional services must not trigger a new full import on every guide visit.
        long attempted = context.getSharedPreferences("channelImport", 0).getLong("lastAttempt", 0);
        if (System.currentTimeMillis() - attempted < TimeUnit.MINUTES.toMillis(10)) return;
        boolean updated = updatedSinceRefresh(
            context.getSharedPreferences("channelImport", 0).getInt("refreshedVersion", -1),
            BuildConfig.VERSION_CODE
        );
        if (
            !status.running &&
            !status.queued &&
            (updated || System.currentTimeMillis() - last > TimeUnit.HOURS.toMillis(STALE_HOURS))
        ) refreshNow(context);
    }

    /**
     * Whether this app version has not finished a refresh yet: an update brings new guide
     * sources and fixes, which apply only once channels are refreshed. Unknown (-1) counts as
     * updated, so the first version that records it refreshes once too.
     */
    static boolean updatedSinceRefresh(int refreshedVersion, int currentVersion) {
        return refreshedVersion != currentVersion;
    }

    public static final class Job extends Worker {

        public Job(@NonNull Context context, @NonNull WorkerParameters params) {
            super(context, params);
        }

        @NonNull
        @Override
        public Result doWork() {
            boolean ok = ChannelImporter.run(getApplicationContext(), () -> {
                if (isStopped()) throw new CancellationException();
            });
            return ok ? Result.success() : getRunAttemptCount() < 3 ? Result.retry() : Result.failure();
        }
    }
}
