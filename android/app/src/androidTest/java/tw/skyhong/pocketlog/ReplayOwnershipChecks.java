package tw.skyhong.pocketlog;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.SeekBar;
import java.util.List;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;

/** Synthetic-only emulator lifecycle checks; uses real production dialog/task ownership. */
final class ReplayOwnershipChecks {
    private final Instrumentation test;
    private final Bundle args;
    private Activity activity;
    ReplayOwnershipChecks(Instrumentation test, Bundle args) { this.test=test; this.args=args; }
    void run() throws Exception {
        if (!java.util.Set.of("ranchu","goldfish").contains(android.os.Build.HARDWARE)) throw new IllegalStateException("Disposable emulator required");
        if (new CredentialStore(test.getTargetContext()).load()!=null) throw new IllegalStateException("Refusing a connected installation");
        RecordingSettings settings = new RecordingSettings(test.getTargetContext());
        boolean protection = settings.getProtectAppScreen();
        settings.setProtectAppScreen(true);
        try {
            activity=test.startActivitySync(new Intent(test.getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            settle();
            new ReplayContinuationCheck(test, activity).run();
            Bitmap first=syntheticBitmap();
            first.eraseColor(Color.BLUE);
            show(first); settle();
            ReplayPlayer preview=preview();
            if(!imageAttached(preview)) throw new IllegalStateException("Reader did not load fixture");
            checkScrubbing(preview);
            capture(preview,"viewer");
            test.runOnMainSync(preview::dismiss); test.waitForIdleSync();
            if(imageAttached(preview) || preview()!=null) throw new IllegalStateException("Dismiss did not release bitmap/dialog");
            Bitmap second=syntheticBitmap(); show(second); settle();
            ReplayPlayer oldDialog=preview();
            test.runOnMainSync(()->find(oldDialog.getWindow().getDecorView(), android.widget.ImageButton.class, "查看畫面資訊").performClick());settle();
            test.runOnMainSync(()->{
                for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                    Button delete = find(root, Button.class, "刪除這張回放畫面");
                    if (delete == null) continue;
                    if (!(root.getLayoutParams() instanceof WindowManager.LayoutParams p) ||
                        (p.flags & WindowManager.LayoutParams.FLAG_SECURE) == 0) throw new IllegalStateException("Insecure picture details");
                    if (delete.isEnabled() && delete.performClick()) return;
                }
                throw new IllegalStateException("Missing delete action in picture details");
            });settle();
            final View[] confirm={null};test.runOnMainSync(()->{
                for(View root:android.view.inspector.WindowInspector.getGlobalWindowViews())if(root!=activity.getWindow().getDecorView()&&root!=oldDialog.getWindow().getDecorView()&&root.isShown())confirm[0]=root;
                if(confirm[0]==null||!(confirm[0].getLayoutParams() instanceof WindowManager.LayoutParams p)||(p.flags&WindowManager.LayoutParams.FLAG_SECURE)==0)throw new IllegalStateException("Secure confirmation absent");
            });
            Instrumentation.ActivityMonitor monitor=test.addMonitor(MainActivity.class.getName(),null,false);
            test.runOnMainSync(activity::recreate);
            Activity next=test.waitForMonitorWithTimeout(monitor,10000);test.removeMonitor(monitor);
            if(next==null) throw new IllegalStateException("Activity not recreated");
            activity=next;settle();
            if(oldDialog.isShowing() || imageAttached(oldDialog) || preview()!=null) throw new IllegalStateException("Recreation leaked owned replay media");
            if(confirm[0].isAttachedToWindow())throw new IllegalStateException("Recreation leaked confirmation window");

            CountDownLatch started=new CountDownLatch(1), release=new CountDownLatch(1), disposed=new CountDownLatch(1);
            AtomicBoolean delivered=new AtomicBoolean(false);
            Function0<Bitmap> work=()-> { started.countDown();try { if(!release.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("Response gate timed out"); } catch(InterruptedException e) { throw new RuntimeException(e); }return syntheticBitmap(); };
            Function1<Bitmap,Unit> discard=bitmap->{ bitmap.recycle(); if(!bitmap.isRecycled()) throw new IllegalStateException("Bitmap retained");disposed.countDown();return Unit.INSTANCE; };
            Function1<Bitmap,Unit> done=bitmap->{delivered.set(true);bitmap.recycle();return Unit.INSTANCE;};
            Method task=MainActivity.class.getDeclaredMethod("task",String.class,Function0.class,Function1.class,Function1.class,Function1.class);task.setAccessible(true);
            Activity finishing=activity;
            test.runOnMainSync(()->{try {task.invoke(finishing,"合成圖片回應等待中…",work,null,discard,done);}catch(Exception e){throw new RuntimeException(e);}});
            if(!started.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("Worker not started");
            test.runOnMainSync(finishing::finish);test.waitForIdleSync();
            release.countDown();
            if(!disposed.await(5,TimeUnit.SECONDS) || delivered.get()) throw new IllegalStateException("Undelivered result was not discarded");
        } finally { if(activity!=null) test.runOnMainSync(activity::finish); settings.setProtectAppScreen(protection); }
    }
    private Bitmap syntheticBitmap() {
        Bitmap b=Bitmap.createBitmap(320,480,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(b);c.drawColor(Color.rgb(238,243,233));
        Paint p=new Paint();p.setColor(Color.rgb(52,91,67));p.setTextSize(18);c.drawText("Synthetic replay fixture",20,60,p);c.drawText("No personal data",20,100,p);return b;
    }
    private void show(Bitmap bitmap) throws Exception {
        Method method = MainActivity.class.getDeclaredMethod("openReplay", ReplayPlayer.class);
        method.setAccessible(true);
        test.runOnMainSync(() -> {
            long base = 1_700_000_000_000L;
            ReplayFrame oldest = new ReplayFrame("oldest", base, "09:41", "Synthetic notes", edge -> syntheticBitmap());
            ReplayFrame missing = new ReplayFrame("missing", base + 180_000, "09:44", "Synthetic notes", edge -> null);
            ReplayFrame frame = new ReplayFrame("fixture", base + 240_000, "09:45", "Synthetic notes", edge -> bitmap);
            ReplayPlayer player = new ReplayPlayer(activity, "合成資料", () -> true,
                    (poster, partial) -> List.of(oldest, missing, frame), "無回放", null, null, false, ReplaySpeed.NORMAL,
                    ignored -> Unit.INSTANCE, null, 0L, null, null, null, 1, () -> Unit.INSTANCE, null, null, new ReplayCache(), null);
            try { method.invoke(activity, player); } catch (Exception e) { throw new RuntimeException(e); }
        });
    }
    private void checkScrubbing(ReplayPlayer dialog) throws Exception {
        View root = dialog.getWindow().getDecorView();
        SeekBar bar = find(root, SeekBar.class, null);
        ScreenshotCanvas canvas = find(root, ScreenshotCanvas.class, null);
        int[] track = new int[3];
        test.runOnMainSync(() -> {
            if (!bar.isEnabled() || bar.getMax() != 3000 || bar.getProgress() != 0)
                throw new IllegalStateException("Player did not open at the oldest moment with the full range");
            int[] pos = new int[2];
            bar.getLocationOnScreen(pos);
            track[0] = pos[0] + bar.getPaddingLeft();
            track[1] = pos[0] + bar.getWidth() - bar.getPaddingRight();
            track[2] = pos[1] + bar.getHeight() / 2;
        });
        long start = SystemClock.uptimeMillis();
        touch(start, MotionEvent.ACTION_DOWN, track[0], track[2]);
        // Move across several display frames, as a finger does. A single synchronous move
        // can be coalesced with the down event before the seek bar starts tracking.
        for (int step = 1; step <= 6; step++) {
            SystemClock.sleep(20);
            touch(start, MotionEvent.ACTION_MOVE, track[0] + step * (track[1] - track[0]) / 12, track[2]);
        }
        settle();
        test.runOnMainSync(() -> {
            if (bar.getProgress() < 1000 || bar.getProgress() >= 2000)
                throw new IllegalStateException("Drag missed the middle of the seek bar: " + bar.getProgress());
            if (canvas.getDrawable() != null)
                throw new IllegalStateException("Missing moment kept stale pixels");
        });
        touch(start, MotionEvent.ACTION_MOVE, track[1], track[2]);
        settle();
        test.runOnMainSync(() -> {
            if (bar.getProgress() < 2000 || !imageAttached(dialog) ||
                    ((android.graphics.drawable.BitmapDrawable) canvas.getDrawable()).getBitmap().getPixel(0, 0) != Color.BLUE)
                throw new IllegalStateException("Dragging did not preview the blue last moment before release");
        });
        touch(start, MotionEvent.ACTION_UP, track[1], track[2]);
        touch(start = SystemClock.uptimeMillis(), MotionEvent.ACTION_DOWN, track[0], track[2]);
        touch(start, MotionEvent.ACTION_UP, track[0], track[2]);
        settle();
        test.runOnMainSync(() -> {
            if (bar.getProgress() >= 1000 || !imageAttached(dialog) ||
                    ((android.graphics.drawable.BitmapDrawable) canvas.getDrawable()).getBitmap().getPixel(0, 0) == Color.BLUE)
                throw new IllegalStateException("Tap to seek did not restore the first moment");
        });
    }
    private void touch(long down, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try { test.sendPointerSync(event); } finally { event.recycle(); }
    }
    private static <T extends View> T find(View root, Class<T> type, String label) {
        if (type.isInstance(root) && (label == null || label.equals(root.getContentDescription()))) return type.cast(root);
        if (root instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            T match = find(group.getChildAt(i), type, label);
            if (match != null) return match;
        }
        return null;
    }
    private boolean imageAttached(Dialog dialog) {
        return find(dialog.getWindow().getDecorView(), ScreenshotCanvas.class, null).getDrawable() != null;
    }
    private ReplayPlayer preview() throws Exception {
        Field f = MainActivity.class.getDeclaredField("replayDialog");
        f.setAccessible(true);
        return (ReplayPlayer) f.get(activity);
    }
    private void settle() throws Exception { test.waitForIdleSync();Thread.sleep(300);test.waitForIdleSync(); }
    private void capture(Dialog preview,String name) throws Exception {
        String variant=args.getString("variant","phone");if(!variant.matches("[a-z0-9-]{1,40}"))throw new IllegalArgumentException("Bad variant");
        File folder=new File(test.getTargetContext().getExternalFilesDir(null),"ux-replay");if(!folder.isDirectory()&&!folder.mkdirs())throw new IllegalStateException("No snapshot directory");
        test.runOnMainSync(()-> {
            if((preview.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)==0)throw new IllegalStateException("Secure dialog flag missing");
            View view=preview.getWindow().getDecorView();Bitmap out=Bitmap.createBitmap(view.getWidth(),view.getHeight(),Bitmap.Config.ARGB_8888);
            try(FileOutputStream stream=new FileOutputStream(new File(folder,variant+"-"+name+".png"))) { view.draw(new Canvas(out));if(!out.compress(Bitmap.CompressFormat.PNG,100,stream))throw new IllegalStateException("PNG failure"); }catch(Exception e){throw new RuntimeException(e);}finally{out.recycle();}
        });
    }
}
