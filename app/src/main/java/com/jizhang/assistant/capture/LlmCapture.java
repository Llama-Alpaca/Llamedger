package com.jizhang.assistant.capture;

import android.graphics.Bitmap;
import com.jizhang.assistant.App;
import com.jizhang.assistant.core.engine.PageMatcher;
import com.jizhang.assistant.core.llm.CardSegmenter;
import com.jizhang.assistant.core.llm.LlmOutcome;
import com.jizhang.assistant.core.llm.LlmProtocol;
import com.jizhang.assistant.core.llm.OcrLine;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.PaymentPage;
import com.jizhang.assistant.util.Prefs;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** 两个模型版本共用同一次手动截图。只有无法确定的店名才进入云端模块。 */
public final class LlmCapture {
    private static final AtomicLong SESSION = new AtomicLong();
    private static volatile Boolean moduleAvailable;

    private LlmCapture() {}

    public static boolean moduleAvailable() {
        Boolean cached = moduleAvailable;
        if (cached != null) return cached;
        boolean ok = false;
        try {
            Class.forName("com.jizhang.assistant.capture.OfflineOcr");
            Class.forName("com.jizhang.assistant.capture.LlmBridge");
            ok = true;
        } catch (ClassNotFoundException | LinkageError ignored) {}
        moduleAvailable = ok;
        return ok;
    }

    public static boolean enabled() {
        return App.db().getBool("llm_enabled", false) && moduleAvailable();
    }

    public static void invalidate() { SESSION.incrementAndGet(); }
    static long generation() { return SESSION.get(); }

    static boolean permitted(long token, boolean cloud) {
        return token == generation() && PaymentService.connected() && Prefs.monitorEnabled(App.db())
                && App.db().getBool("manual_window_ocr", false) && (!cloud || enabled())
                && token == generation();
    }

    @SuppressWarnings("unchecked")
    static void analyze(Bitmap image, String pkg, long at, long token) {
        int width = image.getWidth(), height = image.getHeight();
        List<OcrLine> lines;
        try {
            lines = (List<OcrLine>) Class.forName("com.jizhang.assistant.capture.OfflineOcr")
                    .getMethod("readLinesSync", Bitmap.class).invoke(null, image);
        } catch (ReflectiveOperationException | LinkageError failure) {
            if (!(failure instanceof java.lang.reflect.InvocationTargetException)) image.recycle();
            PaymentService.feedback("本机文字识别失败，请稍后重试");
            return;
        }
        if (!permitted(token, false)) return;
        CardSegmenter.Diagnosis diagnosis = new CardSegmenter.Diagnosis();
        List<CardSegmenter.Block> blocks = CardSegmenter.segment(lines, width, height, at, diagnosis);
        if (blocks.isEmpty()) {
            List<String> fields = new ArrayList<>();
            boolean complex = false, refund = false, summary = false;
            for (OcrLine line : lines) {
                fields.add(line.text);
                String compact = line.text.replace(" ", "");
                refund |= compact.matches(".*(?:退款到账通知|退款发起通知|已全额退款|过期已退还|退款记录|退款金额).*");
                summary |= compact.matches(".*(?:记账日报|昨日支出|昨日入账).*");
                complex |= line.text.replace(" ", "").matches(".*(?:使用.+支|支付时间|付款时间|医保|统筹|个人账户|现金支付|实际扣款|我的账单|支付服务).*");
            }
            Txn simple = complex || refund || summary ? null : PaymentPage.parse(pkg, fields, at);
            if (simple != null) Monitor.windowPage(simple, token);
            else if (refund) PaymentService.feedback("发现退款信息，未按消费补全");
            else if (summary) PaymentService.feedback("日报汇总不用于补账，请显示完整的付款卡片");
            else PaymentService.feedback(diagnosis.hint);
            return;
        }
        if (!blocks.get(0).detail && !"com.tencent.mm".equals(pkg)) {
            PaymentService.feedback("请打开单笔账单详情");
            return;
        }
        List<CardSegmenter.Block> pending = new ArrayList<>();
        LlmOutcome result = LlmProtocol.local(pkg, blocks, at, pending);
        boolean cloud = false;
        String hint = LlmProtocol.skippedHint(blocks, at);
        if (!pending.isEmpty() && permitted(token, true)) {
            // 页面上其他消费可能与待补全流水无关，联网之前先单独预检。
            for (java.util.Iterator<CardSegmenter.Block> it = pending.iterator(); it.hasNext();) {
                CardSegmenter.Block block = it.next();
                LlmOutcome.Entry preview = LlmProtocol.preview(block);
                if (preview == null || !PageMatcher.canComplete(Monitor.evidenceOf(pkg, preview, at),
                        block.detail, System.currentTimeMillis(), App.db())) it.remove();
            }
            if (pending.isEmpty()) hint = "未匹配到唯一待补全扣款，未联网";
            else try {
                LlmOutcome extra = (LlmOutcome) Class.forName("com.jizhang.assistant.capture.LlmBridge")
                        .getMethod("recognize", String.class, List.class, long.class).invoke(null, pkg, pending, token);
                if (!permitted(token, true)) return;
                cloud = !extra.entries.isEmpty();
                result.entries.addAll(extra.entries);
                hint = "模型未确认候选商户，原账单保留";
            } catch (ReflectiveOperationException | LinkageError error) {
                hint = "云端未完成，请在大模型设置中测试连接";
            }
        } else if (!pending.isEmpty()) {
            hint = "店名前缀不清楚，请打开单笔详情重试";
        }
        if (!permitted(token, cloud)) return;
        if (result.entries.isEmpty()) PaymentService.feedback(hint);
        else Monitor.llmOutcome(result, at, token, cloud);
    }
}
