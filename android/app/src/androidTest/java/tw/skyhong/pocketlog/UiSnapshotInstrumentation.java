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

/** Synthetic emulator checks. Connected fixtures use disposable credentials on isolated builds. */
public final class UiSnapshotInstrumentation extends Instrumentation {
    private Bundle args;
    private Activity activity;
    private File folder;
    private boolean retryOnce;
    private int retryCount;
    private int searchOriginY;
    private final StringBuilder checks = new StringBuilder();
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
            if (args.containsKey("syncFaultPort")) {
                result.putString("stream", new SyncFaultCheck(getTargetContext()).run(Integer.parseInt(args.getString("syncFaultPort"))) + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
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
            if ("yes".equals(args.getString("appListSave"))) {
                checkAppListSave();
                result.putString("stream", "Synthetic direct and confirmed app-list saves locked until completion.\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if ("yes".equals(args.getString("keyboardEditor"))) {
                if (!getTargetContext().getPackageName().endsWith(".climb") ||
                        !java.util.Set.of("ranchu", "goldfish").contains(android.os.Build.HARDWARE))
                    throw new IllegalStateException("Editor test requires an isolated emulator");
                runOnMainSync(() -> { try { renderFixture(24); } catch (Exception e) { throw new RuntimeException(e); } });
                settle();
                checkLongDetail();
                result.putString("stream", "Synthetic keyboard editor passed.\n" + checks);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if ("yes".equals(args.getString("connectedJournal"))) {
                result.putString("stream", new ConnectedJournalCheck(this, activity).run());
                finish(Activity.RESULT_OK, result);
                return;
            }
            if ("yes".equals(args.getString("incompleteWeek"))) {
                runOnMainSync(() -> {
                    try {
                        LocalDate first = TimelineMath.INSTANCE.weekStart((LocalDate) field("day").get(activity)).minusWeeks(1);
                        field("day").set(activity, first);
                        renderReviewFixture(true);
                        View root = activity.getWindow().getDecorView();
                        String[] statuses = {"暫時讀不到", "部分載入", "沒有收到記錄", "已記錄"};
                        for (int i = 0; i < statuses.length; i++) {
                            View row = root.findViewWithTag("card:week:" + first.plusDays(i));
                            if (!row.isFocusable() || !row.getContentDescription().toString().contains(statuses[i]))
                                throw new IllegalStateException("Incorrect weekly status " + i);
                        }
                        var labels = new java.util.ArrayList<View>();
                        root.findViewsWithText(labels, "依 4 天計算", View.FIND_VIEWS_WITH_TEXT);
                        if (labels.isEmpty()) throw new IllegalStateException("Incorrect weekly denominator");
                        for (int flag : new int[]{View.FIND_VIEWS_WITH_TEXT, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION}) {
                            var tracks = new java.util.ArrayList<View>();
                            root.findViewsWithText(tracks, "週二\n部分載入", flag);
                            if (tracks.isEmpty()) throw new IllegalStateException("Missing partial hour label");
                        }
                    } catch (Exception e) { throw new RuntimeException(e); }
                });
                settle(); capture("incomplete-week");
                onMain(() -> {
                    var tracks = new java.util.ArrayList<View>();
                    activity.getWindow().getDecorView().findViewsWithText(tracks, "部分活動未載入", View.FIND_VIEWS_WITH_TEXT);
                    tracks.get(0).requestRectangleOnScreen(new android.graphics.Rect(0, 0, 1, tracks.get(0).getHeight()), true);
                });
                settle(); capture("incomplete-hours");
                result.putString("stream", "Unknown, partial and empty days are accessible and excluded from the four-day average.\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if ("yes".equals(args.getString("savedSearch"))) {
                runOnMainSync(() -> { try { invoke("openSearch"); } catch (Exception e) { throw new RuntimeException(e); } });
                settle();
                String report = new SavedSearchCheck(this, activity).run();
                settle(); capture("saved-search");
                runOnMainSync(() -> {
                    for (String key : new String[]{"search-interval", "search-category"}) {
                        View v = activity.getWindow().getDecorView().findViewWithTag(key);
                        var bounds = new android.graphics.Rect();
                        if (v == null || !v.getGlobalVisibleRect(bounds) || bounds.height() < v.getHeight() - 1)
                            throw new IllegalStateException("Saved search clipped " + key);
                    }
                });
                report += "Saved search first interval and category visible.\n";
                result.putString("stream", report);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if ("yes".equals(args.getString("expiredSearch"))) {
                checkExpiredSearch();
                result.putString("stream", "Expired search restarted with the same filters and bounds, without the old cursor.\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if ("yes".equals(args.getString("classificationConflict"))) {
                String failed = checkClassificationConflicts();
                if (!failed.isEmpty()) throw new IllegalStateException(failed);
                result.putString("stream", "Own saved copy recognised, real conflicts still ask, failed reads retry, and nothing typed during a save is lost.\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if ("yes".equals(args.getString("classificationDraft"))) {
                checkClassificationDraft();
                result.putString("stream", "Unsaved categories survived rotation, dark mode and preview, and a discarded draft stayed gone.\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if ("yes".equals(args.getString("surfaces"))) {
                if (!getTargetContext().getPackageName().endsWith(".sandbox.startup") ||
                        !java.util.Set.of("ranchu", "goldfish").contains(android.os.Build.HARDWARE))
                    throw new IllegalStateException("Isolated emulator required");
                captureSurfaces();
                result.putString("stream", "Synthetic screens rendered. No grants requested.\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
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
            runOnMainSync(() -> { try { renderFixture(3); } catch (Exception e) { throw new RuntimeException(e); } });
            settle(); capture("timeline");
            runOnMainSync(() -> {
                var controls = new java.util.ArrayList<View>();
                activity.getWindow().getDecorView().findViewsWithText(controls, "展開分類明細", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                if (controls.isEmpty() || !controls.get(0).performClick()) throw new IllegalStateException("Missing breakdown");
            });
            settle(); capture("expanded");
            runOnMainSync(() -> { try { renderFixture(0); } catch (Exception e) { throw new RuntimeException(e); } });
            settle(); capture("empty");
            if ("yes".equals(args.getString("navigation"))) checkEmptyExits();
            runOnMainSync(() -> { try { renderFixture(24); renderTransient(true); } catch (Exception e) { throw new RuntimeException(e); } });
            settle(); capture("loading");
            int placeholderTop = windowTop("timeline-placeholder");
            if ("yes".equals(args.getString("navigation"))) {
                retryOnce = true;
                LinearLayout page = (LinearLayout) field("page").get(activity);
                if (page.getChildAt(0).getAccessibilityLiveRegion() != View.ACCESSIBILITY_LIVE_REGION_POLITE)
                    throw new IllegalStateException("Missing loading announcement");
                Thread.sleep(3600);
                settle();
                runOnMainSync(() -> {
                    var notice = new java.util.ArrayList<View>();
                    page.getChildAt(0).findViewsWithText(notice, "可切換日期", View.FIND_VIEWS_WITH_TEXT);
                    if (notice.size() != 1 || !notice.get(0).isShown()
                            || page.getChildAt(page.getChildCount() - 1).hasFocusable())
                        throw new IllegalStateException("Slow loading state");
                    var dates = new java.util.ArrayList<View>();
                    activity.getWindow().getDecorView().findViewsWithText(dates, "選擇日期", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                    if (dates.stream().noneMatch(v -> v.isShown() && v.isEnabled() && v.isClickable()))
                        throw new IllegalStateException("Cannot choose date during loading");
                    checks.append("Slow load: single polite date prompt, date picker enabled, no focusable placeholders.\n");
                });
            }
            runOnMainSync(() -> { try { renderTransient(false); } catch (Exception e) { throw new RuntimeException(e); } });
            settle(); capture("error");
            runOnMainSync(() -> {
                var controls = new java.util.ArrayList<View>();
                activity.getWindow().getDecorView().findViewsWithText(controls, "重試", View.FIND_VIEWS_WITH_TEXT);
                if (controls.isEmpty() || !controls.get(0).requestFocusFromTouch()) throw new IllegalStateException("Retry focus unavailable");
            });
            runOnMainSync(() -> {
                View retry = activity.getWindow().getDecorView().findFocus();
                inspectAction(retry, "retry");
                if (retry == null || !retry.performClick()) throw new IllegalStateException("Cannot retry");
            });
            if ("yes".equals(args.getString("navigation"))) {
                settle(); capture("retry");
                runOnMainSync(() -> {
                    var root = activity.getWindow().getDecorView();
                    if (!root.findFocus().getContentDescription().toString().contains("重試載入")
                            || !root.findViewWithTag("connection-help").performClick()) throw new IllegalStateException("No retry help");
                });
                settle(); capture("connection");
                runOnMainSync(() -> {
                    View back = activity.getWindow().getDecorView().findViewWithTag("connection-help");
                    var retries = new java.util.ArrayList<View>();
                    activity.getWindow().getDecorView().findViewsWithText(retries, "重試", View.FIND_VIEWS_WITH_TEXT);
                    if (retries.stream().filter(v -> v.isClickable() && v.isShown()).count() != 1)
                        throw new IllegalStateException("Expected one visible retry while help is expanded");
                    if (!back.isShown() || !back.performClick()) throw new IllegalStateException("Retry help unavailable");
                    checks.append("Connection steps opened and closed, retry date label present.\n");
                });
                settle();
                runOnMainSync(() -> {
                    var controls = new java.util.ArrayList<View>();
                    activity.getWindow().getDecorView().findViewsWithText(controls, "重試", View.FIND_VIEWS_WITH_TEXT);
                    controls.removeIf(v -> !v.isClickable());
                    var messages = new java.util.ArrayList<View>();
                    activity.getWindow().getDecorView().findViewsWithText(messages, "重試後仍無法載入", View.FIND_VIEWS_WITH_TEXT);
                    if (messages.isEmpty()) throw new IllegalStateException("No repeated failure message");
                    if (controls.isEmpty() || !controls.get(0).isFocused())
                        throw new IllegalStateException("Retry focus after repeat failure");
                    var root = activity.getWindow().getDecorView();
                    root.findViewWithTag("connection-help").performClick();
                    root.findViewWithTag("retry-after-help").requestFocusFromTouch();
                });
                settle();
                runOnMainSync(() -> {
                    View last = activity.getWindow().getDecorView().findViewWithTag("retry-after-help");
                    if (!last.isFocused() || !last.performClick() || retryCount != 2)
                        throw new IllegalStateException("Retry at end of help");
                    checks.append("Header and end of connection help each invoked retry once.\n");
                });
            }
            runOnMainSync(() -> {
                try { ((ScrollView) field("scroll").get(activity)).scrollTo(0, 0); }
                catch (Exception e) { throw new RuntimeException(e); }
            });
            settle(); capture("dense");
            int loadedTop = windowTop("card:synthetic-0");
            float density = activity.getResources().getDisplayMetrics().density;
            checks.append("First placeholder and same-day first card after retry (dp): ")
                    .append(Math.round(placeholderTop / density)).append(" -> ").append(Math.round(loadedTop / density)).append('\n');
            runOnMainSync(() -> {
                View first = activity.getWindow().getDecorView().findViewWithTag("card:synthetic-0");
                if (first == null || !first.isFocusable() || first.getContentDescription() == null)
                    throw new IllegalStateException("Missing accessible activity after retry");
                String spoken = first.getContentDescription().toString();
                var labels = new java.util.ArrayList<View>();
                first.findViewsWithText(labels, "混合 2 類", View.FIND_VIEWS_WITH_TEXT);
                if (!spoken.contains("混合 2 類") || !spoken.contains("工作") || !spoken.contains("學習")
                        || labels.stream().noneMatch(View::isShown))
                    throw new IllegalStateException("Merged activity must identify both categories visually and in speech");
            });
            if ("yes".equals(args.getString("inlineFrames"))) {
                runOnMainSync(() -> {
                    var jump = new java.util.ArrayList<View>();
                    activity.getWindow().getDecorView().findViewsWithText(jump, "跳至第一張", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                    if (jump.isEmpty() || !jump.get(0).performClick()) throw new IllegalStateException("Jump unavailable");
                });
                checkFocus("card:synthetic-0", "jump");
                checkInlineFrames();
                checkLongDetail();
            }
            searchOriginY = ((ScrollView) field("scroll").get(activity)).getScrollY();
            runOnMainSync(() -> { try { invoke("openSearch"); } catch (Exception e) { throw new RuntimeException(e); } });
            settle(); capture("search");
            if ("yes".equals(args.getString("navigation"))) checkSearchReturn();
            // View snapshots omit the system keyboard. Restore the full viewport before rendering review.
            runOnMainSync(() -> activity.getWindow().getInsetsController().hide(android.view.WindowInsets.Type.ime()));
            settle();
            runOnMainSync(() -> { try { renderReviewFixture(false); } catch (Exception e) { throw new RuntimeException(e); } });
            settle(); capture("review");
            runOnMainSync(() -> { try { renderReviewFixture(true); } catch (Exception e) { throw new RuntimeException(e); } });
            settle(); capture("week");
            if ("yes".equals(args.getString("navigation"))) checkWeekReturn();
            result.putString("stream", "Synthetic emulator view snapshots of the three tabs saved.\n" + checks);
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "Snapshot failure: " + error.getClass().getSimpleName() + (("yes".equals(args.getString("appListSave")) || "yes".equals(args.getString("navigation")) || "yes".equals(args.getString("classificationDraft")) || "yes".equals(args.getString("classificationConflict")) || args.containsKey("replayStartup") || "yes".equals(args.getString("denseReplay")) || "yes".equals(args.getString("periodFixture")) || "yes".equals(args.getString("galleryPinch")) || "yes".equals(args.getString("galleryTalkBack")) || "yes".equals(args.getString("rejectedConnection")) || "yes".equals(args.getString("ruleAppPicker")) || "yes".equals(args.getString("classificationFocus")) || "yes".equals(args.getString("capture")) || "yes".equals(args.getString("appPicker")) || "yes".equals(args.getString("replayOwnership")) || "yes".equals(args.getString("exportLifecycle")) || "yes".equals(args.getString("keyboardTraversal")) || "yes".equals(args.getString("replaySeed"))) ? " " + error.getMessage() + (error.getCause() != null ? " cause: " + error.getCause() : "") : "") + "\n");
            finish(Activity.RESULT_CANCELED, result);
        } finally { if (activity != null) runOnMainSync(() -> activity.finish()); }
    }
    private Field field(String name) throws Exception { Field f = MainActivity.class.getDeclaredField(name); f.setAccessible(true); return f; }
    private void invoke(String name) throws Exception { Method m = MainActivity.class.getDeclaredMethod(name); m.setAccessible(true); m.invoke(activity); }
    private void settle() throws Exception { waitForIdleSync(); Thread.sleep(250); waitForIdleSync(); }
    /** Drive production loading/error views and the retry button without a real network request. */
    private void renderTransient(boolean loading) throws Exception {
        LinearLayout page = (LinearLayout) field("page").get(activity);
        LinearLayout banner = (LinearLayout) page.getChildAt(0);
        LinearLayout slot = (LinearLayout) page.getChildAt(page.getChildCount() - 1);
        slot.removeAllViews();
        LocalDate date = (LocalDate) field("day").get(activity);
        kotlin.jvm.functions.Function0<kotlin.Unit> retry = () -> {
            try {
                retryCount++;
                if (retryOnce) {
                    retryOnce = false;
                    renderTransient(false);
                } else {
                    renderFixture(24);
                    if (!date.equals(field("day").get(activity))) throw new IllegalStateException("Retry changed date");
                }
            } catch (Exception e) { throw new RuntimeException(e); }
            return kotlin.Unit.INSTANCE;
        };
        Method status = MainActivity.class.getDeclaredMethod("statusBanner", LinearLayout.class,
                TimelineReading.BannerState.class, kotlin.jvm.functions.Function0.class);
        status.setAccessible(true);
        status.invoke(activity, banner, loading ? new TimelineReading.BannerState(TimelineReading.Banner.LOADING,
                "正在載入 " + TimelineReading.INSTANCE.unbreakable(date.getMonthValue() + "/" + date.getDayOfMonth()) + "…", null, null) : null, retry);
        if (loading) {
            Method render = MainActivity.class.getDeclaredMethod("skeletons", LinearLayout.class);
            render.setAccessible(true);
            render.invoke(activity, slot);
        } else {
            Method render = MainActivity.class.getDeclaredMethod("errorPage", LinearLayout.class, LocalDate.class,
                    String.class, kotlin.jvm.functions.Function0.class);
            render.setAccessible(true);
            render.invoke(activity, slot, date, "伺服器沒有回應", retry);
        }
    }
    private int windowTop(String tag) {
        int[] point = new int[2];
        runOnMainSync(() -> activity.getWindow().getDecorView().findViewWithTag(tag).getLocationInWindow(point));
        return point[1];
    }
    private void checkFocus(String tag, String name) throws Exception {
        awaitFocus(tag, name);
        capture(name);
    }
    private void awaitFocus(String tag, String name) throws Exception {
        // Focus restoration follows a layout pass and can span multiple frames on the emulator.
        var focused = new java.util.concurrent.atomic.AtomicReference<View>();
        for (int attempt = 0; attempt < 8 && focused.get() == null; attempt++) {
            settle();
            runOnMainSync(() -> {
                View card = activity.getWindow().getDecorView().findViewWithTag(tag);
                if (card != null && card.isFocused() && card.getGlobalVisibleRect(new android.graphics.Rect()))
                    focused.set(card);
            });
        }
        if (focused.get() == null) throw new IllegalStateException(name + " missing visible focus on " + tag);
        runOnMainSync(() -> inspectAction(focused.get(), name));
    }

    /** Supply only the query response. Use the real card action, Back handler and focus restoration. */
    private void renderSearchFixture(String term) throws Exception {
        Class<?> result = Class.forName("tw.skyhong.pocketlog.MainActivity$SearchResult");
        Class<?> state = Class.forName("tw.skyhong.pocketlog.MainActivity$SearchState");
        var response = result.getDeclaredConstructor(java.util.List.class, int.class, TimelineSearch.Cursor.class,
                boolean.class, int.class, boolean.class);
        response.setAccessible(true);
        var query = state.getDeclaredConstructor(String.class, long.class, String.class, long.class, long.class, result);
        query.setAccessible(true);
        var data = ((JSONObject) field("loaded").get(activity)).getJSONArray("cards");
        var cards = new java.util.ArrayList<JSONObject>();
        for (int i = 0; i < data.length(); i++) cards.add(data.getJSONObject(i));
        long now = System.currentTimeMillis();
        boolean match = !"查無此項".equals(term);
        Method local = java.util.Arrays.stream(TimelineSearch.class.getDeclaredMethods())
                .filter(m -> m.getName().startsWith("localPage$") && m.getParameterCount() == 5)
                .findFirst().orElseThrow();
        var page = (TimelineSearch.LocalPage) local.invoke(TimelineSearch.INSTANCE, cards, now - 7 * 86400000L,
                now, new TimelineSearch.Request(term, null, null), 50);
        if (page.getCards().isEmpty() == match || page.getCursor() != null) throw new IllegalStateException("Search fixture");
        Object fixture = query.newInstance(term, 7L, null, now - 7 * 86400000L, now,
                response.newInstance(page.getCards(), page.getScanned(), null, false, 0, false));
        field("lastSearch").set(activity, fixture);
        Method show = MainActivity.class.getDeclaredMethod("showSearch", state, String.class, boolean.class);
        show.setAccessible(true);
        show.invoke(activity, fixture, null, false);
    }

    private void checkSearchReturn() throws Exception {
        runOnMainSync(() -> { try { renderSearchFixture("查無此項"); } catch (Exception e) { throw new RuntimeException(e); } });
        settle(); capture("miss");
        runOnMainSync(() -> { try { renderSearchFixture("整理專案"); } catch (Exception e) { throw new RuntimeException(e); } });
        settle(); capture("hits");
        runOnMainSync(() -> {
            View root = activity.getWindow().getDecorView();
            var bounds = new android.graphics.Rect();
            for (String tag : new String[]{"search-interval", "search-category"}) {
                View item = root.findViewWithTag(tag);
                if (item == null || !item.getGlobalVisibleRect(bounds) || bounds.height() < item.getHeight() - 1)
                    throw new IllegalStateException("First hit truncated " + tag);
            }
            checks.append("First search result interval and category visible before scrolling.\n");
        });
        if (activity.getResources().getConfiguration().fontScale > 2f) {
            var options = new java.util.ArrayList<View>();
            runOnMainSync(() -> {
                activity.getWindow().getDecorView().findViewsWithText(options, "範圍與筆數", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                if (((android.widget.TextView) options.get(0)).getLineCount() != 1) throw new IllegalStateException("Wrapped search control");
                if (!options.get(0).performClick()) throw new IllegalStateException("Cannot open search scope");
            });
            settle(); capture("scope");
            runOnMainSync(() -> {
                var info = new java.util.ArrayList<View>();
                activity.getWindow().getDecorView().findViewsWithText(info, "檢查 24", View.FIND_VIEWS_WITH_TEXT);
                if (info.stream().noneMatch(v -> v.getGlobalVisibleRect(new android.graphics.Rect())))
                    throw new IllegalStateException("Search scope not in viewport");
                options.get(0).performClick();
            });
            checks.append("Expanded search scope and checked completion status above the results.\n");
        }
        runOnMainSync(() -> activity.getWindow().getDecorView().findViewWithTag("card:synthetic-0").requestFocusFromTouch());
        settle();
        runOnMainSync(() -> {
            View card = activity.getWindow().getDecorView().findViewWithTag("card:synthetic-0");
            if (!card.performClick()) throw new IllegalStateException("Cannot open search result");
            try { renderFixture(24, false); } catch (Exception e) { throw new RuntimeException(e); }
        });
        checkFocus("card:synthetic-0", "hit-timeline");
        runOnMainSync(() -> { try { invoke("handleBack"); } catch (Exception e) { throw new RuntimeException(e); } });
        checkFocus("card:synthetic-0", "hit-return");
        runOnMainSync(() -> {
            android.widget.TextView title = activity.getWindow().getDecorView().findViewWithTag("screen-title");
            try {
                LocalDate day = (LocalDate) field("day").get(activity);
                String date = day.getMonthValue() + "/" + day.getDayOfMonth();
                if (!title.getText().toString().startsWith(date) || !title.getText().toString().contains("整理專案")
                        || title.getLayout().getEllipsisCount(title.getLineCount() - 1) != 0)
                    throw new IllegalStateException("Missing return date in header");
                checks.append("Search return header date: ").append(date).append('\n');
            } catch (Exception e) { throw new RuntimeException(e); }
            try {
                invoke("handleBack");
                renderFixture(24, false);
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        settle(); capture("search-return");
        int returnedY = ((ScrollView) field("scroll").get(activity)).getScrollY();
        checks.append("timeline Y before search ").append(searchOriginY).append(" after ").append(returnedY).append('\n');
        if (Math.abs(returnedY - searchOriginY) > 2) throw new IllegalStateException("Search position " + searchOriginY + " to " + returnedY);

        // The second member has no independent tag on an ordinary grouped timeline.
        runOnMainSync(() -> { try { invoke("openSearch"); renderSearchFixture("研究資料"); }
            catch (Exception e) { throw new RuntimeException(e); } });
        settle();
        runOnMainSync(() -> { try {
            activity.getWindow().getDecorView().findViewWithTag("card:synthetic-1").performClick();
            renderFixture(24, false);
        } catch (Exception e) { throw new RuntimeException(e); } });
        awaitFocus("card:synthetic-1", "second search hit");
        runOnMainSync(() -> { try {
            LinearLayout page = (LinearLayout) field("page").get(activity);
            Method replace = MainActivity.class.getDeclaredMethod("replaceTimeline", LinearLayout.class,
                    JSONObject.class, kotlin.jvm.functions.Function0.class);
            replace.setAccessible(true);
            kotlin.jvm.functions.Function0<kotlin.Unit> watch = () -> kotlin.Unit.INSTANCE;
            replace.invoke(activity, page.getChildAt(page.getChildCount()-1), field("loaded").get(activity), watch);
        } catch (Exception e) { throw new RuntimeException(e); } });
        awaitFocus("card:synthetic-1", "second search hit after refresh");
        checks.append("Second member search focus survived timeline refresh.\n");
    }

    private void checkWeekReturn() throws Exception {
        LocalDate origin = (LocalDate) field("day").get(activity);
        LocalDate first = TimelineMath.INSTANCE.weekStart(origin);
        if (activity.getResources().getConfiguration().fontScale > 2f) runOnMainSync(() -> {
            View root = activity.getWindow().getDecorView();
            for (int i = 0; i < 7; i++) {
                View row = root.findViewWithTag("card:week:" + first.plusDays(i));
                android.widget.TextView amount = row.findViewWithTag("week-duration");
                if (amount == null) amount = row.findViewWithTag("week-partial");
                if (amount == null || amount.getLineCount() != 1) throw new IllegalStateException("Broken duration on " + first.plusDays(i));
            }
            checks.append("All seven compact fixture durations fit on one line.\n");
            for (String tag : new String[]{"week-ongoing", "week-partial"}) {
                android.widget.TextView label = root.findViewWithTag(tag);
                if (label == null) continue; // The day can be future, or today can itself be partial.
                if (label.getLineCount() != 1) throw new IllegalStateException("Broken week label " + tag);
                checks.append("Single-line week label: ").append(TimelineReading.INSTANCE.plain(label.getText().toString())).append('\n');
            }
        });
        checkWeekDay(origin, first, "week-return");
        runOnMainSync(() -> {
            View last = activity.getWindow().getDecorView().findViewWithTag("card:week:" + origin);
            last.requestRectangleOnScreen(new android.graphics.Rect(0, 0, last.getWidth(), last.getHeight() + 360), true);
        });
        settle(); capture("week-end");
        checkWeekDay(origin, origin, "week-latest-return");
    }

    private void checkWeekDay(LocalDate origin, LocalDate selected, String name) throws Exception {
        String tag = "card:week:" + selected;
        runOnMainSync(() -> {
            View row = activity.getWindow().getDecorView().findViewWithTag(tag);
            if (!row.performClick()) throw new IllegalStateException("Cannot open week day");
            try {
                if (!selected.equals(field("day").get(activity))) throw new IllegalStateException("Wrong day");
                invoke("handleBack");
                if (!origin.equals(field("day").get(activity))) throw new IllegalStateException("Wrong week");
                // Unpaired fixture supplies the review body normally obtained from the server.
                renderReviewFixture(true);
                invoke("restoreReadingPosition");
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        checkFocus(tag, name);
        checks.append("Returned to ").append(selected).append(" in week of ").append(origin).append('\n');
    }

    private void checkLongDetail() throws Exception {
        View root = activity.getWindow().getDecorView();
        runOnMainSync(() -> {
            View longCard = root.findViewWithTag("card:synthetic-1");
            if (!longCard.requestFocusFromTouch() || !longCard.performClick())
                throw new IllegalStateException("Long activity not actionable");
        });
        settle();
        var dialog = (android.app.Dialog) field("activityDetail").get(activity);
        if (dialog == null || !dialog.isShowing()) throw new IllegalStateException("Detail did not open");
        capture("long");
        runOnMainSync(() -> {
            android.widget.TextView body = dialog.getWindow().getDecorView().findViewWithTag("detail-copy");
            var bounds = new android.graphics.Rect();
            int lines = 0;
            if (body.getLocalVisibleRect(bounds)) {
                var layout = body.getLayout();
                while (lines < layout.getLineCount() && layout.getLineBottom(lines) + body.getTotalPaddingTop() <= bounds.bottom) lines++;
            }
            checks.append("Long detail complete lines before scrolling: ").append(lines).append('\n');
            if (lines < 3) throw new IllegalStateException("Long detail showed only " + lines + " lines");
            var options = new java.util.ArrayList<View>();
            dialog.getWindow().getDecorView().findViewsWithText(options, "前往分類", View.FIND_VIEWS_WITH_TEXT | View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            if (options.size() != 1 || !options.get(0).performClick()) throw new IllegalStateException("Category shortcut unavailable");
        });
        settle(); capture("category");
        runOnMainSync(() -> {
            View selected = dialog.getWindow().getDecorView().findViewWithTag("selected-category");
            var visible = new android.graphics.Rect();
            if (!selected.isSelected() || !selected.isFocused() || !selected.getLocalVisibleRect(visible)
                    || visible.height() < selected.getHeight() - 1) throw new IllegalStateException("Category shortcut missed selection");
            inspectAction(selected, "focused current category after jump");
            var edits = new java.util.ArrayList<View>();
            dialog.getWindow().getDecorView().findViewsWithText(edits, "修改文字", View.FIND_VIEWS_WITH_TEXT | View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            edits.get(0).requestFocusFromTouch();
        });
        settle();
        runOnMainSync(() -> {
            var edits = new java.util.ArrayList<View>();
            dialog.getWindow().getDecorView().findViewsWithText(edits, "修改文字", View.FIND_VIEWS_WITH_TEXT | View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            if (edits.size() != 1) throw new IllegalStateException("Duplicate edit action");
            inspectAction(edits.get(0), "edit text");
            if (!edits.get(0).performClick()) throw new IllegalStateException("Edit action failed");
        });
        settle(); capture("edit");
        var editor = (android.app.AlertDialog) field("activityDetail").get(activity);
        var original = ((JSONObject) field("loaded").get(activity)).getJSONArray("cards").getJSONObject(1);
        String title = original.getString("title");
        runOnMainSync(() -> {
            var input = (android.widget.EditText) editor.getCurrentFocus();
            if (input == null || !title.contentEquals(input.getText()) || !input.getGlobalVisibleRect(new android.graphics.Rect()))
                throw new IllegalStateException("Editor missed title");
            input.setText("僅作測試，取消後應移除");
            var resize = new java.util.ArrayList<View>();
            editor.getWindow().getDecorView().findViewsWithText(resize, "展開摘要欄", View.FIND_VIEWS_WITH_TEXT);
            if (!resize.get(0).performClick()) throw new IllegalStateException("Cannot expand summary");
        });
        settle();
        runOnMainSync(() -> {
            var summary = (android.widget.EditText) editor.getCurrentFocus();
            if (summary.length() < 200 || !original.optString("summary").contentEquals(summary.getText()))
                throw new IllegalStateException("Expected full synthetic summary");
            summary.getWindowInsetsController().show(android.view.WindowInsets.Type.ime());
            summary.append("測試文末");
            summary.setSelection(summary.length());
        });
        if ("yes".equals(args.getString("keyboardEditor"))) {
            // Wait for IME startup and the dialog resize, without moving the cursor for the app.
            var ready = new java.util.concurrent.atomic.AtomicBoolean();
            for (int i = 0; i < 50 && !ready.get(); i++) {
                Thread.sleep(100);
                runOnMainSync(() -> {
                    View decor = editor.getWindow().getDecorView();
                    var usable = new android.graphics.Rect();
                    decor.getWindowVisibleDisplayFrame(usable);
                    ready.set(decor.getRootWindowInsets().isVisible(android.view.WindowInsets.Type.ime())
                            && decor.getHeight() <= usable.height());
                });
            }
        }
        settle(); settle(); capture("edit-end");
        runOnMainSync(() -> {
            var summary = (android.widget.EditText) editor.getCurrentFocus();
            var visible = new android.graphics.Rect();
            int last = summary.getLayout().getLineForOffset(summary.length());
            int baseline = summary.getLayout().getLineBaseline(last) + summary.getTotalPaddingTop();
            if (!summary.getLocalVisibleRect(visible) || baseline < visible.top || baseline > visible.bottom)
                throw new IllegalStateException("Summary cursor outside viewport " + baseline + " vs " + visible);
            checks.append("Expanded summary, last line visible, IME visible: ").append(summary.getRootWindowInsets().isVisible(android.view.WindowInsets.Type.ime())).append('\n');
            var cancel = editor.getButton(android.app.AlertDialog.BUTTON_NEGATIVE);
            inspectAction(cancel, "cancel edit");
            var save = editor.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
            inspectAction(save, "save edit");
            var rect = new android.graphics.Rect();
            var screen = new android.graphics.Rect();
            summary.getWindowVisibleDisplayFrame(screen);
            int[] xy = new int[2];
            summary.getLocationOnScreen(xy);
            int cursorY = xy[1] + baseline - summary.getScrollY();
            boolean keyboard = summary.getRootWindowInsets().isVisible(android.view.WindowInsets.Type.ime());
            if ("yes".equals(args.getString("keyboardEditor")) && !keyboard) throw new IllegalStateException("No soft keyboard");
            checks.append("Available screen ").append(screen).append(", cursor Y ").append(cursorY).append(", button bottoms");
            if (cursorY > screen.bottom || cursorY < screen.top) throw new IllegalStateException("Cursor outside " + screen + " at " + cursorY);
            for (View button : new View[]{cancel, save}) {
                button.getLocationOnScreen(xy);
                checks.append(" ").append(xy[1] + button.getHeight());
                if (xy[1] + button.getHeight() > screen.bottom || xy[1] < screen.top)
                    throw new IllegalStateException("Button outside " + screen + " at " + (xy[1] + button.getHeight()));
                if (!button.getGlobalVisibleRect(rect) || rect.height() < button.getHeight() - 1)
                    throw new IllegalStateException("Edit action clipped");
            }
            checks.append('\n');
            summary.getWindowInsetsController().hide(android.view.WindowInsets.Type.ime());
        });
        Thread.sleep(400); settle();
        runOnMainSync(() -> {
            var summary = (android.widget.EditText) editor.getCurrentFocus();
            if (!summary.getText().toString().endsWith("測試文末")) throw new IllegalStateException("Lost draft");
            checks.append("Both editor actions visible, draft retained after IME hide request.\n");
            summary.getText().insert(0, "新增開頭");
            if (!editor.getWindow().getDecorView().findViewWithTag("compare-summary").performClick())
                throw new IllegalStateException("Comparison missing");
        });
        settle(); settle(); capture("edit-compare");
        runOnMainSync(() -> {
            android.widget.TextView heading = editor.getWindow().getDecorView().findViewWithTag("editor-heading");
            if (heading.getLineCount() != 1 || !heading.getText().toString().contains("摘要"))
                throw new IllegalStateException("Split editor heading");
            for (String key : new String[]{"change-count", "locate-0", "next-change"}) {
                View v = editor.getWindow().getDecorView().findViewWithTag(key);
                var visible = new android.graphics.Rect();
                if (v == null || !v.getGlobalVisibleRect(visible) || visible.height() < v.getHeight() - 1)
                    throw new IllegalStateException("Changes outside editor viewport: " + key);
            }
            checks.append("Summary changes heading and first location button fully visible.\n");
        });
        for (int index : new int[]{1, 0}) {
            runOnMainSync(() -> {
                var rootView = editor.getWindow().getDecorView();
                android.widget.TextView count = rootView.findViewWithTag("change-count");
                View next = rootView.findViewWithTag("next-change");
                var bounds = new android.graphics.Rect();
                if (count == null || !count.getText().toString().contains("2 處")
                        || !next.getGlobalVisibleRect(bounds) || bounds.height() < next.getHeight() - 1
                        || !next.performClick())
                    throw new IllegalStateException("Missing separate summary edits");
            });
            settle();
            if (index == 1) capture("edit-location");
            runOnMainSync(() -> {
                var dialogRoot = editor.getWindow().getDecorView();
                android.widget.TextView next = dialogRoot.findViewWithTag("next-change");
                android.widget.TextView snippet = dialogRoot.findViewWithTag("source-snippet");
                if (!next.getText().toString().startsWith((index + 1) + "/2") || !snippet.isShown()
                        || !snippet.getText().toString().startsWith("原文")) throw new IllegalStateException("Change context");
                var input = (android.widget.EditText) editor.getCurrentFocus();
                int target = index == 0 ? 0 : input.length() - "測試文末".length();
                if (input.getSelectionStart() != target || !input.getText().toString().endsWith("測試文末"))
                    throw new IllegalStateException("Draft navigation mismatch");
            });
        }
        runOnMainSync(() -> {
            checks.append("Two separate long summary edits, jumped to end and beginning without changing draft.\n");
            var field = (android.widget.EditText) editor.getCurrentFocus();
            field.getText().delete(0, "新增開頭".length());
        });
        settle(); settle();
        runOnMainSync(() -> {
            var dialogRoot = editor.getWindow().getDecorView();
            android.widget.TextView count = dialogRoot.findViewWithTag("change-count");
            View toggle = dialogRoot.findViewWithTag("compare-summary");
            if (!"已展開".equals(toggle.getStateDescription()) || count == null || !count.isShown()
                    || !count.getText().toString().equals("1 處變更")
                    || dialogRoot.findViewWithTag("next-change").isShown()
                    || dialogRoot.findViewWithTag("source-snippet").isShown()
                    || !(editor.getCurrentFocus() instanceof android.widget.EditText))
                throw new IllegalStateException("Typing collapsed the comparison or left stale changes");
            checks.append("Comparison stayed open after typing with updated count, focus and no stale location.\n");
            if (!editor.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()) throw new IllegalStateException("Cannot cancel");
        });
        settle();
        if (editor.isShowing() || !title.equals(original.getString("title")) || original.optString("summary").endsWith("測試文末")) throw new IllegalStateException("Cancel changed card");
        checks.append("One edit action, title focused, cancel kept original title\n");
        checkFocus("card:synthetic-1", "long-return");
    }

    /** A disposable emulator can exercise the local player with generated, numbered frames. */
    private void checkInlineFrames() throws Exception {
        runOnMainSync(() -> {
            var intercepted = new java.util.concurrent.atomic.AtomicBoolean();
            var host = new LinearLayout(activity) {
                @Override public void requestDisallowInterceptTouchEvent(boolean disallow) {
                    intercepted.set(disallow);
                }
            };
            var canvas = new ScreenshotCanvas(activity, () -> kotlin.Unit.INSTANCE, () -> "播放", () -> false,
                    () -> false, (at, fine) -> kotlin.Unit.INSTANCE, () -> kotlin.Unit.INSTANCE, zoom -> kotlin.Unit.INSTANCE);
            host.addView(canvas);
            canvas.layout(0, 0, 80, 80);
            canvas.show(Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888));
            canvas.toggleZoom(40f, 40f);
            for (int end : new int[]{android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL}) {
                long start = android.os.SystemClock.uptimeMillis();
                for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN, end}) {
                    var event = android.view.MotionEvent.obtain(start, android.os.SystemClock.uptimeMillis(), action, 40f, 40f, 0);
                    canvas.onTouchEvent(event);
                    event.recycle();
                    if (intercepted.get() != (action == android.view.MotionEvent.ACTION_DOWN))
                        throw new IllegalStateException("Unexpected parent interception after " + action);
                }
            }
            checks.append("Zoomed gestures released parent interception on up and cancel.\n");
        });
        var context = getTargetContext();
        var settings = new RecordingSettings(context);
        var files = new PrivateFiles(context);
        if (!java.util.Set.of("ranchu", "goldfish").contains(android.os.Build.HARDWARE)
                || settings.getHasUsageGrant() || settings.getHasContextGrant()
                || !files.names("preview_").isEmpty() || !files.names("q_").isEmpty()
                || !files.names("r_").isEmpty()) throw new IllegalStateException("Empty emulator required");
        var replay = new LocalReplay(files);
        boolean wasEnabled = settings.getLocalReplay();
        var data = (JSONObject) field("loaded").get(activity);
        long start = data.getJSONArray("cards").getJSONObject(0).getLong("start_ms");
        var actions = new java.util.ArrayList<View>();
        var root = activity.getWindow().getDecorView();
        try {
            for (int i=0; i<12; i++) {
                long at = start + i * 10000L;
                var bitmap = Bitmap.createBitmap(360, 480, Bitmap.Config.ARGB_8888);
                var canvas = new Canvas(bitmap);
                var paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                canvas.drawColor(0xfff8f7f2);
                paint.setColor(0xff214c3e);
                canvas.drawRect(0,0,360,110,paint);
                paint.setColor(0xffffffff);
                paint.setTextSize(30);
                canvas.drawText("旅程筆記  ·  " + (i+1), 24, 68, paint);
                paint.setColor(0xff214c3e);
                canvas.drawText("週末健行計畫", 24, 170, paint);
                for(int j=0; j<4; j++) {
                    paint.setColor(0xffdbe6d9);
                    canvas.drawRoundRect(24,215+j*54,330,252+j*54,8,8,paint);
                    paint.setColor(0xff31634f);
                    canvas.drawRoundRect(24,215+j*54,70+((i+j)*61)%256,252+j*54,8,8,paint);
                }
                var body = new JSONObject().put("at_ms", at).put("app", "org.example.notes")
                        .put("image_consent", true).put("screenshot", ContextImage.INSTANCE.encode(bitmap));
                bitmap.recycle();
                replay.save("q_" + at + "_sample_" + at + "_ctx",
                        new JSONObject().put("destination","local").put("body",body));
            }
            settings.setLocalReplay(true);
            runOnMainSync(() -> {
                View first = root.findViewWithTag("card:synthetic-0");
                first.findViewsWithText(actions, "回放", View.FIND_VIEWS_WITH_TEXT);
                inspectAction(actions.get(0), "open replay");
                if (!actions.get(0).performClick()) throw new IllegalStateException("Player did not open");
            });
            settle(); Thread.sleep(750); settle();
            capture("replay");
            runOnMainSync(() -> {
                var sliders = new java.util.ArrayList<View>();
                root.findViewsWithText(sliders, "回放進度", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                sliders.get(0).requestFocusFromTouch();
            });
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_LEFT);
            settle();
            runOnMainSync(() -> {
                var sliders = new java.util.ArrayList<View>();
                root.findViewsWithText(sliders, "回放進度", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                var slider = (android.widget.SeekBar) sliders.get(0);
                var node = slider.createAccessibilityNodeInfo();
                if (slider.getMax()!=11 || node.getRangeInfo() == null || node.getRangeInfo().getMax() != 11
                        || !node.getActionList().contains(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS))
                    throw new IllegalStateException("Missing slider semantics");
                checks.append("slider: range 0-11 and ACTION_SET_PROGRESS\n");
                var progress = new Bundle();
                progress.putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,6f);
                if (!slider.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(),progress))
                    throw new IllegalStateException("Cannot scrub with accessibility");
            });
            boolean ready = false;
            for (int i = 0; i < 24 && !ready; i++) {
                settle();
                var available = new java.util.concurrent.atomic.AtomicBoolean();
                runOnMainSync(() -> {
                    var controls = new java.util.ArrayList<View>();
                    root.findViewsWithText(controls, "放大", View.FIND_VIEWS_WITH_TEXT);
                    available.set(controls.stream().anyMatch(v -> v.isShown() && v.isEnabled()));
                });
                ready = available.get();
            }
            if (!ready) throw new IllegalStateException("Frame never became available");
            runOnMainSync(() -> {
                View range = root.findViewWithTag("replay-range");
                var visible = new android.graphics.Rect();
                boolean fullyVisible = range.getGlobalVisibleRect(visible) && visible.height() >= range.getHeight() - 1;
                checks.append("Both replay endpoints visible immediately after scrub: ").append(fullyVisible).append('\n');
                var collapse = new java.util.ArrayList<View>();
                root.findViewsWithText(collapse, "收合時段回放", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                View exit = collapse.get(0);
                checks.append("Top collapse button fully visible after scrub: ")
                        .append(exit.getGlobalVisibleRect(visible) && visible.height() >= exit.getHeight() - 1).append('\n');
            });
            capture("scrub");
            runOnMainSync(() -> {
                var buttons = new java.util.ArrayList<View>();
                root.findViewsWithText(buttons, "放大", View.FIND_VIEWS_WITH_TEXT);
                if (buttons.stream().noneMatch(v -> v.isShown() && v.isEnabled() && v.performClick())) throw new IllegalStateException("Zoom");
            });
            settle(); capture("zoom");
            runOnMainSync(() -> {
                var hint = new java.util.ArrayList<View>();
                root.findViewsWithText(hint, "拖曳查看細節", View.FIND_VIEWS_WITH_TEXT);
                if (hint.stream().noneMatch(v -> v.isShown() && v.getAccessibilityLiveRegion() == View.ACCESSIBILITY_LIVE_REGION_POLITE))
                    throw new IllegalStateException("No pan hint");
            });
            Thread.sleep(2300);
            settle();
            runOnMainSync(() -> {
                var hint = new java.util.ArrayList<View>();
                root.findViewsWithText(hint, "拖曳查看細節", View.FIND_VIEWS_WITH_TEXT);
                if (hint.stream().anyMatch(View::isShown)) throw new IllegalStateException("Pan hint stayed on image");
                checks.append("Polite pan hint appeared and cleared before corner checks.\n");
                var images = new java.util.ArrayList<View>();
                root.findViewsWithText(images, "截圖影像，已放大", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                if (images.isEmpty()) throw new IllegalStateException("Zoom did not enlarge image");
                var image = (android.widget.ImageView) images.get(0);
                var area = new android.graphics.Rect();
                if (!image.getGlobalVisibleRect(area) || area.height() < .60 * root.getHeight()) throw new IllegalStateException("Zoom too small: " + area);
                checks.append("Zoom image visible height / window in pixels: ").append(area.height()).append("/").append(root.getHeight()).append('\n');
                int[] location = new int[2];
                image.getLocationInWindow(location);
                for (int dx : new int[]{1, -1}) for (int dy : new int[]{1, -1}) {
                    long now = android.os.SystemClock.uptimeMillis();
                    for (int i = 0; i < 3; i++) {
                        int action = i == 0 ? android.view.MotionEvent.ACTION_DOWN
                                : i == 1 ? android.view.MotionEvent.ACTION_MOVE : android.view.MotionEvent.ACTION_UP;
                        var event = android.view.MotionEvent.obtain(now, now + 60L * i, action,
                                location[0] + image.getWidth() * (i == 0 ? .5f : dx * 4f), location[1] + image.getHeight() * (i == 0 ? .5f : dy * 4f), 0);
                        try { activity.dispatchTouchEvent(event); } finally { event.recycle(); }
                    }
                    var bounds = new android.graphics.RectF(0, 0, image.getDrawable().getIntrinsicWidth(), image.getDrawable().getIntrinsicHeight());
                    image.getImageMatrix().mapRect(bounds);
                    if ((dx > 0 ? bounds.left < -1 : bounds.right > image.getWidth() + 1)
                            || (dy > 0 ? bounds.top < -1 : bounds.bottom > image.getHeight() + 1))
                        throw new IllegalStateException("Cannot pan to corner");
                }
            });
            runOnMainSync(() -> {
                var images = new java.util.ArrayList<View>();
                root.findViewsWithText(images, "截圖影像，已放大", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                var image = (android.widget.ImageView) images.get(0);
                for (String label : new String[]{"中央", "左上", "右上", "左下", "右下"}) {
                    View control = root.findViewWithTag("align-" + label);
                    var visible = new android.graphics.Rect();
                    inspectAction(control, "align-" + label);
                    if (!control.getGlobalVisibleRect(visible) || visible.height() < control.getHeight() - 1
                            || !control.requestFocusFromTouch() || !control.performClick())
                        throw new IllegalStateException("Pan control clipped " + label);
                    var bounds = new android.graphics.RectF(0, 0, image.getDrawable().getIntrinsicWidth(), image.getDrawable().getIntrinsicHeight());
                    image.getImageMatrix().mapRect(bounds);
                    if ("中央".equals(label)) {
                        if (Math.abs(bounds.centerX() - image.getWidth()/2f) > 1 || Math.abs(bounds.centerY() - image.getHeight()/2f) > 1)
                            throw new IllegalStateException("Zoom centre off");
                    } else if ((label.startsWith("左") ? bounds.left < -1 : bounds.right > image.getWidth() + 1)
                            || (label.endsWith("上") ? bounds.top < -1 : bounds.bottom > image.getHeight() + 1))
                        throw new IllegalStateException("Cannot align " + label);
                }
                checks.append("Focused and activated five alignment controls, verified image matrix at centre and four corners.\n");
            });
            settle(); capture("align");
            Thread.sleep(1850);
            for (int number : new int[]{8, 7}) {
                var matrix = new android.graphics.Matrix();
                runOnMainSync(() -> {
                    var controls = new java.util.ArrayList<View>();
                    var images = new java.util.ArrayList<View>();
                    root.findViewsWithText(images, "截圖影像，已放大", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                    matrix.set(((android.widget.ImageView) images.get(0)).getImageMatrix());
                    root.findViewsWithText(controls, number == 8 ? "下一張" : "上一張",
                            View.FIND_VIEWS_WITH_TEXT | View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                    if (controls.stream().noneMatch(v -> v.isShown() && v.isEnabled() && v.performClick()))
                        throw new IllegalStateException("Missing frame action");
                });
                settle();
                runOnMainSync(() -> {
                    var labels = new java.util.ArrayList<View>();
                    var images = new java.util.ArrayList<View>();
                    root.findViewsWithText(labels, "第 " + number + " 張", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                    root.findViewsWithText(images, "截圖影像，已放大", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                    var image = (android.widget.ImageView) images.get(0);
                    if (labels.isEmpty() || image.getDrawable() == null || !image.getImageMatrix().equals(matrix)
                            || root.findViewWithTag("replay-range").isShown())
                        throw new IllegalStateException("Lost zoom while switching frames");
                    checks.append("Same zoom and pan on frame ").append(number).append('\n');
                });
                if (number == 8) capture("zoom-next");
            }
            runOnMainSync(() -> {
                var buttons = new java.util.ArrayList<View>();
                root.findViewsWithText(buttons, "顯示全圖", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                if (buttons.stream().noneMatch(v -> v.isShown() && v.performClick())) throw new IllegalStateException("Reset zoom");
            });
            runOnMainSync(() -> {
                var ends = new java.util.ArrayList<View>();
                root.findViewsWithText(ends, "可回放時段", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                View range = ((View) ends.get(0).getParent()).findViewWithTag("replay-range");
                range.requestRectangleOnScreen(new android.graphics.Rect(0, 0, range.getWidth(), range.getHeight()), true);
            });
            settle(); capture("coverage");
            for (boolean enlarged : new boolean[]{true, false}) {
                runOnMainSync(() -> {
                    var images = new java.util.ArrayList<View>();
                    root.findViewsWithText(images, "截圖影像", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                    if (!images.get(0).performClick()) throw new IllegalStateException("Preview click unavailable");
                });
                settle();
                runOnMainSync(() -> {
                    var labels = new java.util.ArrayList<View>();
                    var images = new java.util.ArrayList<View>();
                    root.findViewsWithText(labels, "第 7 張", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                    root.findViewsWithText(images, "截圖影像，已放大", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                    if (labels.isEmpty() || images.isEmpty() == enlarged) throw new IllegalStateException("Preview zoom failed");
                });
            }
            checks.append("Preview click toggled zoom twice on frame seven.\n");
            runOnMainSync(() -> {
                try {
                    for (String name : new String[]{"header", "timelineDateBar", "navBar"})
                        if (!((View) field(name).get(activity)).isShown()) throw new IllegalStateException("Missing " + name);
                    checks.append("Zoom reset restored header, date and navigation.\n");
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            runOnMainSync(() -> {
                var range = (android.view.ViewGroup) root.findViewWithTag("replay-range");
                var visible = new android.graphics.Rect();
                if (range == null || !range.getGlobalVisibleRect(visible) || visible.height() < range.getHeight() - 1
                        || range.getChildCount() != 2) throw new IllegalStateException("Missing visible replay endpoints");
                checks.append("Both replay endpoints visible after scrolling\n");
                var labels = new java.util.ArrayList<View>();
                root.findViewsWithText(labels, "第 7 張", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                if (labels.isEmpty()) throw new IllegalStateException("No seventh frame");
                var collapse = new java.util.ArrayList<View>();
                root.findViewsWithText(collapse,"收合時段回放",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                if (collapse.stream().noneMatch(v-> v.isShown() && v.performClick())) throw new IllegalStateException("Cannot collapse");
            });
            settle();
            runOnMainSync(() -> {
                if (!actions.get(0).isFocused()) throw new IllegalStateException("Missing restored focus");
            });
        } finally {
            settings.setLocalReplay(wasEnabled);
            for(int i=0;i<12;i++) {
                long at = start + i * 10000L;
                files.remove("preview_" + at + "_sample_" + at + "_ctx");
            }
        }
    }

    private View emptyAction(String label) {
        var matches = new java.util.ArrayList<View>();
        activity.getWindow().getDecorView().findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT);
        return matches.stream().filter(v -> v.isShown() && v.isEnabled() && v.isClickable()).findFirst().orElseThrow();
    }

    private void checkEmptyExits() throws Exception {
        var day = field("day").get(activity);
        runOnMainSync(() -> {
            View dates = emptyAction("查看其他日期");
            dates.requestFocusFromTouch();
            if (!dates.performClick()) throw new IllegalStateException("Open calendar");
        });
        settle();
        runOnMainSync(() -> {
            var popup = android.view.inspector.WindowInspector.getGlobalWindowViews().stream()
                    .filter(v -> v.hasWindowFocus() && v != activity.getWindow().getDecorView()).findFirst().orElseThrow();
            View cancel = popup.findViewById(android.R.id.button2);
            if (cancel == null || !cancel.performClick()) throw new IllegalStateException("Cancel calendar");
        });
        settle();
        runOnMainSync(() -> {
            try {
                if (!day.equals(field("day").get(activity)) || !emptyAction("查看其他日期").isFocused())
                    throw new IllegalStateException("Calendar lost origin");
                if (!emptyAction("檢查記錄設定").performClick()) throw new IllegalStateException("Open settings");
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        settle();
        runOnMainSync(() -> {
            try {
                if (!"SETTINGS".equals(field("tab").get(activity).toString())) throw new IllegalStateException("Wrong tab");
                invoke("handleBack");
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        // Back restores the unpaired timeline asynchronously. Wait for the actual action and its focus.
        var restored = new java.util.concurrent.atomic.AtomicBoolean();
        for (int attempt = 0; attempt < 8 && !restored.get(); attempt++) {
            settle();
            runOnMainSync(() -> {
                var matches = new java.util.ArrayList<View>();
                activity.getWindow().getDecorView().findViewsWithText(matches, "檢查記錄設定", View.FIND_VIEWS_WITH_TEXT);
                restored.set(matches.stream().anyMatch(v -> v.isShown() && v.isEnabled() && v.isClickable() && v.isFocused()));
            });
        }
        if (!restored.get() || !"TIMELINE".equals(field("tab").get(activity).toString()) || !day.equals(field("day").get(activity)))
            throw new IllegalStateException("Settings lost origin");
        checks.append("Empty day: calendar cancel and settings Back restored date, tab and respective focus.\n");
    }

    private void renderFixture(int count) throws Exception { renderFixture(count, true); }

    private void renderFixture(int count, boolean open) throws Exception {
        boolean dense = count > 3;
        LocalDate day = TimelineMath.INSTANCE.journalDay(java.time.ZonedDateTime.now()).minusDays(dense ? 0 : 1);
        if (open) {
            field("breakdownOpen").setBoolean(activity, false);
            field("day").set(activity, day);
            invoke("home");
        } else if (!day.equals(field("day").get(activity))) throw new IllegalStateException("Search date changed");
        // Reject the intentionally unconnected async read; use the actual production render callback.
        Field generation = field("generation"); generation.setInt(activity, generation.getInt(activity) + 1);
        LinearLayout page = (LinearLayout) field("page").get(activity);
        LinearLayout slot = (LinearLayout) page.getChildAt(page.getChildCount() - 1); slot.removeAllViews();
        long start = day.atTime(8, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        JSONArray cards = new JSONArray();
        String[] titles = {"整理專案與今天的計畫", "研究資料與閱讀筆記：較長的繁體中文活動標題", "午間散步與休息"};
        String[] categories = {"work", "learning", "rest"};
        long[] offsets = {0, 15 * 60000L, 90 * 60000L};
        long[] durations = {55 * 60000L, 45 * 60000L, 30 * 60000L};
        for (int i = 0; i < count; i++) {
            int index = i % titles.length;
            long at = start + (dense ? i * 17 * 60000L : offsets[index]);
            cards.put(new JSONObject().put("id", "synthetic-" + i).put("start_ms", at)
                    .put("end_ms", at + (dense ? 12 * 60000L : durations[index]))
                    .put("title", titles[index]).put("app", "org.example.notes").put("category", categories[index])
                    .put("source", dense || i == 0 ? "ai" : "app_only")
                    .put("summary", "僅用於介面驗證的合成資料。".repeat(i == 1 ? 22 : 1))
                    .put("pending_context", !dense && i == 1).put("protected_screen", !dense && i == 2));
        }
        JSONObject fixture = new JSONObject().put("cards", cards).put("checkins", new JSONArray()).put("reflections", new JSONArray());
        Method render = MainActivity.class.getDeclaredMethod("renderTimeline", LinearLayout.class, JSONObject.class); render.setAccessible(true); render.invoke(activity, slot, fixture);
    }
    /** 回顧 rendered from synthetic overview data through the production render path; no server. */
    private void renderReviewFixture(boolean weekly) throws Exception {
        LocalDate day = (LocalDate) field("day").get(activity);
        LocalDate first = weekly ? TimelineMath.INSTANCE.weekStart(day) : day;
        field("reviewWeekly").setBoolean(activity, weekly);
        Method body = MainActivity.class.getDeclaredMethod("reviewBody", boolean.class, LocalDate.class);
        body.setAccessible(true);
        LinearLayout slot = (LinearLayout) body.invoke(activity, weekly, first);
        var days = new java.util.ArrayList<kotlin.Pair<LocalDate, JSONObject>>();
        for (int i = 0; i < (weekly ? 7 : 1); i++) {
            LocalDate date = first.plusDays(i);
            long at = TimelineMath.INSTANCE.dayStart(date, ZoneId.systemDefault());
            var card = new JSONObject().put("id", "sample-" + i).put("start_ms", at)
                    .put("end_ms", at + (weekly ? 1 + i % 4 : 5) * 3600000L).put("category", "work");
            var cards = new JSONArray().put(card);
            if (!weekly) {
                // Same three hours, ninety minutes and thirty minutes as the totals below.
                card.put("start_ms", at + 5 * 3600000L).put("end_ms", at + 8 * 3600000L);
                cards.put(new JSONObject().put("id", "sample-learning").put("category", "learning")
                        .put("start_ms", at + 9 * 3600000L).put("end_ms", at + 10 * 3600000L + 1800000L));
                cards.put(new JSONObject().put("id", "sample-rest").put("category", "rest")
                        .put("start_ms", at + 11 * 3600000L).put("end_ms", at + 11 * 3600000L + 1800000L));
            }
            JSONObject snapshot = new JSONObject().put("cards", cards)
                    .put("truncated", weekly && i == 1 && "yes".equals(args.getString("navigation")));
            if ("yes".equals(args.getString("incompleteWeek"))) {
                if (i == 0 || i == 2) snapshot.put("cards", new JSONArray());
                if (i == 0) snapshot.put("server_unreachable", true);
                if (i == 1) snapshot.put("cached_to_ms", at + 3 * 3600000L);
                snapshot = WeekDurationChartKt.weeklySnapshot(snapshot, TimelineMath.INSTANCE.dayStart(date.plusDays(1), ZoneId.systemDefault()));
            }
            days.add(new kotlin.Pair<>(date, snapshot));
        }
        JSONObject overview = new JSONObject()
            .put("categories", new JSONArray().put(new JSONObject().put("category", "work").put("duration_ms", 3 * 3600000L)).put(new JSONObject().put("category", "learning").put("duration_ms", 5400000L)).put(new JSONObject().put("category", "rest").put("duration_ms", 1800000L)))
            .put("apps", new JSONArray().put(new JSONObject().put("app", "org.example.reader").put("duration_ms", 5400000L)).put(new JSONObject().put("app", "org.example.notes").put("duration_ms", 3600000L)))
            .put("title_keywords", new JSONArray().put(new JSONArray().put("Kotlin").put(4)).put(new JSONArray().put("專案計畫").put(3)));
        JSONObject ai = new JSONObject().put("available", true).put("enabled", true).put("endpoint", "https://ai.example/v1/chat/completions").put("model", "synthetic").put("provider_id", "0".repeat(64)).put("auto_summarize", true);
        JSONObject briefs = new JSONObject().put("briefs", new JSONArray().put(new JSONObject().put("id", "synthetic").put("kind", "daily").put("text", "合成回顧：上午整理專案，下午閱讀資料。")));
        Class<?> data = Class.forName("tw.skyhong.pocketlog.MainActivity$ReviewData");
        var constructor = data.getDeclaredConstructor(JSONObject.class, JSONObject.class, JSONObject.class, java.util.List.class, JSONObject.class); constructor.setAccessible(true);
        Object fixture = constructor.newInstance(overview, ai, briefs, days, null);
        Method render = MainActivity.class.getDeclaredMethod("renderReview", LinearLayout.class, data, boolean.class, long.class, long.class, String.class); render.setAccessible(true);
        render.invoke(activity, slot, fixture, weekly, 0L, 1L, "d:synthetic");
    }
    private void inspectAction(View target, String label) {
        var node = target.createAccessibilityNodeInfo();
        var name = node.getContentDescription() != null ? node.getContentDescription() : node.getText();
        if (name == null || name.toString().isBlank() || !node.isFocusable() || !node.isEnabled()
                || !node.getActionList().contains(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK))
            throw new IllegalStateException("Missing accessible action " + label);
        float dp = target.getResources().getDisplayMetrics().density;
        if (target.getWidth() < (int)(48 * dp) || target.getHeight() < (int)(48 * dp))
            throw new IllegalStateException("Target below 48 dp " + label + " " + target.getWidth() + "x" + target.getHeight() + " density " + dp);
        checks.append(label).append(" named, enabled, focusable, ACTION_CLICK, dp ")
                .append(Math.round(target.getWidth()/dp)).append("x").append(Math.round(target.getHeight()/dp)).append('\n');
    }

    // Render the same production screens on an unpaired emulator. Never grant permissions,
    // create a connection, submit a draft or request real provider data.
    private void surface(String name, String method, Class<?>[] types, Object... params) throws Exception {
        Method target = MainActivity.class.getDeclaredMethod(method, types);
        target.setAccessible(true);
        var error = new java.util.concurrent.atomic.AtomicReference<Exception>();
        runOnMainSync(() -> {
            try { target.invoke(activity, params); }
            catch (Exception e) { error.set(e); }
        });
        if (error.get() != null) throw error.get();
        settle();
        if ("after".equals(args.getString("variant"))) runOnMainSync(() -> rejectClipped(activity.getWindow().getDecorView()));
        // Wait for the keyboard insets before recording the editor's dialog height.
        if ("edit".equals(name)) { settle(); settle(); }
        capture(name);
    }

    /** A control that overflows its row loses its bottom edge without failing any click check. */
    private void rejectClipped(View view) {
        if (!view.isShown()) return;
        boolean control = view instanceof android.widget.EditText || view instanceof android.widget.Button;
        if (control && view.getParent() instanceof android.widget.LinearLayout row &&
                (view.getTop() < 0 || view.getBottom() > row.getHeight() || view.getRight() > row.getWidth()))
            throw new IllegalStateException("Clipped control " + ((android.widget.TextView) view).getText());
        if (view instanceof android.view.ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) rejectClipped(group.getChildAt(i));
    }

    /** Real configuration changes, not a direct recreate(): both rebuild the Activity while a category is being renamed. */
    private void checkClassificationDraft() throws Exception {
        if (!getTargetContext().getPackageName().endsWith(".sandbox.startup") ||
                !java.util.Set.of("ranchu", "goldfish").contains(android.os.Build.HARDWARE))
            throw new IllegalStateException("Isolated emulator required");
        var draft = new JSONObject().put("revision", 1).put("rules", new JSONArray()).put("categories", new JSONArray()
                .put(new JSONObject().put("id", "work").put("name", "工作").put("color", "#31634f").put("role", "focus")));
        var editor = MainActivity.class.getDeclaredMethod("categoryRulesEditor", JSONObject.class);
        editor.setAccessible(true);
        var ui = getUiAutomation();
        String night = shell("cmd uimode night");
        try {
            runOnMainSync(() -> { try { editor.invoke(activity, draft); } catch (Exception e) { throw new RuntimeException(e); } });
            settle();
            String typed = "還沒儲存的名稱";
            runOnMainSync(() -> nameField("工作").setText(typed));
            rebuilt(() -> ui.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90));
            requireDraft(typed, "rotation");
            rebuilt(() -> shell("cmd uimode night " + (night.contains("yes") ? "no" : "yes")));
            requireDraft(typed, "dark mode");
            // The restored page still knows what was saved, so leaving asks first.
            runOnMainSync(() -> { try { invoke("handleBack"); } catch (Exception e) { throw new RuntimeException(e); } });
            settle();
            runOnMainSync(() -> dialogButton("放棄還沒儲存的修改？", android.R.id.button2).performClick());
            settle();
            requireDraft(typed, "keep editing");
            // The preview has its own copy. Rebuilding there returns to the same draft.
            runOnMainSync(() -> { if (!emptyAction("試算規則（不儲存）").performClick()) throw new IllegalStateException("Open preview"); });
            settle();
            rebuilt(() -> ui.setRotation(android.app.UiAutomation.ROTATION_FREEZE_0));
            requireDraft(typed, "preview rotation");
            runOnMainSync(() -> { try { invoke("handleBack"); } catch (Exception e) { throw new RuntimeException(e); } });
            settle();
            runOnMainSync(() -> dialogButton("放棄還沒儲存的修改？", android.R.id.button1).performClick());
            settle();
            rebuilt(() -> ui.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90));
            for (int i = 0; i < 6; i++) settle();
            runOnMainSync(() -> { if (nameField(typed) != null) throw new IllegalStateException("Discarded draft came back"); });
        } finally {
            shell("cmd uimode night " + (night.contains("yes") ? "yes" : night.contains("auto") ? "auto" : "no"));
            ui.setRotation(android.app.UiAutomation.ROTATION_FREEZE_0);
            settle();
            ui.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE);
        }
    }

    private void checkExpiredSearch() throws Exception {
        var context = getTargetContext();
        var settings = new RecordingSettings(context);
        if (!context.getPackageName().endsWith(".sandbox.startup") || settings.getHasUsageGrant() || settings.getHasContextGrant()
                || !java.util.Set.of("ranchu", "goldfish").contains(android.os.Build.HARDWARE))
            throw new IllegalStateException("Unpaired emulator without capture grants required");
        var store = new CredentialStore(context);
        try (var server = new WorkspaceServer(new JSONObject())) {
            server.search = new java.util.concurrent.CopyOnWriteArrayList<>();
            var connection = new Credentials("http://127.0.0.1:" + server.socket.getLocalPort(),
                    RecordingRules.INSTANCE.digest(java.util.UUID.randomUUID().toString()));
            var credentials = field("credentials");
            var start = MainActivity.class.getDeclaredMethod("startSearch", String.class, long.class, String.class,
                    java.util.List.class, TimelineSearch.Cursor.class, int.class, Long.class, Long.class);
            start.setAccessible(true);
            long at = System.currentTimeMillis() - 60000;
            store.save(connection);
            try {
                onMain(() -> {
                    try {
                        credentials.set(activity, connection);
                        var old = new JSONObject().put("id", "old").put("title", "garden").put("category", "work")
                                .put("app", "org.example.notes").put("start_ms", at).put("end_ms", at + 1000);
                        start.invoke(activity, "garden", 7L, "work", java.util.List.of(old),
                                new TimelineSearch.Cursor(at, "old", 7), 50, null, null);
                    } catch (Exception e) { throw new RuntimeException(e); }
                });
                until("expired search", () -> shown("搜尋期間活動已更新"));
                if (shown("garden") || field("lastSearch").get(activity) != null)
                    throw new IllegalStateException("Stale search retained");
                capture("expired-search");
                press("重新搜尋");
                until("fresh response", () -> shown("沒有符合結果"));
                var paths = server.search;
                if (paths.size() != 2 || !paths.get(1).endsWith("&q=garden&category=work")
                        || !paths.get(0).equals(paths.get(1) + "&after_start_ms=" + at + "&after_id=old&epoch=7"))
                    throw new IllegalStateException("Unexpected search restart");
            } finally {
                credentials.set(activity, null);
                if (connection.equals(store.load())) store.clear();
            }
        }
    }

    /** Loopback stand-in for workspace revisions and opt-in search cursor expiry. */
    private static final class WorkspaceServer implements AutoCloseable {
        volatile java.util.List<String> search;
        final java.net.ServerSocket socket = new java.net.ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"));
        volatile JSONObject stored;
        volatile java.util.concurrent.CountDownLatch holdSave;
        volatile boolean refuse, brokenRead, brokenSave;
        final java.util.concurrent.atomic.AtomicInteger saves = new java.util.concurrent.atomic.AtomicInteger();

        WorkspaceServer(JSONObject first) throws Exception {
            stored = first;
            var accept = new Thread(() -> {
                while (!socket.isClosed()) try { var client = socket.accept(); new Thread(() -> answer(client)).start(); }
                catch (java.io.IOException closed) { return; }
            });
            accept.setDaemon(true);
            accept.start();
        }

        private void answer(java.net.Socket client) {
            try (client; var in = new java.io.DataInputStream(client.getInputStream())) {
                String line = in.readLine(), request = line == null ? "" : line;
                int length = 0;
                while ((line = in.readLine()) != null && !line.isEmpty())
                    if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) length = Integer.parseInt(line.substring(15).trim());
                byte[] body = new byte[length];
                in.readFully(body);
                int status = 200;
                JSONObject reply = new JSONObject();
                var hold = holdSave;
                boolean save = request.startsWith("PUT /v1/workspace ");
                synchronized (this) {
                    if (save) {
                        saves.incrementAndGet();
                        var sent = new JSONObject(new String(body, java.nio.charset.StandardCharsets.UTF_8));
                        if (brokenSave) status = 500;
                        else if (refuse || sent.getLong("revision") != stored.getLong("revision")) status = 409;
                        else reply = stored = sent.put("revision", sent.getLong("revision") + 1);
                    } else if (search != null && request.startsWith("GET /v1/activities?")) {
                        search.add(request.split(" ")[1]);
                        if (request.contains("&epoch=")) status = 409;
                        else reply.put("cards", new JSONArray()).put("scanned", 0);
                    } else if (request.startsWith("GET /v1/workspace ")) {
                        if (brokenRead) status = 500; else reply = stored;
                    } else status = 404;
                }
                if (save && hold != null) hold.await();
                byte[] bytes = reply.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                var out = client.getOutputStream();
                out.write(("HTTP/1.1 " + status + " Synthetic\r\nContent-Type: application/json\r\nContent-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                out.write(bytes);
                out.flush();
            } catch (Exception ignored) { }
        }
        @Override public void close() throws java.io.IOException { socket.close(); }
    }

    private static JSONObject workspaceOf(long revision, String name, int focus, boolean enabled) throws Exception {
        return new JSONObject().put("revision", revision).put("focus_minutes", focus).put("onboarding_version", 1)
                .put("categories", new JSONArray().put(new JSONObject().put("id", "work").put("name", name).put("color", "#31634f").put("role", "focus")))
                .put("rules", new JSONArray().put(new JSONObject().put("id", "rule-a").put("app", "org.example.notes").put("title_contains", JSONObject.NULL)
                        .put("category", "work").put("enabled", enabled)));
    }

    /** Hold the sync lock on the instrumentation thread while the real editor submits a snapshot. */
    private void checkAppListSave() throws Exception {
        var context = getTargetContext();
        var settings = new RecordingSettings(context);
        if (!context.getPackageName().endsWith(".sandbox.startup") ||
                !java.util.Set.of("ranchu", "goldfish").contains(android.os.Build.HARDWARE) ||
                settings.getHasUsageGrant() || settings.getHasContextGrant() ||
                !new PrivateFiles(context).names("q_").isEmpty() || !settings.getAllowed().isEmpty() ||
                !settings.getExclusions().isEmpty()) throw new IllegalStateException("Empty sandbox emulator required");
        var editor = MainActivity.class.getDeclaredMethod("appListEditor", boolean.class, boolean.class, kotlin.jvm.functions.Function0.class);
        editor.setAccessible(true);
        var busy = field("busy");
        for (boolean direct : new boolean[]{true, false}) {
            String sample = direct ? "org.example.direct" : "org.example.confirmed";
            var closed = new java.util.concurrent.atomic.AtomicBoolean();
            kotlin.jvm.functions.Function0<kotlin.Unit> back = () -> { closed.set(true); return kotlin.Unit.INSTANCE; };
            onMain(() -> {
                try { editor.invoke(activity, direct, true, back); } catch (Exception e) { throw new RuntimeException(e); }
                activity.getWindow().getDecorView().<android.widget.EditText>findViewWithTag("excluded-packages").setText(sample);
            });
            settle();
            try {
                synchronized (SyncEngine.INSTANCE.getLock()) {
                    press("儲存");
                    if (!direct) {
                        until("confirm", () -> shown("儲存新的記錄範圍？"));
                        onMain(() -> dialogButton("儲存新的記錄範圍？", android.R.id.button1).performClick());
                    }
                    until("waiting for sync", () -> busy.getBoolean(activity));
                    onMain(() -> {
                        if (nameField(sample).isEnabled() || exact("儲存").isEnabled() || exact("選擇要排除的 app").isEnabled())
                            throw new IllegalStateException("Controls still enabled during save");
                    });
                }
                until("editor closed", closed::get);
                if (!settings.getExclusions().equals(java.util.Set.of(sample)) || settings.getHasUsageGrant() ||
                        settings.getHasContextGrant() || field("appListDraft").get(activity) != null)
                    throw new IllegalStateException("Unexpected saved list, grants or draft");
            } finally {
                until("save finished", () -> !busy.getBoolean(activity));
                synchronized (SyncEngine.INSTANCE.getLock()) { settings.setExclusions(java.util.Set.of()); }
            }
        }
    }

    /** Every case starts from baseline A at revision 7 with B typed into the editor. All data is synthetic and stays on loopback. */
    private String checkClassificationConflicts() throws Exception {
        if (!getTargetContext().getPackageName().endsWith(".sandbox.startup") ||
                !java.util.Set.of("ranchu", "goldfish").contains(android.os.Build.HARDWARE))
            throw new IllegalStateException("Isolated emulator required");
        var failed = new StringBuilder();
        var ui = getUiAutomation();
        String clash = "網站上的分類也改過了";
        try {
            attempt(failed, "own copy after rotation", server -> {
                server.holdSave = new java.util.concurrent.CountDownLatch(1);
                press("儲存");
                until("save sent", () -> server.saves.get() == 1);
                rebuilt(() -> ui.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90));
                server.holdSave.countDown(); server.holdSave = null;
                requireDraft("B", "rotation during save");
                connect(server);
                press("儲存");
                until("second save", () -> server.saves.get() == 2);
                until("outcome", () -> shown(clash) || shown("編輯分類與自動規則"));
                settle();
                ui.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90);
                capture("category-retry");
                if (shown(clash)) throw new IllegalStateException("own saved copy reported as a conflict");
                if (server.saves.get() != 2 || server.stored.getLong("revision") != 8) throw new IllegalStateException("saved again");
                if (field("classificationDraft").get(activity) != null) throw new IllegalStateException("draft kept after it was saved");
            });
            attempt(failed, "different categories", server -> {
                server.stored = workspaceOf(8, "C", 310, true);
                press("儲存");
                until("conflict", () -> shown(clash));
                press("用我的草稿取代");
                settle();
                onMain(() -> dialogButton("取代網站上的分類與規則？", android.R.id.button2).performClick());
                settle();
                if (server.saves.get() != 1 || !name(server).equals("C")) throw new IllegalStateException("replaced without consent");
                press("回到草稿");
                requireDraft("B", "conflict");
                press("儲存");
                until("conflict again", () -> shown(clash));
                press("用我的草稿取代");
                settle();
                onMain(() -> dialogButton("取代網站上的分類與規則？", android.R.id.button1).performClick());
                until("replaced", () -> server.stored.getLong("revision") == 9);
                if (!name(server).equals("B") || server.stored.getInt("focus_minutes") != 310) throw new IllegalStateException("other settings lost");
            });
            attempt(failed, "same categories, different rule", server -> {
                server.stored = workspaceOf(8, "B", 270, false);
                press("儲存");
                until("conflict", () -> shown(clash));
                if (server.saves.get() != 1) throw new IllegalStateException("replaced without consent");
            });
            attempt(failed, "only other settings changed", server -> {
                server.stored = workspaceOf(8, "A", 310, true);
                press("儲存");
                until("other settings", () -> shown("其他設定改過了"));
                press("再儲存一次");
                until("saved", () -> server.stored.getLong("revision") == 9);
                if (!name(server).equals("B") || server.stored.getInt("focus_minutes") != 310) throw new IllegalStateException("other settings lost");
            });
            attempt(failed, "category still used", server -> {
                server.refuse = true;
                press("儲存");
                until("used", () -> shown("分類還有活動在用"));
                press("回到草稿");
                requireDraft("B", "used category");
            });
            attempt(failed, "latest settings unreadable, then retried", server -> {
                server.stored = workspaceOf(8, "B", 270, true);
                server.brokenRead = true;
                press("儲存");
                until("read failure", () -> shown("無法載入"));
                if (field("classificationDraft").get(activity) == null) throw new IllegalStateException("draft dropped");
                server.brokenRead = false;
                press("重試");
                until("recognised", () -> shown("編輯分類與自動規則"));
            });
            attempt(failed, "typing during a slow save", server -> {
                server.holdSave = new java.util.concurrent.CountDownLatch(1);
                press("儲存");
                until("save sent", () -> server.saves.get() == 1);
                settle();
                var typed = new java.util.concurrent.atomic.AtomicBoolean();
                // Only what a person could do: a disabled field takes no input.
                onMain(() -> { var f = nameField("B"); if (f != null && f.isEnabled()) { f.setText("C"); typed.set(true); } });
                server.holdSave.countDown(); server.holdSave = null;
                until("save finished", () -> !field("busy").getBoolean(activity));
                settle(); settle();
                var kept = new java.util.concurrent.atomic.AtomicBoolean();
                onMain(() -> kept.set(nameField("C") != null));
                if (typed.get() && !kept.get()) throw new IllegalStateException("text typed while saving was lost");
            });
            attempt(failed, "cancel during a slow save", server -> {
                server.holdSave = new java.util.concurrent.CountDownLatch(1);
                press("儲存");
                until("save sent", () -> server.saves.get() == 1);
                settle();
                onMain(() -> { var b = exact("取消"); if (b != null && b.isEnabled()) b.performClick(); });
                settle();
                boolean offered = shown("放棄還沒儲存的修改？");
                server.holdSave.countDown(); server.holdSave = null;
                until("save finished", () -> !field("busy").getBoolean(activity));
                if (offered) throw new IllegalStateException("offered to discard changes already on their way");
            });
            attempt(failed, "slow save that fails", server -> {
                server.brokenSave = true;
                server.holdSave = new java.util.concurrent.CountDownLatch(1);
                press("儲存");
                until("save sent", () -> server.saves.get() == 1);
                server.holdSave.countDown(); server.holdSave = null;
                until("save finished", () -> !field("busy").getBoolean(activity));
                requireDraft("B", "failed save");
                onMain(() -> { if (!nameField("B").isEnabled() || !exact("儲存").isEnabled()) throw new IllegalStateException("editor stayed locked"); });
                server.brokenSave = false;
                press("儲存");
                until("saved", () -> server.stored.getLong("revision") == 8);
            });
        } finally {
            ui.setRotation(android.app.UiAutomation.ROTATION_FREEZE_0);
            settle();
            ui.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE);
        }
        return failed.toString();
    }

    private interface Case { void run(WorkspaceServer server) throws Exception; }
    private interface Test { boolean holds() throws Exception; }

    private void attempt(StringBuilder failed, String name, Case steps) throws Exception {
        try (var server = new WorkspaceServer(workspaceOf(7, "A", 270, true))) {
            connect(server);
            var editor = MainActivity.class.getDeclaredMethod("categoryRulesEditor", JSONObject.class, JSONObject.class, kotlin.Pair.class);
            editor.setAccessible(true);
            var draft = workspaceOf(7, "A", 270, true); var baseline = workspaceOf(7, "A", 270, true);
            onMain(() -> { try { editor.invoke(activity, draft, baseline, null); } catch (Exception e) { throw new RuntimeException(e); } });
            settle();
            onMain(() -> nameField("A").setText("B"));
            try { steps.run(server); } catch (Exception | AssertionError e) {
                failed.append("[").append(name).append(": ").append(e.getMessage()).append("] ");
                if (server.holdSave != null) server.holdSave.countDown();
                for (int i = 0; i < 40 && field("busy").getBoolean(activity); i++) settle();
                for (View window : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                    View cancel = window.findViewById(android.R.id.button2);
                    if (cancel != null) { onMain(cancel::performClick); settle(); }
                }
            }
        }
    }

    private void connect(WorkspaceServer server) throws Exception {
        var credentials = new Credentials("http://127.0.0.1:" + server.socket.getLocalPort(), "a".repeat(64));
        onMain(() -> { try { field("credentials").set(activity, credentials); } catch (Exception e) { throw new RuntimeException(e); } });
    }

    private static String name(WorkspaceServer server) throws Exception {
        return server.stored.getJSONArray("categories").getJSONObject(0).getString("name");
    }

    private void until(String what, Test test) throws Exception {
        for (int i = 0; i < 40; i++) { if (test.holds()) return; settle(); }
        throw new IllegalStateException("timed out waiting for " + what);
    }

    private boolean shown(String text) throws Exception {
        var found = new java.util.concurrent.atomic.AtomicBoolean();
        onMain(() -> {
            for (View window : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                var matches = new java.util.ArrayList<View>();
                window.findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT);
                if (matches.stream().anyMatch(View::isShown)) found.set(true);
            }
        });
        return found.get();
    }

    /** The button with exactly this label, so 儲存 never matches 試算規則（不儲存）. */
    private android.widget.Button exact(String label) {
        var matches = new java.util.ArrayList<View>();
        activity.getWindow().getDecorView().findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT);
        for (View v : matches) if (v instanceof android.widget.Button b && b.isShown() && b.getText().toString().equals(label)) return b;
        return null;
    }

    private void press(String label) throws Exception {
        onMain(() -> {
            var button = exact(label);
            if (button == null || !button.isEnabled() || !button.performClick()) throw new IllegalStateException("Cannot press " + label);
        });
    }

    /** Like runOnMainSync, but a failed check reaches this thread instead of ending the process. */
    private void onMain(Runnable steps) {
        var thrown = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        runOnMainSync(() -> { try { steps.run(); } catch (Throwable e) { thrown.set(e); } });
        if (thrown.get() != null) throw new IllegalStateException(thrown.get().getMessage(), thrown.get());
    }

    private interface Change { void run() throws Exception; }

    /** Runs a configuration change and moves [activity] to the instance Android builds for it. */
    private void rebuilt(Change change) throws Exception {
        var monitor = addMonitor(MainActivity.class.getName(), null, false);
        try {
            change.run();
            var next = waitForMonitorWithTimeout(monitor, 8000);
            if (next == null) throw new IllegalStateException("Activity was not rebuilt");
            activity = next;
        } finally { removeMonitor(monitor); }
        settle();
    }

    private void requireDraft(String typed, String after) throws Exception {
        for (int i = 0; i < 20; i++) {
            settle();
            var found = new java.util.concurrent.atomic.AtomicBoolean();
            runOnMainSync(() -> found.set(nameField(typed) != null));
            if (found.get()) return;
        }
        throw new IllegalStateException("Unsaved category name lost after " + after);
    }

    private android.widget.EditText nameField(String text) {
        var pending = new java.util.ArrayDeque<View>();
        pending.add(activity.getWindow().getDecorView());
        while (!pending.isEmpty()) {
            View view = pending.poll();
            if (view instanceof android.widget.EditText field && field.isShown() && field.getText().toString().equals(text)) return field;
            if (view instanceof android.view.ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) pending.add(group.getChildAt(i));
        }
        return null;
    }

    private View dialogButton(String title, int id) {
        for (View window : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
            var titles = new java.util.ArrayList<View>();
            window.findViewsWithText(titles, title, View.FIND_VIEWS_WITH_TEXT);
            if (!titles.isEmpty() && window.findViewById(id) != null) return window.findViewById(id);
        }
        throw new IllegalStateException("Missing dialog " + title);
    }

    private String shell(String command) throws Exception {
        try (var in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(getUiAutomation().executeShellCommand(command))) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private void captureSurfaces() throws Exception {
        Class<?> callback = kotlin.jvm.functions.Function0.class;
        kotlin.jvm.functions.Function0<kotlin.Unit> back = () -> kotlin.Unit.INSTANCE;
        for (String method : new String[]{"setup", "recordingAdvanced", "appListsPage", "helpPage"})
            surface(method, method, new Class<?>[]{});
        for (String method : new String[]{"syncHealth", "captureDiagnostics"})
            surface(method, method, new Class<?>[]{callback}, back);
        for (int i = 0; i < 3; i++)
            surface("intro" + i, "onboarding", new Class<?>[]{int.class, callback}, i, back);
        for (int i = 0; i < 4; i++)
            surface("record" + i, "autoRecordFlow", new Class<?>[]{int.class, callback}, i, back);
        if ("after".equals(args.getString("variant"))) {
            // Agreeing deletes queued captures. That must be readable without scrolling, next to the button.
            surface("record0", "autoRecordFlow", new Class<?>[]{int.class, callback}, 0, back);
            runOnMainSync(() -> {
                var notes = new java.util.ArrayList<View>();
                activity.getWindow().getDecorView().findViewsWithText(notes, "都會刪除", View.FIND_VIEWS_WITH_TEXT);
                if (notes.stream().noneMatch(v -> { var r = new android.graphics.Rect(); return v.getGlobalVisibleRect(r) && r.height() == v.getHeight(); }))
                    throw new IllegalStateException("Deletion notice hidden on the first consent page");
            });
            // The wording follows Android's permission: when it is on, recording starts with the tap.
            var notice = MainActivity.class.getDeclaredMethod("startNotice", RecordingSettings.class, boolean.class);
            notice.setAccessible(true);
            var settings = new RecordingSettings(getTargetContext());
            String waiting = (String) notice.invoke(activity, settings, false), now = (String) notice.invoke(activity, settings, true);
            if (!now.contains("立即開始記錄") || waiting.contains("立即") || !now.contains("都會刪除") || !waiting.contains("都會刪除"))
                throw new IllegalStateException("Start notice does not match the permission");
        }
        // Identical fictional apps for both picker states. Never enumerate installed packages here.
        var apps = java.util.List.of(new AppPicker.App("org.example.notes", "筆記"),
                new AppPicker.App("org.example.reader", "閱讀"));
        var picker = new java.util.concurrent.atomic.AtomicReference<android.app.AlertDialog>();
        runOnMainSync(() -> picker.set(AppPicker.INSTANCE.show(activity, apps, java.util.Set.of(),
                AppPicker.Purpose.CAPTURE, selected -> kotlin.Unit.INSTANCE)));
        settle();
        capture("picker", picker.get().getWindow().getDecorView());
        runOnMainSync(() -> {
            var input = findSearch(picker.get().getWindow().getDecorView());
            if (input == null) throw new IllegalStateException("Missing app search");
            input.setText("org.example.missing");
        });
        settle();
        capture("picker-empty", picker.get().getWindow().getDecorView());
        runOnMainSync(() -> picker.get().dismiss());
        var draft = new JSONObject().put("categories", new JSONArray()
                .put(new JSONObject().put("id", "work").put("name", "工作").put("color", "#31634f").put("role", "focus"))
                .put(new JSONObject().put("id", "unsorted").put("name", "未分類").put("color", "#575757").put("role", "neutral")))
                .put("rules", new JSONArray());
        surface("rules", "categoryRulesEditor", new Class<?>[]{JSONObject.class}, draft);
        surface("preview", "rulePreview", new Class<?>[]{JSONObject.class, callback}, draft, back);
        runOnMainSync(() -> {
            try { renderFixture(24); }
            catch (Exception e) { throw new RuntimeException(e); }
        });
        settle();
        runOnMainSync(() -> {
            try { field("timelineList").setBoolean(activity, false); renderFixture(24); }
            catch (Exception e) { throw new RuntimeException(e); }
        });
        settle();
        // The schedule opens at its remembered position. Both versions show the first cards.
        runOnMainSync(() -> {
            try { ((android.widget.ScrollView) field("scroll").get(activity)).scrollTo(0, 0); }
            catch (Exception e) { throw new RuntimeException(e); }
        });
        settle();
        capture("schedule");
        runOnMainSync(() -> {
            try { field("timelineList").setBoolean(activity, true); renderFixture(24); }
            catch (Exception e) { throw new RuntimeException(e); }
        });
        settle();
        var item = ((JSONObject) field("loaded").get(activity)).getJSONArray("cards").getJSONObject(1);
        surface("long", "cardDetail", new Class<?>[]{JSONObject.class}, item);
        surface("edit", "editCardText", new Class<?>[]{JSONObject.class}, item);
    }

    private android.widget.EditText findSearch(View view) {
        if (view instanceof android.widget.EditText input) return input;
        if (view instanceof android.view.ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) {
                var input = findSearch(group.getChildAt(i));
                if (input != null) return input;
            }
        return null;
    }

    private void capture(String name) throws Exception { capture(name, null); }

    private void capture(String name, View dialogView) throws Exception {
        String variant = args.getString("variant", "phone");
        if (!variant.matches("[a-z0-9-]{1,40}")) throw new IllegalArgumentException("Bad variant");
        final Throwable[] failure = new Throwable[1];
        runOnMainSync(() -> {
            Bitmap bitmap = null;
            try {
                View view = dialogView != null ? dialogView : ("long".equals(name) || "category".equals(name) || name.startsWith("edit"))
                        ? ((android.app.Dialog) field("activityDetail").get(activity)).getWindow().getDecorView()
                        : activity.getWindow().getDecorView();
                if (!view.isAttachedToWindow() || activity.isDestroyed()) throw new IllegalStateException("Stale fixture");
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
