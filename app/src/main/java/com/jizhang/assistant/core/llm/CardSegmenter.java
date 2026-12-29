package com.jizhang.assistant.core.llm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/** 按坐标把整屏 OCR 行切成互不串行、各自带时间标签的单卡片块。纯本地规则，只做结构切分，不做语义猜测。 */
public final class CardSegmenter {
    static final Pattern METHOD = Pattern.compile("^使用.{1,40}支(?:付)?$");
    static final Pattern MONEY = Pattern.compile("(?:[-−－][¥￥]?|[¥￥*])?([0-9]{1,8}\\.\\d{2})元?");
    private static final Pattern NAV = Pattern.compile("^(我的账单|支付服务[。．.]{0,1}|优[惠裏][。．.]{0,1}|本服务由财付通提供|主页)$");

    public static final class Block {
        public final int id;
        public final boolean detail;
        public final String timeText;
        public final long occurredAt;
        public final List<String> lines;
        public final boolean timeVisible;

        public Block(int id, boolean detail, String timeText, long occurredAt, List<String> lines) {
            this(id, detail, timeText, occurredAt, lines, timeText != null);
        }

        public Block(int id, boolean detail, String timeText, long occurredAt, List<String> lines, boolean timeVisible) {
            this.id = id;
            this.detail = detail;
            this.timeText = timeText;
            this.occurredAt = occurredAt;
            this.lines = lines;
            this.timeVisible = timeVisible;
        }
    }

    private static final class Row {
        final List<OcrLine> parts = new ArrayList<>();
        String text;
        int left, top, right, bottom;
        Row(OcrLine l) {
            left = l.left; top = l.top; right = l.right; bottom = l.bottom;
            rebuild(l);
        }
        int centerY() { return (top + bottom) / 2; }
        int height() { return Math.max(1, bottom - top); }
        void rebuild(OcrLine l) {
            parts.add(l);
            top = Math.min(top, l.top); bottom = Math.max(bottom, l.bottom);
            left = Math.min(left, l.left); right = Math.max(right, l.right);
            java.util.Collections.sort(parts, new Comparator<OcrLine>() {
                public int compare(OcrLine a, OcrLine b) { return Integer.compare(a.left, b.left); }
            });
            StringBuilder sb = new StringBuilder();
            for (OcrLine p : parts) {
                String t = p.text.trim();
                if (t.isEmpty()) continue;
                if (sb.length() > 0) sb.append(' ');
                sb.append(t);
            }
            text = sb.toString();
        }
    }

    private CardSegmenter() {}

    public static List<Block> segment(List<OcrLine> raw, int width, int height, long now) {
        return segment(raw, width, height, now, new Diagnosis());
    }

    // 只向诊断页传递字段名称，不能带出 OCR 原文。
    public static final class Diagnosis {
        public String hint = "未确认单笔扣款，请露出店名、付款方式、金额和时间";
    }

    public static List<Block> segment(List<OcrLine> raw, int width, int height, long now, Diagnosis diagnosis) {
        List<Block> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        int w = width > 0 ? width : 1080, h = height > 0 ? height : 2400;

        List<OcrLine> visible = new ArrayList<>();
        for (OcrLine l : raw) {
            if (l == null || l.text == null || l.text.trim().isEmpty()) continue;
            if (l.centerY() < h * 0.04f || l.centerY() > h * 0.95f) continue;
            if (l.text.length() > 160) continue;
            visible.add(l);
        }
        java.util.Collections.sort(visible, new Comparator<OcrLine>() {
            public int compare(OcrLine a, OcrLine b) {
                return a.top != b.top ? Integer.compare(a.top, b.top) : Integer.compare(a.left, b.left);
            }
        });

        List<Row> rows = new ArrayList<>();
        for (OcrLine l : visible) {
            Row target = null;
            for (int i = rows.size() - 1; i >= 0; i--) {
                Row r = rows.get(i);
                if (Math.abs(r.centerY() - l.centerY()) <= Math.min(r.height(), l.height()) * 0.6) {
                    target = r;
                    break;
                }
            }
            if (target != null) target.rebuild(l);
            else rows.add(new Row(l));
        }
        java.util.Collections.sort(rows, new Comparator<Row>() {
            public int compare(Row a, Row b) {
                return a.top != b.top ? Integer.compare(a.top, b.top) : Integer.compare(a.left, b.left);
            }
        });

        List<String> all = new ArrayList<>();
        String timeRaw = null;
        boolean success = false, method = false, feed = false;
        for (Row r : rows) {
            String s = cleanNoise(r.text);
            if (s.isEmpty() || NAV.matcher(s).matches()) continue;
            // 粗体负号常与一字、长横线混淆。仅修正整行金额前的单个符号。
            s = s.replaceFirst("^[一—–﹣‒](?=\\s*[¥￥]?\\s*\\d{1,8}\\.\\d{2}$)", "-");
            // 左侧灰色标签易误读，右栏必须是独立且完整的成功状态。
            if (r.parts.size() == 2 && r.parts.get(0).left < w * .25f && r.parts.get(1).left >= w * .25f) {
                String label = r.parts.get(0).text.replace(" ", "");
                String value = r.parts.get(1).text.replace(" ", "");
                if (label.matches("当前.{1,2}|.{1,2}状态|当.状.") && value.matches("支付成功|付款成功|对方已收款"))
                    s = "当前状态 " + value;
            }
            all.add(s);
            String compact = s.replace(" ", "");
            if (compact.matches("(?:支付|付款)时间.*")) {
                if (timeRaw != null) {
                    diagnosis.hint = "检测到多个付款时间，请只显示一笔交易";
                    return out;
                }
                timeRaw = compact;
            }
            success |= compact.matches("(?:当前状态:?)?(?:支付成功|付款成功|对方已收款)");
            method |= compact.matches("(?:支付|付款)[方万]式.*");
            feed |= METHOD.matcher(compact).matches();
        }
        if (all.isEmpty()) return out;
        if (!feed && timeRaw == null && (success || method))
            diagnosis.hint = "未读清支付时间，请显示完整日期和时间";
        if (timeRaw != null && !feed) {
            long at = DateNormalizer.resolve(timeRaw, now);
            if (success && method && at > 0 && timeRaw.contains("月") && timeRaw.contains("日")) {
                Block block = new Block(1, true, timeRaw, at, all);
                if (ReceiptFacts.read(block) != null) out.add(block);
                else {
                    int prices = 0;
                    boolean signed = false;
                    int priceAt = -1;
                    for (int i = 0; i < all.size(); i++) {
                        String value = all.get(i).replace(" ", "");
                        if (!MONEY.matcher(value).matches()) continue;
                        prices++;
                        priceAt = i;
                        signed |= value.matches("[-−－¥￥].*");
                    }
                    if (prices == 0) diagnosis.hint = "未读清付款金额，请显示完整金额和小数点";
                    else if (prices > 1) diagnosis.hint = "出现多个金额，无法确认实际扣款";
                    else if (!signed) diagnosis.hint = "未读清金额前的负号或货币符号";
                    else if (com.jizhang.assistant.core.parse.PaymentPage.detailTitle(all, priceAt) == null)
                        diagnosis.hint = "未读清金额旁的商户名，请同时显示店名与支付状态";
                    else diagnosis.hint = "商户或扣款信息存在歧义，原账单保留";
                }
            } else if (!success) diagnosis.hint = !method ? "未确认支付状态与付款方式"
                    : "未确认支付成功，请显示当前状态";
            else if (!method) diagnosis.hint = "未读清支付方式，请显示支付方式一栏";
            else diagnosis.hint = "支付时间不完整，请同时显示日期和时分";
            return out;
        }

        // 卡片流：时间气泡在每张卡片上方。以相邻气泡为界切分，各块只拿自己上方那个气泡的时间。
        List<Integer> bubbles = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            String stamp = DateNormalizer.extractStamp(r.text);
            if (stamp == null || !cleanNoise(r.text).replace(" ", "")
                    .equals(cleanNoise(stamp).replace(" ", ""))) continue;
            double cx = (r.left + r.right) / 2.0;
            boolean centered = Math.abs(cx - w / 2.0) <= w * 0.18;
            if (centered || stamp.contains("昨天") || stamp.contains("前天") || stamp.contains("今天")) bubbles.add(i);
        }
        List<int[]> ranges = new ArrayList<>();
        // 第一个气泡之前的区域不借用后面的气泡时间（时间标签可能被滚出屏幕上方）。
        ranges.add(new int[]{0, bubbles.isEmpty() ? rows.size() : bubbles.get(0), -1});
        for (int b = 0; b < bubbles.size(); b++) {
            int from = bubbles.get(b) + 1;
            int to = b + 1 < bubbles.size() ? bubbles.get(b + 1) : rows.size();
            ranges.add(new int[]{from, to, bubbles.get(b)});
        }

        int id = 1;
        for (int[] range : ranges) {
            List<SegLine> seg = new ArrayList<>();
            for (int i = range[0]; i < range[1]; i++) {
                Row r = rows.get(i);
                String s = cleanNoise(r.text);
                if (s.isEmpty() || NAV.matcher(s).matches()) continue;
                if (s.length() > 100) s = s.substring(0, 100);
                seg.add(new SegLine(s, r.height()));
            }
            if (seg.isEmpty()) continue;

            // 一个时间区间可能有多张卡，按每个付款方式独立取上下文。
            // 仅店名紧跟时间气泡的第一张卡（可带店名下小字角标）可以使用该时间。
            int floor = 0;
            for (int j = 1; j + 1 < seg.size(); j++) {
                if (j < floor) continue;
                if (!isMethod(seg.get(j).text)) continue;
                if (!MONEY.matcher(seg.get(j + 1).text.replace(" ", "")).matches()) continue;
                int start = headerStart(seg, floor, j);
                int end = j + 2;
                while (end < seg.size()) {
                    String line = seg.get(end).text;
                    if (isMethod(line) || startsNextCard(seg, end)) break;
                    end++;
                    if (line.matches(".*(?:交易|账单)详.*")) break;
                }
                String time = start == 0 && range[2] >= 0 ? DateNormalizer.extractStamp(rows.get(range[2]).text) : null;
                List<String> lines = new ArrayList<>();
                lines.add(seg.get(start).text);
                for (int k = j; k < end; k++) lines.add(seg.get(k).text);
                Block block = new Block(id, false, time, DateNormalizer.resolve(time, now), lines, range[2] >= 0);
                floor = Math.max(floor, end);
                if (ReceiptFacts.read(block) != null) {
                    out.add(block);
                    id++;
                }
            }
        }
        return out;
    }

    private static final class SegLine {
        final String text;
        final int height;
        SegLine(String text, int height) { this.text = text; this.height = height; }
    }

    private static boolean isMethod(String text) {
        return METHOD.matcher(text.replace(" ", "")).matches();
    }

    /** 店名与付款方式之间可能夹着一行小字角标（分类标签等），返回真正的店名行。 */
    private static int headerStart(List<SegLine> seg, int floor, int method) {
        int start = method - 1;
        int guard = 0;
        while (start > floor && guard++ < 2) {
            SegLine cur = seg.get(start);
            SegLine above = seg.get(start - 1);
            String a = above.text.replace(" ", "");
            if (isMethod(a) || MONEY.matcher(a).matches() || a.matches(".*(?:交易|账单)详.*")
                    || a.matches(".*(?:支付成功|付款成功|对方已收款).*")) break;
            if (!isLabel(cur, above)) break;
            start--;
        }
        return start;
    }

    /** 字号明显更小或以标点开头的短行属于店名角标，不能当店名，也不能占付款方式的位置。 */
    private static boolean isLabel(SegLine cur, SegLine above) {
        String compact = cur.text.replace(" ", "");
        if (compact.length() > 14) return false;
        if (compact.matches("^[、，,。.·•・\\-—|｜].{1,12}$")) return true;
        return above.height >= 2 && cur.height * 10 <= above.height * 6;
    }

    /** 当前行是否是下一张卡的店名：其下紧跟（可隔小字角标）付款方式行。 */
    private static boolean startsNextCard(List<SegLine> seg, int at) {
        int m = at + 1;
        int skipped = 0;
        while (m < seg.size() && skipped < 2 && isLabel(seg.get(m), seg.get(m - 1))) {
            m++;
            skipped++;
        }
        return m < seg.size() && isMethod(seg.get(m).text);
    }

    private static String cleanNoise(String s) {
        return s.replace('：', ':').replace('　', ' ').replaceAll("\\s{2,}", " ").trim();
    }
}
