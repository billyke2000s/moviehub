package local.tv.home;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Where the box's MovieHub server is (Settings → Setup → MovieHub server): its address in plain
 * preferences, the box token encrypted with {@link Secrets}.
 */
final class ServerSetup {

    static final String PREFS = "server";
    static final String ADDRESS = "address";
    static final String TOKEN = "serverToken";

    private ServerSetup() {}

    static String address(Context context) {
        return prefs(context).getString(ADDRESS, "");
    }

    static boolean configured(Context context) {
        return !address(context).isEmpty() && new Secrets(context).has(TOKEN);
    }

    /** Checks the address and saves both values; throws with a plain message when the address is wrong. */
    static void save(Context context, String address, String token) throws Exception {
        String clean = ServerClient.normalise(address);
        if (token == null || token.trim().isEmpty()) throw new ServerClient.Offline("Type the box token");
        new Secrets(context).put(TOKEN, token.trim());
        if (!prefs(context).edit().putString(ADDRESS, clean).commit()) throw new Exception(
            "The server address could not be saved"
        );
    }

    static void clear(Context context) {
        new Secrets(context).remove(TOKEN);
        prefs(context).edit().remove(ADDRESS).apply();
    }

    /** A client for the saved server; {@link ServerClient.Offline} when none is set up. */
    static ServerClient client(Context context) throws Exception {
        String address = address(context);
        if (address.isEmpty()) throw new ServerClient.Offline("No MovieHub server is set up");
        return new ServerClient(address, new Secrets(context).get(TOKEN));
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
