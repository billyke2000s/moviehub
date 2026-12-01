package local.tv.home;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Settings tabs, account setup and playback/language preferences. */
final class SettingsScreens {

    private final MainActivity activity;
    private String selectedTab = "Accounts";

    SettingsScreens(MainActivity activity) {
        this.activity = activity;
    }

    void settings() {
        settingsTab(settingsLayout("Settings", activity.homeScreen::home, selectedTab), selectedTab);
    }

    /** Opens Settings on its Setup tab (the owner's things; see {@link SetupScreens}). */
    void setup() {
        selectedTab = SetupScreens.TAB;
        settings();
    }

    /** Shared sidebar, viewport and content spacing for Settings and its sub-pages. */
    LinearLayout settingsLayout(String title, Runnable back, String selected) {
        selectedTab = selected;
        activity.fixedScreen(title, back);
        LinearLayout layout = activity.row();
        layout.setGravity(Gravity.TOP);
        activity.page.addView(layout, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout navigation = activity.vertical();
        navigation.setPadding(0, activity.dp(8), activity.dp(22), 0);
        layout.addView(navigation, new LinearLayout.LayoutParams(activity.dp(190), -1));
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        LinearLayout body = activity.vertical();
        body.setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8));
        scroll.addView(body);
        layout.addView(scroll, new LinearLayout.LayoutParams(0, -1, 1));
        List<Button> choices = new ArrayList<>();
        for (String tab : new String[] { "Accounts", "Appearance", "Playback", "System", SetupScreens.TAB }) {
            Button choice = activity.navigationButton(tab, () -> {});
            choices.add(choice);
            LinearLayout.LayoutParams navParams = new LinearLayout.LayoutParams(-1, activity.dp(44));
            navParams.bottomMargin = activity.dp(4);
            navigation.addView(choice, navParams);
            choice.setOnClickListener(v -> {
                selectedTab = tab;
                if (!title.equals("Settings")) {
                    settings();
                    return;
                }
                for (Button other : choices) {
                    other.setSelected(other == v);
                    activity.styleFocus(other, other.hasFocus());
                }
                settingsTab(body, tab);
            });
        }
        for (Button choice : choices) {
            boolean active = choice.getText().toString().equals(selected);
            choice.setSelected(active);
            activity.styleFocus(choice, false);
            if (active) choice.requestFocus();
        }
        return body;
    }

    private String versionName() {
        try {
            return (
                "Version " +
                activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName
            );
        } catch (Exception e) {
            return "";
        }
    }

    /** The account screen for the box's MovieHub server (address and box token). */
    static final String SERVER = "MovieHub server";

    private String accountKey(String service) {
        return service.equals(SERVER) ? ServerSetup.TOKEN : service.equals("TMDB") ? "tmdb" : "premiumize";
    }

    private boolean connected(String service) {
        return service.equals(SERVER)
            ? ServerSetup.configured(activity)
            : activity.secrets.has(accountKey(service));
    }

    void accountCard(LinearLayout body, String service, String description) {
        boolean connected = connected(service);
        settingCard(
            body,
            service,
            description,
            connected ? (service.equals(SERVER) ? "Set up" : "Connected") : "Not set up",
            connected,
            connected ? "Manage" : "Set up",
            () -> accountScreen(service, this::settings)
        );
    }

    /**
     * One setting, in the style shared by every Settings tab: a bold title and short description on
     * the left, the current value on the right (green when on or connected), then one action button.
     * Returns the value label so callers can update it. {@code status} and {@code action} may be null.
     */
    TextView settingCard(
        LinearLayout body,
        String title,
        String description,
        String status,
        boolean positive,
        String action,
        Runnable onAction
    ) {
        LinearLayout card = activity.row();
        card.setPadding(activity.dp(18), activity.dp(9), activity.dp(14), activity.dp(9));
        card.setBackground(activity.box(0xff171d27));
        LinearLayout copy = activity.vertical();
        TextView name = activity.compactText(title, 19);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        copy.addView(name);
        TextView detail = activity.compactText(description, 13);
        detail.setTextColor(0xffaab4c4);
        detail.setMaxLines(4);
        detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(detail);
        card.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView value = activity.compactText(status == null ? "" : status, 13);
        statusColour(value, positive);
        if (status != null) card.addView(value);
        if (action != null) {
            Button button = activity.button(action, onAction);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(activity.dp(118), activity.dp(38));
            lp.leftMargin = activity.dp(18);
            card.addView(button, lp);
        }
        card.setMinimumHeight(activity.dp(78));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = activity.dp(8);
        body.addView(card, lp);
        return value;
    }

    private void statusColour(TextView value, boolean positive) {
        value.setTextColor(positive ? 0xff83ddb4 : 0xffaab4c4);
    }

    /** Section heading at the top of a Settings tab. */
    void heading(LinearLayout body, String text) {
        body.addView(activity.compactText(text, 23));
    }

    /**
     * A single-purpose form keeps credentials separate from settings and other providers. Opened
     * from outside Settings (Home, a catalogue, Search, the cloud), Back returns to that screen.
     */
    void accountScreen(String service) {
        accountScreen(
            service,
            activity.destination == null ? activity.homeScreen::home : activity.destination
        );
    }

    /** {@code back} is where Back, Disconnect and leaving go: Settings, or the screen it came from. */
    void accountScreen(String service, Runnable back) {
        String key = accountKey(service);
        boolean server = service.equals(SERVER);
        boolean connected = connected(service);
        activity.screen(service, back);
        // What this account is, across the top; then two ways to enter it, side by side.
        LinearLayout explanation = activity.vertical();
        explanation.setPadding(0, activity.dp(4), 0, activity.dp(12));
        activity.page.addView(explanation);
        explanation.addView(activity.text(connected ? "Manage " + service : "Set up " + service, 26));
        String description = server
            ? "Live TV, films and series \u00b7 The address and box token of your MovieHub server. " +
                "Home and your apps work without it."
            : service.equals("TMDB")
              ? "Movies, series & artwork \u00b7 Use the API Key (v3 auth) from your TMDB account’s API settings."
              : "Playback & cloud library \u00b7 Use the API key from your Premiumize account.";
        explanation.addView(activity.text(description, 16));
        LinearLayout layout = activity.row();
        layout.setGravity(Gravity.TOP);
        activity.page.addView(layout);
        // Phone sign-in or entry; Premiumize offers it only until connected.
        LinearLayout phone = null;
        if (!(service.equals("Premiumize") && connected)) {
            phone = activity.vertical();
            phone.setPadding(activity.dp(20), activity.dp(10), activity.dp(20), activity.dp(20));
            phone.setBackground(activity.box(0xff131b27));
            LinearLayout.LayoutParams phoneSize = new LinearLayout.LayoutParams(activity.dp(320), -2);
            phoneSize.rightMargin = activity.dp(16);
            layout.addView(phone, phoneSize);
            phone.addView(activity.text("Use your phone", 20));
        }
        LinearLayout form = activity.vertical();
        form.setPadding(activity.dp(20), activity.dp(10), activity.dp(20), activity.dp(20));
        form.setBackground(activity.box(0xff131b27));
        layout.addView(form, new LinearLayout.LayoutParams(0, -2, 1));
        form.addView(activity.text("Type it here", 20));
        if (service.equals("TMDB")) form.addView(
            activity.compactText("Find your key at themoviedb.org/settings/api", 13)
        );
        if (service.equals("Premiumize")) form.addView(
            activity.compactText("Find your API key at premiumize.me/account", 13)
        );
        TextView status = activity.compactText(
            connected ? "Set up · saved details are kept until a replacement is checked" : "Not set up",
            14
        );
        status.setTextColor(0xffaab4c4);
        form.addView(status);
        List<EditText> inputs = new ArrayList<>();
        if (server) {
            inputs.add(activity.field(form, "Server address", false, ServerSetup.address(activity)));
            inputs.get(0).setHint("https://tv.example.org");
            inputs.add(activity.field(form, "Box token", true, ""));
        } else {
            inputs.add(
                activity.field(form, service.equals("TMDB") ? "API Key (v3 auth)" : "API key", true, "")
            );
            inputs.get(0).setHint("Enter your key");
        }
        CheckBox reveal = new CheckBox(activity);
        reveal.setText(server ? "Show token" : "Show key");
        reveal.setTextColor(0xffaab4c4);
        EditText secret = inputs.get(inputs.size() - 1);
        reveal.setOnCheckedChangeListener((v, on) -> {
            int cursor = secret.getSelectionStart();
            secret.setTransformationMethod(
                on ? null : android.text.method.PasswordTransformationMethod.getInstance()
            );
            if (cursor >= 0) secret.setSelection(Math.min(cursor, secret.length()));
        });
        form.addView(reveal);
        Button save = activity.button(connected ? "Check & save" : "Connect", () -> {});
        form.addView(save, new LinearLayout.LayoutParams(-1, activity.dp(44)));
        save.setOnClickListener(v -> {
            List<String> values = new ArrayList<>();
            for (EditText input : inputs) {
                String value = input.getText().toString().trim();
                if (value.isEmpty()) {
                    input.setError("Required");
                    input.requestFocus();
                    return;
                }
                values.add(value);
            }
            if (service.equals("TMDB") && !values.get(0).matches("[0-9a-fA-F]{32}")) {
                inputs.get(0).setError("Use the 32-character API Key (v3 auth)");
                inputs.get(0).requestFocus();
                return;
            }
            if (server) {
                try {
                    ServerClient.normalise(values.get(0));
                } catch (Exception e) {
                    inputs.get(0).setError(e.getMessage());
                    inputs.get(0).requestFocus();
                    return;
                }
            }
            save.setEnabled(false);
            save.setText("Checking…");
            status.setText("Checking the connection…");
            int request = activity.generation;
            activity.io.execute(() -> {
                String result;
                boolean success = false;
                try {
                    if (server) {
                        result = checkServer(values.get(0), values.get(1));
                        success = true;
                    } else {
                        String credential = values.get(0);
                        if (service.equals("TMDB")) new JSONObject(
                            Network.text(MediaRepository.tmdbUrl("trending/all/week", credential), null, false)
                        ).getJSONArray("results");
                        else activity.media.premiumize("account/info", credential);
                        activity.secrets.put(key, credential);
                        success = true;
                        result = "Connected";
                    }
                } catch (ServerClient.Refused error) {
                    result = "The server did not accept this box token. Check the token.";
                } catch (Exception error) {
                    result = server
                        ? "Could not save: " + error.getMessage()
                        : "Could not verify this key. Check the key and your internet connection.";
                }
                final boolean ok = success;
                final String message = result;
                activity.runOnUiThread(() -> {
                    if (
                        activity.isFinishing() || activity.isDestroyed() || activity.generation != request
                    ) return;
                    status.setText(message);
                    status.setTextColor(ok ? 0xff83ddb4 : 0xffffb4aa);
                    save.setEnabled(true);
                    save.setText("Check & save");
                    if (ok) {
                        if (server) ChannelSync.refreshNow(activity);
                        accountScreen(service, back);
                        activity.toast(server ? message : "Connected");
                    }
                });
            });
        });
        // Long keys, links and passwords: offer a phone instead of the remote.
        if (phone != null) {
            if (service.equals("Premiumize")) PremiumizeLink.add(activity, phone, () ->
                accountScreen(service, back)
            );
            else PhoneKeyPanel.add(activity, phone, service, inputs, save);
        }
        if (connected) form.addView(
            activity.button(server ? "Remove" : "Disconnect", () ->
                SidePanel.of(activity, (server ? "Remove " : "Disconnect ") + service + "?")
                    .message(
                        server
                            ? "Live TV, films and series stop until a server is set up again. Saved channels are kept."
                            : "Remove this connection? Your other accounts and preferences will be kept."
                    )
                    .action(server ? "Remove" : "Disconnect", () -> {
                        if (server) ServerSetup.clear(activity);
                        else activity.secrets.remove(key);
                        back.run();
                    })
                    .action("Cancel", null)
                    .show()
            )
        );
    }

    /**
     * Saves the server's details after asking it who it is. A wrong token or another API version is
     * not saved; a server that cannot be reached right now is saved, so a box can be set up before
     * its server is switched on. Returns what to tell the viewer. Runs off the main thread.
     */
    private String checkServer(String address, String token) throws Exception {
        String name;
        try {
            name = new ServerClient(address, token).status();
        } catch (ServerClient.Offline offline) {
            ServerSetup.save(activity, address, token);
            return "Saved, but the server could not be reached right now";
        }
        ServerSetup.save(activity, address, token);
        return "Connected" + (name.isEmpty() ? "" : " to " + name);
    }

    /** An on/off card: the value, then Turn on or Turn off. */
    void toggle(LinearLayout parent, String title, String description, String key, boolean fallback) {
        boolean[] on = { activity.prefs.getBoolean(key, fallback) };
        TextView[] value = new TextView[1];
        Button[] button = new Button[1];
        value[0] = settingCard(
            parent,
            title,
            description,
            on[0] ? "On" : "Off",
            on[0],
            on[0] ? "Turn off" : "Turn on",
            () -> {
                on[0] = !on[0];
                activity.prefs.edit().putBoolean(key, on[0]).apply();
                value[0].setText(on[0] ? "On" : "Off");
                statusColour(value[0], on[0]);
                button[0].setText(on[0] ? "Turn off" : "Turn on");
            }
        );
        LinearLayout card = (LinearLayout) parent.getChildAt(parent.getChildCount() - 1);
        button[0] = (Button) card.getChildAt(card.getChildCount() - 1);
    }

    private void languagePreference(
        LinearLayout parent,
        String title,
        String key,
        String fallback,
        boolean subtitles
    ) {
        String[] names = subtitles
            ? new String[] {
                  "Off",
                  "English",
                  "Spanish",
                  "French",
                  "German",
                  "Italian",
                  "Portuguese",
                  "Dutch",
                  "Polish",
                  "Japanese",
                  "Korean",
                  "Chinese",
                  "Hindi",
                  "Arabic",
              }
            : new String[] {
                  "English",
                  "Original / default",
                  "Spanish",
                  "French",
                  "German",
                  "Italian",
                  "Portuguese",
                  "Dutch",
                  "Polish",
                  "Japanese",
                  "Korean",
                  "Chinese",
                  "Hindi",
                  "Arabic",
              };
        String[] codes = subtitles
            ? new String[] {
                  "none",
                  "eng,en",
                  "spa,es",
                  "fra,fre,fr",
                  "deu,ger,de",
                  "ita,it",
                  "por,pt",
                  "nld,dut,nl",
                  "pol,pl",
                  "jpn,ja",
                  "kor,ko",
                  "zho,chi,zh",
                  "hin,hi",
                  "ara,ar",
              }
            : new String[] {
                  "eng,en",
                  "",
                  "spa,es",
                  "fra,fre,fr",
                  "deu,ger,de",
                  "ita,it",
                  "por,pt",
                  "nld,dut,nl",
                  "pol,pl",
                  "jpn,ja",
                  "kor,ko",
                  "zho,chi,zh",
                  "hin,hi",
                  "ara,ar",
              };
        String value = activity.prefs.getString(key, fallback);
        int chosen = 0;
        for (int i = 0; i < codes.length; i++) if (codes[i].equals(value)) chosen = i;
        TextView[] shown = new TextView[1];
        shown[0] = settingCard(
            parent,
            title,
            subtitles
                ? "Chosen automatically for films, series and Live TV, when the video has them"
                : "Chosen automatically for films, series and Live TV, when the video has it",
            names[chosen],
            !names[chosen].equals("Off"),
            "Change",
            () -> {
                String current = activity.prefs.getString(key, fallback);
                int selected = 0;
                for (int i = 0; i < codes.length; i++) if (codes[i].equals(current)) selected = i;
                SidePanel.of(activity, title)
                    .choices(names, selected, which -> {
                        activity.prefs.edit().putString(key, codes[which]).apply();
                        shown[0].setText(names[which]);
                        statusColour(shown[0], !names[which].equals("Off"));
                    })
                    .show();
            }
        );
    }

    /**
     * One switch for automatic play of films and series (they were two). On means both are on; the
     * two preferences keep their keys, so a box with only one of them on shows Off until changed.
     */
    private void automaticPlay(LinearLayout body) {
        boolean[] on = {
            activity.prefs.getBoolean(AutoPlayback.MOVIES, true) &&
                activity.prefs.getBoolean(AutoPlayback.SERIES, true),
        };
        TextView[] value = new TextView[1];
        Button[] button = new Button[1];
        value[0] = settingCard(
            body,
            "Automatic play",
            "Pick the best source by itself when you press Play on a film or episode",
            on[0] ? "On" : "Off",
            on[0],
            on[0] ? "Turn off" : "Turn on",
            () -> {
                on[0] = !on[0];
                activity.prefs
                    .edit()
                    .putBoolean(AutoPlayback.MOVIES, on[0])
                    .putBoolean(AutoPlayback.SERIES, on[0])
                    .apply();
                value[0].setText(on[0] ? "On" : "Off");
                statusColour(value[0], on[0]);
                button[0].setText(on[0] ? "Turn off" : "Turn on");
            }
        );
        LinearLayout card = (LinearLayout) body.getChildAt(body.getChildCount() - 1);
        button[0] = (Button) card.getChildAt(card.getChildCount() - 1);
    }

    private void settingsTab(LinearLayout body, String tab) {
        body.removeAllViews();
        if (tab.equals("Accounts")) {
            heading(body, "Your connections");
            accountCard(body, SERVER, "Live TV channels and the links for films and series");
            accountCard(body, "TMDB", "Movie and series discovery, details and artwork");
        } else if (tab.equals(SetupScreens.TAB)) {
            new SetupScreens(activity).fill(body);
        } else if (tab.equals("Appearance")) {
            heading(body, "Look and feel");
            toggle(
                body,
                "Featured row",
                "The big picture and row of posters at the top of Home",
                "featured",
                true
            );
            toggle(body, "24-hour clock", "Show the time as 21:30 instead of 9:30 PM", "clock24", true);
        } else if (tab.equals("Playback")) {
            heading(body, "Films and series");
            toggle(body, "Resume playback", "Continue from where you stopped", "resume", true);
            automaticPlay(body);
            String[] qualityNames = { "720p", "1080p", "4K" };
            int[] qualityValues = { 720, 1080, 2160 };
            TextView[] qualityLabel = new TextView[1];
            int preferred = activity.prefs.getInt(AutoPlayback.QUALITY, 1080);
            qualityLabel[0] = settingCard(
                body,
                "Automatic play quality",
                "Prefer this resolution or lower; try a higher one only if needed",
                preferred >= 2160 ? "4K" : preferred >= 1080 ? "1080p" : "720p",
                false,
                "Change",
                () -> {
                    int current = activity.prefs.getInt(AutoPlayback.QUALITY, 1080);
                    SidePanel.of(activity, "Automatic play quality")
                        .choices(qualityNames, current >= 2160 ? 2 : current >= 1080 ? 1 : 0, which -> {
                            activity.prefs.edit().putInt(AutoPlayback.QUALITY, qualityValues[which]).apply();
                            qualityLabel[0].setText(qualityNames[which]);
                        })
                        .show();
                }
            );
            heading(body, "Audio and subtitles");
            languagePreference(body, "Audio track", "audioLanguage", "eng,en", false);
            languagePreference(body, "Subtitles", "subtitleLanguage", "none", true);
            SubtitleSettings.cards(this, activity, body);
            heading(body, "Connections");
            toggle(
                body,
                "Allow http:// links",
                "For providers without https://. Applies to the whole app: accounts, channels and films",
                "http",
                false
            );
        } else {
            heading(body, "System");
            toggle(
                body,
                "Automatic updates",
                "Pop up when a new MovieHub version is published. " +
                    "When off, Home still shows an Update button",
                "autoUpdates",
                true
            );
            settingCard(
                body,
                "MovieHub",
                "Check now for a newer version of MovieHub",
                versionName(),
                false,
                "Check",
                () -> {
                    activity.updates.lastUpdateCheck = 0;
                    activity.updates.checkForUpdate(true);
                }
            );
            settingCard(
                body,
                HelpPage.TITLE,
                "Checks this box for problems you can fix yourself, each with its fix",
                null,
                false,
                "Check",
                activity.help::show
            );
            settingCard(
                body,
                "Android settings",
                android.os.Build.MANUFACTURER +
                    " " +
                    android.os.Build.MODEL +
                    " · Android " +
                    android.os.Build.VERSION.RELEASE,
                null,
                false,
                "Open",
                () -> {
                    try {
                        activity.startActivity(new Intent(Settings.ACTION_SETTINGS));
                    } catch (Exception e) {
                        activity.toast("Android Settings is unavailable");
                    }
                }
            );
            heading(body, "About");
            settingCard(
                body,
                SafetyNotice.TITLE,
                "Messages in a stream telling you to leave the app aren't from us",
                null,
                false,
                "Read",
                () -> SafetyNotice.show(activity)
            );
        }
        activity.settingsStyle(body);
    }
}
