package com.jizhang.assistant.capture;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import com.jizhang.assistant.core.llm.OcrLine;
import com.jizhang.assistant.core.parse.ReceiptOcr;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 仅供显式点击磁贴时调用。模型随包分发，位图不写入文件或相册。识别器单例复用，避免每次重建模型耗时十余秒。 */
public final class OfflineOcr {
    private static volatile TextRecognizer shared;
    private static ReceiptOcr glyphs;

    private OfflineOcr() {}

    private static TextRecognizer reader() {
        TextRecognizer r = shared;
        if (r == null) {
            synchronized (OfflineOcr.class) {
                r = shared;
                if (r == null) {
                    r = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
                    shared = r;
                }
            }
        }
        return r;
    }

    /** 超时后仍须等 ML Kit 完成才可回收输入。 */
    public static List<OcrLine> readLinesSync(Bitmap image) throws Exception {
        com.google.android.gms.tasks.Task<Text> task;
        try {
            task = reader().process(InputImage.fromBitmap(image, 0));
        } catch (RuntimeException | LinkageError failure) {
            image.recycle();
            throw failure;
        }
        try {
            List<OcrLine> lines = extract(Tasks.await(task, 15, TimeUnit.SECONDS));
            retryStatus(image, lines);
            return lines;
        } finally {
            if (task.isComplete()) image.recycle();
            else task.addOnCompleteListener(done -> image.recycle());
        }
    }

    private static List<OcrLine> extract(Text result) {
        List<OcrLine> out = new ArrayList<>();
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                Rect box = line.getBoundingBox();
                if (box == null) continue;
                float conf = line.getConfidence();
                out.add(new OcrLine(line.getText(), box.left, box.top, box.right, box.bottom,
                        Float.isNaN(conf) ? 0.8f : conf));
            }
        }
        return out;
    }

    /** 状态和时间在相邻两行。仅复读时间上方的一小条，不用模糊相似度猜成功与否。 */
    private static void retryStatus(Bitmap image, List<OcrLine> lines) {
        OcrLine date = null;
        for (OcrLine line : lines) {
            String text = line.text.replace(" ", "");
            if (text.matches(".*(?:退款|失败|撤销|取消|待支付|待付款|未支付|处理中|已关闭).*")) return;
            if (text.startsWith("支付时间") || text.startsWith("付款时间")) {
                if (date != null) return;
                date = line;
            }
        }
        if (date == null) return;
        int width = image.getWidth(), h = Math.max(width / 35, date.height());
        int y = date.centerY();
        OcrLine label = null;
        for (OcrLine line : lines) {
            int gap = y - line.centerY();
            if (gap < h * .7 || gap > h * 3.5) continue;
            String text = line.text.replace(" ", "");
            if (text.matches("当前状态[:：]?(?:支付成功|付款成功|对方已收款)")) return;
            if (line.left < width / 4 && text.startsWith("当前状态")) label = line;
        }
        // 用设备自身字体复核固定的两列文字；不扫描、缓存或输出其余账单内容。
        int top = Math.max(0, y - width / 6), bottom = Math.min(image.getHeight(), y - width / 48);
        if (top < bottom) {
            int[] pixels = new int[(bottom - top) * width];
            image.getPixels(pixels, 0, width, 0, top, width, bottom - top);
            if (glyphs == null) glyphs = new ReceiptOcr(new WindowReceipt.SystemFont());
            int success = glyphs.successRow(pixels, width, bottom - top);
            java.util.Arrays.fill(pixels, 0);
            if (success >= 0) {
                final int baseline = top + success;
                lines.removeIf(l -> Math.abs(l.centerY() - baseline) < width / 38);
                lines.add(new OcrLine("当前状态 支付成功", date.left, baseline - width/55,
                        width/2, baseline + width/55, 1f));
                return;
            }
        }
        int center = label != null ? label.centerY() : y - Math.round(h * 1.75f);
        int half = Math.min(y - center - h / 2, h);
        if (half < h / 2 || center < half || center + half > image.getHeight()) return;
        int left = width / 4, right = width * 9 / 10;
        int scale = Math.min(3, Math.max(1, 120 / h));
        Bitmap strip = Bitmap.createBitmap((right-left)*scale, 2*half*scale, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(strip);
        canvas.drawColor(Color.WHITE);
        canvas.drawBitmap(image, new Rect(left, center-half, right, center+half),
                new Rect(0, 0, strip.getWidth(), strip.getHeight()), new Paint(Paint.FILTER_BITMAP_FLAG));
        com.google.android.gms.tasks.Task<Text> retry = null;
        try {
            retry = reader().process(InputImage.fromBitmap(strip, 0));
            List<OcrLine> cell = extract(Tasks.await(retry, 4, TimeUnit.SECONDS));
            if (cell.size() != 1) return;
            String value = cell.get(0).text.replace(" ", "");
            if (!value.matches("支付成功|付款成功|对方已收款")) return;
            // 只替换同一状态行。原图若包含负面状态，上面已经提前返回。
            final int targetY = center;
            lines.removeIf(l -> Math.abs(l.centerY() - targetY) < h * .65);
            lines.add(new OcrLine("当前状态 " + value, date.left, center - h / 2,
                    right, center + h / 2, cell.get(0).confidence));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // 复读失败仍交由原始证据校验。
        } finally {
            if (retry == null || retry.isComplete()) strip.recycle();
            else retry.addOnCompleteListener(done -> strip.recycle());
        }
    }
}
