package com.jizhang.assistant.capture;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import com.jizhang.assistant.App;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.PaymentPage;
import com.jizhang.assistant.util.Prefs;
import java.util.ArrayList;
import java.util.List;

/** 可选的支付结果页补全。无文本输入、点击、滚动或定时截屏。 */
public final class PaymentService extends AccessibilityService {
    private static volatile PaymentService current;
    private final Handler main = new Handler(Looper.getMainLooper());
    // 只记录状态，不持久化店名、金额、窗口内容或截图。
    private static volatile String status = "本次启动尚无补全结果";
    public static String status() { return status; }
    static void mark(String message) {
        status = android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis()) + "  " + message;
    }
    private boolean pending;
    private int last;
    private long lastAt;

    public static boolean connected() { return current != null; }
    public static boolean hasMlKit() {
        try { Class.forName("com.jizhang.assistant.capture.OfflineOcr"); return true; }
        catch (ClassNotFoundException e) { return false; }
    }
    static void feedback(final String text) {
        mark(text);
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            public void run() { Toast.makeText(App.get(), text, Toast.LENGTH_SHORT).show(); }
        });
    }

    @Override protected void onServiceConnected() { current = this; }
    @Override public boolean onUnbind(Intent intent) {
        current = null;
        main.removeCallbacksAndMessages(null);
        Monitor.clearPage();
        return super.onUnbind(intent);
    }
    @Override public void onInterrupt() {
        main.removeCallbacksAndMessages(null);
        pending = false;
        Monitor.clearPage();
    }

    private static boolean allowed(CharSequence pkg) {
        return "com.tencent.mm".contentEquals(pkg == null ? "" : pkg)
                || "com.eg.android.AlipayGphone".contentEquals(pkg == null ? "" : pkg);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (pending || event == null || !allowed(event.getPackageName())) return;
        pending = true;
        main.postDelayed(new Runnable() {
            public void run() {
                pending = false;
                if (App.db().getBool("auto_page", true)) inspect(false);
            }
        }, 280);
    }

    static void request() {
        final PaymentService s = current;
        if (s == null) { feedback("请在羊驼记账设置中开启支付页补全"); return; }
        if (Build.VERSION.SDK_INT < 31 || !s.performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)) {
            feedback("请收起控制中心，返回支付成功页");
        }
        s.main.postDelayed(new Runnable() {
            private int retries = 3;
            public void run() {
                if (current != s) return;
                AccessibilityNodeInfo active = s.getRootInActiveWindow();
                boolean ready = active != null && allowed(active.getPackageName());
                if (active != null) active.recycle();
                // 部分系统收起控制中心的动画结束后才切换焦点。
                if (!ready && retries-- > 0) s.main.postDelayed(this, 250);
                else s.inspect(true);
            }
        }, Build.VERSION.SDK_INT >= 31 ? 600 : 1700);
    }

    private static boolean successMarker(AccessibilityNodeInfo root, String marker) {
        List<AccessibilityNodeInfo> found = root.findAccessibilityNodeInfosByText(marker);
        if (found == null) return false;
        boolean visible = false;
        for (AccessibilityNodeInfo node : found) {
            visible |= node.isVisibleToUser();
            node.recycle();
        }
        return visible;
    }

    private void inspect(boolean manual) {
        if (getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) return;
        if (!Prefs.monitorEnabled(App.db())) {
            if (manual) feedback("自动记账已关闭");
            return;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !allowed(root.getPackageName())) {
            if (root != null) root.recycle();
            if (manual) feedback("请停留在微信或支付宝的支付成功页");
            return;
        }
        String pkg = root.getPackageName().toString();
        int windowId = root.getWindowId();
        List<String> lines = new ArrayList<>();
        try {
            if (!manual && !successMarker(root, "支付成功") && !successMarker(root, "付款成功")) return;
            if (!read(root, lines, new int[]{120}, 0, pkg)) {
                if (manual) feedback("为保护隐私，已跳过输入页面或复杂页面");
                return;
            }
        } finally { root.recycle(); }
        Txn page = PaymentPage.parse(pkg, lines, System.currentTimeMillis());
        if (page == null && manual && Build.VERSION.SDK_INT >= 34
                && App.db().getBool("manual_window_ocr", false)) {
            mark("页面文字不足，正在识别当前窗口");
            WindowReceipt.scan(this, pkg, windowId);
            return;
        }
        if (page == null) {
            mark("未读到明确的支付金额与商户");
            if (manual) feedback("未读到明确的支付金额与商户，原账单保留");
            return;
        }
        int key = (pkg + page.amountCents + page.merchant + page.note).hashCode();
        if (!manual && key == last && page.createdAt - lastAt < 90000) return;
        last = key;
        lastAt = page.createdAt;
        Monitor.page(page, manual);
    }

    private boolean read(AccessibilityNodeInfo node, List<String> out, int[] budget, int depth, String pkg) {
        if (--budget[0] < 0 || depth > 24 || node.isPassword() || node.isEditable()) return false;
        if (node.getPackageName() != null && !pkg.contentEquals(node.getPackageName())) return false;
        if (node.isVisibleToUser()) {
            CharSequence value = node.getText();
            if (value == null && node.getChildCount() == 0) value = node.getContentDescription();
            if (value != null && value.length() > 0) {
                if (value.length() > 160) return false;
                out.add(value.toString());
            }
        }
        for (int i = 0; i < node.getChildCount(); ++i) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { if (!read(child, out, budget, depth + 1, pkg)) return false; }
            finally { child.recycle(); }
        }
        return true;
    }
}
