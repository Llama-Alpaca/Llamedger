package com.jizhang.assistant.capture;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import com.jizhang.assistant.App;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.PaymentPage;
import com.jizhang.assistant.core.parse.WechatPage;
import com.jizhang.assistant.util.Prefs;
import java.util.ArrayList;
import java.util.List;

/** 可选的支付结果页补全。无文本输入、点击、滚动或定时截屏。 */
public final class PaymentService extends AccessibilityService {
    private static volatile PaymentService current;
    private final Handler main = new Handler(Looper.getMainLooper());
    // 只记录状态，不持久化店名、金额、窗口内容或截图。
    private static volatile String autoStatus = "暂无记录", manualStatus = "暂无记录";
    public static String status() { return "自动补全 · " + autoStatus + "\n手动补全 · " + manualStatus; }
    private static String timestamp(String message) {
        return android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis()) + "  " + message;
    }
    static void mark(String message) {
        autoStatus = timestamp(message);
    }
    private boolean pending;
    private int last;
    private long lastAt;

    public static boolean connected() { return current != null; }

    public static boolean listed(Context context) {
        ComponentName service = new ComponentName(context, PaymentService.class);
        try {
            String names = Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (names != null) {
                for (String name : names.split(":")) {
                    if (service.equals(ComponentName.unflattenFromString(name.trim()))) return true;
                }
            }
        } catch (SecurityException unavailable) {
            // 系统可能不允许查询，仍可由用户打开设置核对。
        }
        return false;
    }

    public static String state(Context context) {
        return connected() ? "已连接" : listed(context) ? "已开启但未连接" : "未连接";
    }
    public static boolean hasMlKit() {
        try { Class.forName("com.jizhang.assistant.capture.OfflineOcr"); return true; }
        catch (ClassNotFoundException | LinkageError e) { return false; }
    }
    static void feedback(final String text) {
        manualStatus = timestamp(text);
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            public void run() { Toast.makeText(App.get(), text, Toast.LENGTH_SHORT).show(); }
        });
    }

    @Override protected void onServiceConnected() { current = this; }
    @Override public boolean onUnbind(Intent intent) {
        current = null;
        LlmCapture.invalidate();
        main.removeCallbacksAndMessages(null);
        Monitor.clearPage();
        return super.onUnbind(intent);
    }
    @Override public void onInterrupt() {
        LlmCapture.invalidate();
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
        if (s == null) {
            feedback(listed(App.get()) ? "服务已开启但未连接，请在羊驼记账设置中检查支付页补全"
                    : "请在羊驼记账设置中开启支付页补全");
            return;
        }
        final long requestToken = LlmCapture.generation();
        if (Build.VERSION.SDK_INT < 31 || !s.performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)) {
            feedback("请收起控制中心，返回支付成功页");
        }
        // 只在控制中心尚未收起时重试。新系统 600 + 9×250，旧系统 1700 + 5×250。
        s.main.postDelayed(new Runnable() {
            private int retries = Build.VERSION.SDK_INT >= 31 ? 9 : 5;
            public void run() {
                if (current != s || requestToken != LlmCapture.generation()) return;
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
            if (manual) feedback("请停留在支付成功页、微信支付卡片或账单详情页");
            return;
        }
        String pkg = root.getPackageName().toString();
        int windowId = root.getWindowId();
        List<String> lines = new ArrayList<>();
        try {
            if (!manual && !successMarker(root, "支付成功") && !successMarker(root, "付款成功")) {
                // 只有微信支付服务页同时出现标题、底栏和详情入口时才读取卡片。
                if (!"com.tencent.mm".equals(pkg) || !successMarker(root, "微信支付")
                        || !(successMarker(root, "我的账单") || successMarker(root, "支付服务"))
                        || !(successMarker(root, "交易详情") || successMarker(root, "账单详情"))) {
                    if (root.getChildCount() == 0) mark("窗口未提供支付文字，可手动补全");
                    return;
                }
            }
            if (!read(root, lines, new int[]{120}, 0, pkg)) {
                if (manual) feedback("为保护隐私，已跳过输入页面或复杂页面");
                return;
            }
        } finally { root.recycle(); }
        long now = System.currentTimeMillis();
        if ("com.tencent.mm".equals(pkg)) {
            if (WechatPage.isFeed(lines)) {
                List<Txn> cards = WechatPage.cards(lines, now);
                if (!cards.isEmpty()) Monitor.cards(cards, manual);
                else if (manual && Build.VERSION.SDK_INT >= 34 && App.db().getBool("manual_window_ocr",false))
                    WindowReceipt.scan(this,pkg,windowId);
                else if (manual) feedback("卡片文字不完整，请打开账单详情或在设置开启截图识别");
                else mark("未读取到完整的微信支付卡片");
                return;
            }
            if (manual) {
                WechatPage.Return returned = WechatPage.refund(lines, now);
                if (returned != null) {
                    Monitor.returnPage(returned);
                    return;
                }
            }
        }
        Txn page = PaymentPage.parse(pkg, lines, now);
        if (page == null && manual && Build.VERSION.SDK_INT >= 34
                && App.db().getBool("manual_window_ocr", false)) {
            if (!PaymentPage.canTryImage(lines)) {
                feedback("当前页面不适合截图补全，原账单保留");
                return;
            }
            manualStatus = timestamp("页面文字不足，正在识别当前窗口");
            WindowReceipt.scan(this, pkg, windowId);
            return;
        }
        if (page == null) {
            if (manual) feedback(Build.VERSION.SDK_INT >= 34
                    ? "页面文字不足。请在羊驼设置中开启「手动补全时允许截图识别」"
                    : "页面未提供完整文字，请打开单笔账单详情再试");
            else mark("未读到明确的支付金额与商户");
            return;
        }
        int key = (pkg + page.amountCents + page.merchant + page.note
                + (page.occurredAt == page.createdAt ? "" : String.valueOf(page.occurredAt))).hashCode();
        if (!manual && key == last && page.createdAt - lastAt < 90000) return;
        if (!manual) {
            last = key;
            lastAt = page.createdAt;
        }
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
