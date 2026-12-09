package tw.skyhong.pocketlog;

import android.app.Instrumentation;
import android.os.Build;
import android.os.Bundle;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONObject;

/** Data setup only. Subsequent launches, input, screenshots and checks use agent-device. */
final class ParityFixtureSeeder {
    private final Instrumentation test;
    private final Bundle args;
    ParityFixtureSeeder(Instrumentation test, Bundle args) { this.test = test; this.args = args; }
    void run() throws Exception {
        var context = test.getTargetContext();
        if (!context.getPackageName().equals("tw.skyhong.pocketlog.sandbox") ||
                !(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone")))
            throw new IllegalStateException("Only the isolated synthetic emulator sandbox is supported");
        File input = new File(context.getExternalFilesDir(null), "parity-seed.json");
        var bytes = Files.readAllBytes(input.toPath());
        JSONObject seed;
        try { seed = new JSONObject(new String(bytes, StandardCharsets.UTF_8)); } finally { java.util.Arrays.fill(bytes, (byte)0); }
        if (!seed.getString("schema").equals("pocketlog-synthetic-parity-v1") ||
                !seed.getString("hash").matches("[a-f0-9]{64}")) throw new IllegalStateException("Synthetic manifest required");
        var store = new CredentialStore(context);
        var existing = store.load();
        var ownership = context.getSharedPreferences("synthetic-parity-test", 0);
        if (existing != null && !(existing.getEndpoint().equals("http://127.0.0.1:18790") && existing.getToken().equals("a".repeat(64))) &&
                !JournalQueue.Companion.destination(existing).equals(ownership.getString("destination", null)))
            throw new IllegalStateException("Refusing to replace a non-fixture sandbox connection");
        if (!new JournalQueue(context).pendingNames().isEmpty()) throw new IllegalStateException("Pending edits must be synced before provisioning another fixture source");
        var credentials = new Credentials(seed.getString("endpoint"), seed.getString("token"));
        if (!credentials.getEndpoint().matches("http://127\\.0\\.0\\.1:1879[24]"))
            throw new IllegalStateException("Only the two loopback synthetic APIs are supported");
        var files = new PrivateFiles(context);
        String destination = JournalQueue.Companion.destination(credentials);
        var cache = new JournalSnapshotCache(files, destination);
        long now = System.currentTimeMillis();
        var reads = seed.getJSONArray("reads");
        if (reads.length() > 20) throw new IllegalStateException("Fixture must fit the existing cache quota");
        for (int i = 0; i < reads.length(); i++) {
            var read = reads.getJSONObject(i);
            String path = read.getString("path");
            if (!path.equals("/v1/workspace") && !path.matches("/v1/(timeline|overview)\\?from_ms=[0-9]+&to_ms=[0-9]+"))
                throw new IllegalStateException("Unexpected fixture snapshot");
            var data = read.getJSONObject("data");
            var cards = data.optJSONArray("cards");
            if (cards != null) for (int j = 0; j < cards.length(); j++) {
                var card = cards.getJSONObject(j);
                if (!card.getString("app").equals("org.example.notes") ||
                        !card.getString("id").matches("(d-?[0-9]+-c[0-9]+|boundary-0400)"))
                    throw new IllegalStateException("Non-synthetic card rejected");
            }
            var scope = TimelineCacheScope.Companion.forPath(path, java.time.ZoneId.systemDefault(), now);
            byte[] clear = cache.envelope(data, scope, now).toString().getBytes(StandardCharsets.UTF_8);
            try { files.write(cache.name(scope), clear); } finally { java.util.Arrays.fill(clear, (byte)0); }
        }
        var frames = seed.getJSONArray("frames");
        if (frames.length() != 12) throw new IllegalStateException("Twelve synthetic frames required");
        var replay = new LocalReplay(files);
        for (int i = 0; i < frames.length(); i++) {
            var frame = frames.getJSONObject(i);
            if (!frame.getString("app").equals("org.example.notes")) throw new IllegalStateException("Non-synthetic media rejected");
            long at = frame.getLong("at_ms");
            replay.save("q_" + at + "_synthetic_" + at + "_ctx", new JSONObject().put("destination", destination)
                .put("body", new JSONObject(frame.toString()).put("image_consent", true)));
        }
        var settings = new RecordingSettings(context);
        if (settings.getHasUsageGrant() || settings.getHasContextGrant()) throw new IllegalStateException("Capture must remain off for fixture provisioning");
        // Explicit synthetic media consent only; this does not enable any collection permission.
        settings.setLocalReplay(true);
        store.save(credentials);
        if (!ownership.edit().putString("destination", destination).putString("hash", seed.getString("hash")).commit())
            throw new IllegalStateException("Fixture ownership marker unavailable");
        if (!input.delete()) throw new IllegalStateException("Could not remove private provisioning input");
    }
}
