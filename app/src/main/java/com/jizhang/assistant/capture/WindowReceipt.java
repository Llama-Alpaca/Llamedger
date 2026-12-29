package com.jizhang.assistant.capture;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.hardware.HardwareBuffer;
import android.view.accessibility.AccessibilityNodeInfo;

import com.jizhang.assistant.App;
import com.jizhang.assistant.core.engine.PageMatcher;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.ReceiptOcr;
import com.jizhang.assistant.util.Prefs;
import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** 仅在用户明确点按后识别指定窗口，失败时禁止退回整屏截图。API 34+。 */
final class WindowReceipt {
    private static final Executor WORK = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static ReceiptOcr reader;

    private WindowReceipt() {}

    private static boolean enabled() {
        return PaymentService.connected() && Prefs.monitorEnabled(App.db())
                && App.db().getBool("manual_window_ocr", false);
    }

    private static boolean active(PaymentService service, String pkg, int window) {
        if (!enabled() || service.getSystemService(KeyguardManager.class).isKeyguardLocked()) return false;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return false;
        try {
            return root.getWindowId() == window && pkg.equals(String.valueOf(root.getPackageName()))
                    && !root.isPassword() && !root.isEditable();
        } finally { root.recycle(); }
    }

    static void scan(final PaymentService service, final String pkg, final int window) {
        if (window < 0 || !active(service, pkg, window)) {
            PaymentService.feedback("请停留在支付成功页");
            return;
        }
        if (!BUSY.compareAndSet(false, true)) { PaymentService.feedback("正在识别上一次截图"); return; }
        final long at = System.currentTimeMillis();
        final long token = LlmCapture.generation();
        WORK.execute(new Runnable() {
            public void run() {
                try {
                    if (!enabled() || !PageMatcher.needsWindow(pkg, at, App.db(), true)) {
                        BUSY.set(false);
                        PaymentService.feedback("没有待补全商户的对应扣款，未截图");
                        return;
                    }
                    service.getMainExecutor().execute(new Runnable() {
                        public void run() { capture(service, pkg, window, at, token); }
                    });
                } catch (RuntimeException error) {
                    BUSY.set(false);
                    PaymentService.feedback("无法核对近期扣款，未截图");
                }
            }
        });
    }

    private static void capture(PaymentService service, String pkg, int window, long at, long token) {
        if (token != LlmCapture.generation() || !active(service, pkg, window)) {
            BUSY.set(false);
            PaymentService.feedback("支付窗口已改变，未截图");
            return;
        }
        AccessibilityService.TakeScreenshotCallback callback = new AccessibilityService.TakeScreenshotCallback() {
            @Override public void onFailure(int error) {
                BUSY.set(false);
                PaymentService.feedback(error == 6 ? "窗口受保护，未截屏，保留原账单" : "未获得支付窗口，保留原账单");
            }

            @Override public void onSuccess(AccessibilityService.ScreenshotResult result) {
                try (HardwareBuffer buffer = result.getHardwareBuffer()) {
                    if (token != LlmCapture.generation() || !active(service, pkg, window) || (long) buffer.getWidth() * buffer.getHeight() > 10500000L) {
                        onFailure(-1);
                        return;
                    }
                    final Bitmap frame = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                    if (frame == null) { onFailure(-1); return; }
                    WORK.execute(new Runnable() {
                        public void run() {
                            try {
                                if (LlmCapture.permitted(token, false)) recognize(frame, pkg, at, token);
                            } catch (RuntimeException | OutOfMemoryError failure) {
                                PaymentService.feedback("本机识别失败，原账单保留");
                            } finally {
                                if (!frame.isRecycled()) frame.recycle();
                                BUSY.set(false);
                            }
                        }
                    });
                } catch (RuntimeException failure) { onFailure(-1); }
            }
        };
        try {
            // 编译 SDK 33。只调用 Android 14 起公开的单窗口截图 API。
            AccessibilityService.class.getMethod("takeScreenshotOfWindow", int.class, Executor.class,
                    AccessibilityService.TakeScreenshotCallback.class)
                    .invoke(service, window, service.getMainExecutor(), callback);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            callback.onFailure(-1);
        }
    }

    private static void recognize(Bitmap frame, String pkg, long at, long token) {
        Bitmap copy = frame.copy(Bitmap.Config.ARGB_8888, false);
        if (copy == null) throw new IllegalStateException();
        frame.recycle(); // 识别与联网期间无需保留硬件位图。
        if (PaymentService.hasMlKit()) {
            LlmCapture.analyze(copy, pkg, at, token);
            return;
        }
        int width = copy.getWidth(), height = copy.getHeight();
        int[] pixels = new int[width*height];
        try { copy.getPixels(pixels, 0, width, 0, 0, width, height); }
        finally { copy.recycle(); }
        try {
            if (reader == null) reader = new ReceiptOcr(new SystemFont());
            Txn evidence = reader.read(pkg, pixels, width, Math.min(height,width*3/2), at);
            if (!LlmCapture.permitted(token, false)) return;
            if (evidence != null) { Monitor.windowPage(evidence, token); return; }
            if ("com.tencent.mm".equals(pkg)) {
                java.util.List<Txn> cards = reader.readCards(pixels,width,height,at);
                if (!LlmCapture.permitted(token, false)) return;
                if (!cards.isEmpty()) { Monitor.cards(cards,true,true,token); return; }
                if (reader.cardStage()!=ReceiptOcr.CardStage.HEADER) {
                    PaymentService.feedback(reader.cardStage().message);
                    return;
                }
            }
            PaymentService.feedback("截图未读清店名、金额或时间，请打开单笔账单详情重试");
        } finally { Arrays.fill(pixels, 0); }
    }

    static final class SystemFont implements ReceiptOcr.Font {
        private final Bitmap bitmap = Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888);
        private final Canvas canvas = new Canvas(bitmap);
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        SystemFont() {
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setColor(Color.BLACK);
        }
        public void draw(char ch, int size, int[] argb) {
            canvas.drawColor(Color.WHITE);
            paint.setTextSize(size);
            canvas.drawText(String.valueOf(ch), 32, 32 + size * .39f, paint);
            bitmap.getPixels(argb, 0, 64, 0, 0, 64, 64);
        }
    }
}
