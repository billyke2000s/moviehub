package local.tv.home;

import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.StatFs;
import android.provider.Settings;
import android.widget.LinearLayout;
import java.util.List;

/**
 * Settings → System → Help: the family's troubleshooting page. It lists only problems the person
 * at the TV can fix themselves, each with a one-press fix (see {@link HelpChecks} for the rules).
 * The technical details are in Settings → Setup → Engineer view ({@link Troubleshooting}).
 */
final class HelpPage {

    static final String TITLE = "Help";

    private final MainActivity activity;
    private volatile boolean testing;
    /** Why the last test on this page failed, in plain words; null when it didn't. */
    private volatile String testFailure;
    /** The MovieHub server's state from this page's last check, and when that was. */
    private volatile HelpChecks.Server server = HelpChecks.Server.UNKNOWN;
    private volatile long serverCheckedAt;
    private volatile boolean checkingServer;
    /** Opening Help checks the server again when the last check is older than this. */
    static final long SERVER_RECHECK_MS = 30_000;

    HelpPage(MainActivity activity) {
        this.activity = activity;
    }

    void show() {
        LinearLayout body = activity.settingsScreens.settingsLayout(
            TITLE,
            activity.settingsScreens::settings,
            "System"
        );
        SettingsScreens settings = activity.settingsScreens;
        body.addView(activity.muted("Problems on this box that you can fix yourself.", 14));
        HelpChecks.Facts facts = facts();
        List<HelpChecks.Problem> problems = HelpChecks.problems(facts);
        if (problems.isEmpty()) settings.settingCard(
            body,
            "No problems found",
            facts.mbps < 0
                ? "This box is online, has space and is up to date. Test the internet speed below if films keep stopping."
                : "This box is online, fast enough, has space and is up to date.",
            null,
            true,
            null,
            null
        );
        for (HelpChecks.Problem problem : problems)
            settings.settingCard(body, problem.title, problem.detail, null, false, problem.action, () ->
                fix(problem.fix, facts)
            );
        SpeedTest.Result tested = SpeedTest.last;
        settings.settingCard(
            body,
            "Internet speed",
            testing
                ? "Testing… this takes about 10 seconds"
                : testFailure != null
                  ? "The test didn't finish: " + testFailure + ". Try again."
                  : tested != null
                    ? SpeedTest.summary(tested)
                    : "Checks whether your internet is fast enough for films",
            null,
            false,
            testing ? null : tested == null ? "Test" : "Test again",
            this::runSpeedTest
        );
        activity.settingsStyle(body);
        if (
            ServerSetup.configured(activity) &&
            System.currentTimeMillis() - serverCheckedAt > SERVER_RECHECK_MS
        ) checkServer();
    }

    /** Asks the MovieHub server who it is, then shows the page again with the answer. */
    private void checkServer() {
        if (checkingServer) return;
        checkingServer = true;
        activity.async(
            () -> {
                HelpChecks.Server state;
                try {
                    ServerSetup.client(activity).status();
                    state = HelpChecks.Server.OK;
                } catch (ServerClient.Refused e) {
                    state = HelpChecks.Server.REFUSED;
                } catch (ServerClient.Offline e) {
                    state = HelpChecks.Server.OFFLINE;
                } catch (Exception e) {
                    // Answered, but not as expected (another API version): the box can't fix that.
                    Diagnostics.recovered("Help server check", e);
                    state = HelpChecks.Server.OK;
                } finally {
                    checkingServer = false;
                }
                server = state;
                serverCheckedAt = System.currentTimeMillis();
                return state;
            },
            state -> show()
        );
    }

    /** What the box knows now, without waiting on the network (the speed test is on request). */
    private HelpChecks.Facts facts() {
        HelpChecks.Facts facts = new HelpChecks.Facts();
        facts.connected = connected();
        facts.server = ServerSetup.configured(activity) ? server : HelpChecks.Server.NOT_SET_UP;
        // Only a real speed test judges the internet. The player's download rate (Timings.lastMbps)
        // drops to almost nothing once a film has buffered, so it reported fast lines as too slow.
        SpeedTest.Result tested = SpeedTest.last;
        facts.mbps = tested == null ? -1 : tested.mbps;
        try {
            StatFs space = new StatFs(activity.getFilesDir().getAbsolutePath());
            facts.freeBytes = space.getAvailableBytes();
            facts.totalBytes = space.getTotalBytes();
        } catch (RuntimeException e) {
            Diagnostics.recovered("Reading free space", e);
        }
        facts.preferredQuality = activity.prefs.getInt(FilmPlayerActivity.QUALITY, 1080);
        facts.updateReady = activity.updates.availableUpdate != null;
        return facts;
    }

    /** True when the box has a network that reaches the internet (Wi-Fi or cable). */
    private boolean connected() {
        try {
            ConnectivityManager manager = activity.getSystemService(ConnectivityManager.class);
            android.net.Network network = manager.getActiveNetwork();
            if (network == null) return false; // no Wi-Fi and no cable
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            return (
                capabilities != null &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            );
        } catch (RuntimeException e) {
            // Unknown is not "offline": never tell the family a problem that may not be there.
            Diagnostics.recovered("Reading the network state", e);
            return true;
        }
    }

    private void fix(HelpChecks.Fix fix, HelpChecks.Facts facts) {
        switch (fix) {
            case WIFI_SETTINGS:
                open(Settings.ACTION_WIFI_SETTINGS);
                break;
            case CHECK_SERVER:
                serverCheckedAt = 0;
                activity.toast("Checking the MovieHub server…");
                checkServer();
                break;
            case SET_UP_SERVER:
                activity.settingsScreens.accountScreen(SettingsScreens.SERVER, this::show);
                break;
            case STORAGE_SETTINGS:
                open(Settings.ACTION_INTERNAL_STORAGE_SETTINGS);
                break;
            case LOWER_QUALITY:
                int quality = HelpChecks.lowerQuality(facts);
                activity.prefs.edit().putInt(FilmPlayerActivity.QUALITY, quality).apply();
                activity.toast("Films will now play in " + (quality >= 1080 ? "1080p" : "720p"));
                show();
                break;
            case UPDATE:
                activity.updates.offerUpdate();
                break;
        }
    }

    private void open(String action) {
        try {
            activity.startActivity(new Intent(action));
        } catch (Exception e) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Exception again) {
                activity.toast("This box's settings can't be opened from here");
            }
        }
    }

    private void runSpeedTest() {
        if (testing) return;
        testing = true;
        testFailure = null;
        show();
        activity.async(
            () -> {
                try {
                    SpeedTest.run(); // stores SpeedTest.last
                } catch (Exception e) {
                    Diagnostics.recovered("Help speed test", e);
                    testFailure = ErrorMessages.explain(e).title;
                } finally {
                    testing = false;
                }
                return null;
            },
            done -> show()
        );
    }
}
