package tw.skyhong.pocketlog;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.ZoneId;

/** Explicit synthetic-only emulator view snapshots; never uses a server or stored credentials. */
public final class UiSnapshotInstrumentation extends Instrumentation {
    private Bundle args;
    private Activity activity;
    private File folder;
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); args = arguments; start(); }
    private void seedLocalReplay() throws Exception {
        var context = getTargetContext();
        var files = new PrivateFiles(context);
        if ("yes".equals(args.getString("localReplayOutage"))) {
            var store = new CredentialStore(context);
            var token = new java.security.SecureRandom().generateSeed(32);
            var unreachable = new Credentials("https://127.0.0.1:1", RecordingRules.INSTANCE.digest(android.util.Base64.encodeToString(token, android.util.Base64.NO_WRAP)));
            var entries = new JournalQueue(context).entries(unreachable, 4, true, null);
            if (store.load() != null || entries.size() != 3
                    || entries.stream().anyMatch(e -> !e.getData().optJSONObject("body").optString("id").matches("synthetic-[012]")))
                throw new IllegalStateException("Outage fixture requires the three unpaired synthetic observations");
            store.save(unreachable);
            return;
        }
        if (new CredentialStore(context).load() != null || !files.names("q_").isEmpty()
                || !files.names("preview_").isEmpty() || !files.names("local_timeline_").isEmpty())
            throw new IllegalStateException("Fixture requires an empty, unpaired emulator installation");
        long now = System.currentTimeMillis();
        for (int i = 0; i < 3; i++) {
            Bitmap bitmap = Bitmap.createBitmap(400, 640, Bitmap.Config.ARGB_8888);
            var canvas = new Canvas(bitmap);
            var paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            canvas.drawColor(0xfff6f4ea);
            paint.setColor(0xff31584b);
            canvas.drawRect(0, 0, 400, 140, paint);
            paint.setTextSize(32);
            paint.setColor(0xffffffff);
            canvas.drawText("Field notes", 26, 80, paint);
            paint.setColor(0xff31443a);
            canvas.drawText(new String[]{"Garden map", "Seed inventory", "Watering plan"}[i], 26, 210, paint);
            paint.setColor(0xffc9d7c1);
            for (int row = 0; row <= i; row++) canvas.drawRoundRect(26, 260 + row * 85, 370, 320 + row * 85, 8, 8, paint);
            long at = now - (3 - i) * 10_000;
            var body = new JSONObject().put("app", "org.example.notes").put("at_ms", at)
                    .put("id", "synthetic-" + i).put("text", "測試筆記").put("image_consent", true)
                    .put("screenshot", ContextImage.INSTANCE.encode(bitmap));
            bitmap.recycle();
            new JournalQueue(context).enqueue(null, "/v1/observations", body, at, false);
            new LocalTimeline(context).recordObservation(body);
        }
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if (args != null && ("yes".equals(args.getString("galleryPinch")) || "yes".equals(args.getString("galleryTalkBack")))) {
                result.putString("stream", new GalleryInteractionCheck(this).run("yes".equals(args.getString("galleryTalkBack")), "yes".equals(args.getString("dayReplay")), "yes".equals(args.getString("delayedReplay")), args.getString("replayDate")) + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if (args != null && "yes".equals(args.getString("replaySeed"))) {
                result.putString("stream", new ReplayFileSeeder(this, "yes".equals(args.getString("pending"))).run() + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if (args == null || !"yes".equals(args.getString("synthetic"))) throw new IllegalStateException("Explicit synthetic=yes required");
            if (args.containsKey("replayStartup")) {
                result.putString("stream", new GalleryInteractionCheck(this).startup(args.getString("replayStartup")) + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if ("yes".equals(args.getString("denseReplay"))) {
                result.putString("stream", new GalleryInteractionCheck(this).denseReplay(
                    "yes".equals(args.getString("legacy")), "yes".equals(args.getString("progressiveFirst")),
                    "yes".equals(args.getString("sparse")), "yes".equals(args.getString("tail")),
                    "yes".equals(args.getString("middle")), "yes".equals(args.getString("varied"))) + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if ("yes".equals(args.getString("periodFixture"))) {
                result.putString("stream", new ReplayPeriodFixture(this).run("yes".equals(args.getString("spoken"))) + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if ("yes".equals(args.getString("keyboardTraversal"))) {
                result.putString("stream", new KeyboardTraversalCheck(this, args.getString("replayLabel", "播放 11:24 至 11:36 的回放")).run() + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if ("yes".equals(args.getString("paritySeed"))) {
                new ParityFixtureSeeder(this, args).run();
                result.putString("stream", "Synthetic destination-scoped snapshots and offline media provisioned; no UI operations or capture grants.\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if ("yes".equals(args.getString("localReplayFixture"))) {
                seedLocalReplay();
                result.putString("stream", "Three synthetic offline frames ready.\n");
                finish(Activity.RESULT_OK,result); return;
            }
            if ("yes".equals(args.getString("rejectedConnection"))) {
                new RejectedConnectionChecks(this,args).run();
                result.putString("stream", "yes".equals(args.getString("expectLegacy")) ? "Legacy exact post401 fixture shows generic capture-off and offers re-enable; support retains reason.\n" : "Synthetic credential-bound known rejection, consent stop, retained journal/cache and actionable secure recovery checks passed.\n");
                finish(Activity.RESULT_OK,result); return;
            }
            if ("yes".equals(args.getString("classificationFocus"))) {
                new ClassificationFocusChecks(this,args).run();
                result.putString("stream", "yes".equals(args.getString("expectLegacy")) ? "Legacy native classification action scroll reset reproduced.\n" : "Synthetic native classification action focus, visible continuation, draft preservation and rule order passed.\n");
                finish(Activity.RESULT_OK,result); return;
            }
            if ("yes".equals(args.getString("exportLifecycle"))) {
                new ExportLifecycleChecks(this,args).run();
                result.putString("stream", "yes".equals(args.getString("expectLegacy")) ? "Legacy pending export loss on Activity recreation reproduced.\n" : "Synthetic export recreation, exact Unicode write, cancel/reset/missing-state and buffer disposal passed.\n");
                finish(Activity.RESULT_OK,result); return;
            }
            if ("yes".equals(args.getString("replayOwnership"))) {
                new ReplayOwnershipChecks(this,args).run();
                result.putString("stream", "Synthetic replay secure dialog, dismissal/recreation and undelivered-bitmap disposal passed.\n");
                finish(Activity.RESULT_OK,result); return;
            }
            if ("yes".equals(args.getString("ruleAppPicker"))) {
                new RuleAppPickerChecks(this,args).run();
                result.putString("stream", "Synthetic secure single rule app picker search/select/cancel/manual/draft/stale checks passed; settings and consent unchanged.\n");
                finish(Activity.RESULT_OK,result); return;
            }
            if ("yes".equals(args.getString("appPicker"))) {
                new AppPickerChecks(this,args).run();
                result.putString("stream", "Synthetic secure native app picker search/select/cancel checks passed; settings and consent unchanged.\n");
                finish(Activity.RESULT_OK,result); return;
            }
            if ("yes".equals(args.getString("capture"))) {
                new CapturePipelineChecks(this,args).run();
                result.putString("stream", "Synthetic real-window capture, input exclusion, encrypted queue and journal-device API upload passed.\n");
                finish(Activity.RESULT_OK,result); return;
            }
            if (new CredentialStore(getTargetContext()).load() != null) throw new IllegalStateException("Refusing snapshots on a connected installation");
            folder = new File(getTargetContext().getExternalFilesDir(null), "ux-snapshots");
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IllegalStateException("Snapshot directory unavailable");
            activity = startActivitySync(new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            // Let the initial Keystore read deliver its result, without network or stored credentials.
            Thread.sleep(400); waitForIdleSync();
            capture("first-run");
            if ("yes".equals(args.getString("setupHelp"))) {
                runOnMainSync(() -> {
                    var found = new java.util.ArrayList<View>();
                    activity.getWindow().getDecorView().findViewsWithText(found, "不知道網址或金鑰在哪裡", View.FIND_VIEWS_WITH_TEXT);
                    if (found.isEmpty() || !found.get(0).performClick()) throw new IllegalStateException("Setup help unavailable");
                });
                settle();
                runOnMainSync(() -> {
                    var found = new java.util.ArrayList<View>();
                    activity.getWindow().getDecorView().findViewsWithText(found, "設定 → 連線與裝置 → 管理裝置金鑰", View.FIND_VIEWS_WITH_TEXT);
                    if (found.isEmpty()) throw new IllegalStateException("Current website key path missing");
                    View target = found.get(0);
                    target.requestRectangleOnScreen(new android.graphics.Rect(0, 0, target.getWidth(), target.getHeight()), true);
                });
                settle(); capture("first-run-help");
                result.putString("stream", "Synthetic expanded setup help captured with current web device-key path.\n");
                finish(Activity.RESULT_OK, result); return;
            }
            runOnMainSync(() -> { try { invoke("settings"); } catch (Exception e) { throw new RuntimeException(e); } });
            settle(); capture("settings");
            runOnMainSync(() -> { try { renderFixture(); } catch (Exception e) { throw new RuntimeException(e); } });
            settle(); capture("timeline");
            runOnMainSync(() -> { try { renderReviewFixture(); } catch (Exception e) { throw new RuntimeException(e); } });
            settle(); capture("review");
            result.putString("stream", "Synthetic emulator view snapshots of the three tabs saved.\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "Snapshot failure: " + error.getClass().getSimpleName() + ((args.containsKey("replayStartup") || "yes".equals(args.getString("denseReplay")) || "yes".equals(args.getString("periodFixture")) || "yes".equals(args.getString("galleryPinch")) || "yes".equals(args.getString("galleryTalkBack")) || "yes".equals(args.getString("rejectedConnection")) || "yes".equals(args.getString("ruleAppPicker")) || "yes".equals(args.getString("classificationFocus")) || "yes".equals(args.getString("capture")) || "yes".equals(args.getString("appPicker")) || "yes".equals(args.getString("replayOwnership")) || "yes".equals(args.getString("exportLifecycle")) || "yes".equals(args.getString("keyboardTraversal")) || "yes".equals(args.getString("replaySeed"))) ? " " + error.getMessage() + (error.getCause() != null ? " cause: " + error.getCause() : "") : "") + "\n");
            finish(Activity.RESULT_CANCELED, result);
        } finally { if (activity != null) runOnMainSync(() -> activity.finish()); }
    }
    private Field field(String name) throws Exception { Field f = MainActivity.class.getDeclaredField(name); f.setAccessible(true); return f; }
    private void invoke(String name) throws Exception { Method m = MainActivity.class.getDeclaredMethod(name); m.setAccessible(true); m.invoke(activity); }
    private void settle() throws Exception { waitForIdleSync(); Thread.sleep(250); waitForIdleSync(); }
    private void renderFixture() throws Exception {
        LocalDate day = TimelineMath.INSTANCE.journalDay(java.time.ZonedDateTime.now()).minusDays(1);
        field("day").set(activity, day);
        invoke("home");
        // Reject the intentionally unconnected async read; use the actual production render callback.
        Field generation = field("generation"); generation.setInt(activity, generation.getInt(activity) + 1);
        LinearLayout page = (LinearLayout) field("page").get(activity);
        LinearLayout slot = (LinearLayout) page.getChildAt(2); slot.removeAllViews();
        long start = day.atTime(8, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        JSONArray cards = new JSONArray();
        String[] titles = {"整理專案與今天的計畫", "研究資料與閱讀筆記：較長的繁體中文活動標題", "午間散步與休息"};
        String[] categories = {"work", "learning", "rest"};
        long[] offsets = {0, 15 * 60000L, 90 * 60000L};
        long[] durations = {55 * 60000L, 45 * 60000L, 30 * 60000L};
        for (int i = 0; i < titles.length; i++) cards.put(new JSONObject().put("id", "synthetic-" + i).put("start_ms", start + offsets[i]).put("end_ms", start + offsets[i] + durations[i]).put("title", titles[i]).put("category", categories[i]).put("source", i == 0 ? "ai" : "app_only").put("summary", "僅用於介面驗證的合成資料。").put("pending_context", i == 1).put("protected_screen", i == 2));
        JSONObject fixture = new JSONObject().put("cards", cards).put("checkins", new JSONArray()).put("reflections", new JSONArray());
        Method render = MainActivity.class.getDeclaredMethod("renderTimeline", LinearLayout.class, JSONObject.class); render.setAccessible(true); render.invoke(activity, slot, fixture);
    }
    /** 回顧 rendered from synthetic overview data through the production render path; no server. */
    private void renderReviewFixture() throws Exception {
        invoke("review");
        Field generation = field("generation"); generation.setInt(activity, generation.getInt(activity) + 1);
        LinearLayout page = (LinearLayout) field("page").get(activity);
        LinearLayout slot = (LinearLayout) page.getChildAt(3); slot.removeAllViews();
        JSONObject overview = new JSONObject()
            .put("categories", new JSONArray().put(new JSONObject().put("category", "work").put("duration_ms", 3 * 3600000L)).put(new JSONObject().put("category", "learning").put("duration_ms", 5400000L)).put(new JSONObject().put("category", "rest").put("duration_ms", 1800000L)))
            .put("apps", new JSONArray().put(new JSONObject().put("app", "org.example.reader").put("duration_ms", 5400000L)).put(new JSONObject().put("app", "org.example.notes").put("duration_ms", 3600000L)))
            .put("title_keywords", new JSONArray().put(new JSONArray().put("Kotlin").put(4)).put(new JSONArray().put("專案計畫").put(3)));
        JSONObject ai = new JSONObject().put("available", true).put("enabled", true).put("endpoint", "https://ai.example/v1/chat/completions").put("model", "synthetic").put("provider_id", "0".repeat(64)).put("auto_summarize", true);
        JSONObject briefs = new JSONObject().put("briefs", new JSONArray().put(new JSONObject().put("id", "synthetic").put("kind", "daily").put("text", "合成回顧：上午整理專案，下午閱讀資料。")));
        Class<?> data = Class.forName("tw.skyhong.pocketlog.MainActivity$ReviewData");
        var constructor = data.getDeclaredConstructor(JSONObject.class, JSONObject.class, JSONObject.class, java.util.List.class, JSONObject.class); constructor.setAccessible(true);
        Object fixture = constructor.newInstance(overview, ai, briefs, null, null);
        Method render = MainActivity.class.getDeclaredMethod("renderReview", LinearLayout.class, data, boolean.class, long.class, long.class, String.class); render.setAccessible(true);
        render.invoke(activity, slot, fixture, false, 0L, 1L, "d:synthetic");
    }
    private void capture(String name) throws Exception {
        String variant = args.getString("variant", "phone");
        if (!variant.matches("[a-z0-9-]{1,40}")) throw new IllegalArgumentException("Bad variant");
        final Throwable[] failure = new Throwable[1];
        runOnMainSync(() -> {
            Bitmap bitmap = null;
            try {
                View view = activity.getWindow().getDecorView();
                bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
                view.draw(new Canvas(bitmap));
                try (FileOutputStream out = new FileOutputStream(new File(folder, variant + "-" + name + ".png"))) {
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IllegalStateException("PNG failed");
                }
            } catch (Throwable e) { failure[0] = e; } finally { if (bitmap != null) bitmap.recycle(); }
        });
        if (failure[0] != null) throw new RuntimeException(failure[0]);
    }
}
