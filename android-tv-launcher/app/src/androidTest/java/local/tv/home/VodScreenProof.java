package local.tv.home;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;
import java.io.File;
import java.io.FileOutputStream;
import java.util.UUID;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Collects actual Android display frames while the pinned VOD player is advancing. */
final class VodScreenProof {

    static JSONObject capture(
        Instrumentation instrumentation,
        Context context,
        long[] sample,
        Consumer<long[]> snapshot
    ) throws Exception {
        String id = UUID.randomUUID().toString();
        JSONArray captured = new JSONArray();
        long started = SystemClock.elapsedRealtime();
        long previousTime = sample[1];
        long previousFrames = sample[2];
        long initialTime = previousTime;
        boolean advancing = true;
        boolean complete = true;

        for (int second = 1; second <= 30; second++) {
            SystemClock.sleep(Math.max(0, started + second * 1000L - SystemClock.elapsedRealtime()));
            snapshot.accept(sample);
            if (sample[1] <= previousTime || sample[2] <= previousFrames) advancing = false;
            previousTime = sample[1];
            previousFrames = sample[2];
            if (second % 10 != 0) continue;

            Bitmap screen = instrumentation.getUiAutomation().takeScreenshot();
            if (screen == null) {
                complete = false;
                continue;
            }
            Bitmap resized = Bitmap.createScaledBitmap(
                screen,
                640,
                (640 * screen.getHeight()) / screen.getWidth(),
                true
            );
            String name = "audit-" + id + "-" + second + ".jpg";
            try (FileOutputStream output = new FileOutputStream(new File(context.getFilesDir(), name))) {
                if (resized.compress(Bitmap.CompressFormat.JPEG, 88, output)) captured.put(name);
                else complete = false;
            } finally {
                if (resized != screen) resized.recycle();
                screen.recycle();
            }
        }

        return new JSONObject()
            .put("files", captured)
            .put("captureComplete", complete)
            .put("advancedMs", previousTime - initialTime)
            .put("continuous", advancing && previousTime - initialTime >= 27000);
    }

    private VodScreenProof() {}
}
