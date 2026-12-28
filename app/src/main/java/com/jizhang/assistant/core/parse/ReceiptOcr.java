package com.jizhang.assistant.core.parse;

import com.jizhang.assistant.core.model.Txn;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 仅识别居中、单色、中文支付成功页。字模由运行设备的字体生成。
 * 标题、金额、商户三行缺一不可。结果仍须匹配通知，不能单独生成流水。
 * 调用方在同一工作线程上复用字模，不缓存页面。
 */
public final class ReceiptOcr {
    public interface Font {
        // 在 64 x 64 的白底上绘制单个黑色字，建议字号 44 px。
        void draw(char ch, int[] argb);
    }

    private static final int SIDE = 16;
    private static final String SYMBOLS = "0123456789¥￥支付成功款";
    private final List<Shape> common = new ArrayList<>();
    private final List<Shape> chinese = new ArrayList<>();
    private final Font font;

    public ReceiptOcr(Font font) {
        this.font = font;
        int[] buffer = new int[64 * 64];
        for (char ch : SYMBOLS.toCharArray()) add(common, ch, buffer);
    }

    private void add(List<Shape> dict, char ch, int[] buffer) {
        font.draw(ch, buffer);
        Image glyph = new Image(buffer, 64, 64);
        Shape shape = glyph.shape(0, 64, 0, 64);
        if (shape != null) {
            shape.ch = ch;
            dict.add(shape);
        }
    }

    // 按需生成 GB2312 中的常用汉字，不打包或下载字体。
    private void prepareChinese() {
        if (!chinese.isEmpty()) return;
        int[] buffer = new int[64 * 64];
        byte[] pair = new byte[2];
        Charset charset = Charset.forName("GB2312");
        for (int hi = 0xb0; hi <= 0xf7; hi++) {
            for (int lo = 0xa1; lo <= 0xfe; lo++) {
                pair[0] = (byte)hi;
                pair[1] = (byte)lo;
                char ch = new String(pair, charset).charAt(0);
                if (ch >= 0x4e00 && ch <= 0x9fff) add(chinese, ch, buffer);
            }
        }
    }

    private static final class Shape {
        final byte[] density = new byte[SIDE * SIDE];
        int width, height, energy;
        char ch;

        // 比较归一化后的笔画密度，拒绝相似度不足或第一、第二候选太近的字。
        char match(List<Shape> dictionary, double limit) {
            char best = 0;
            double first = 1, second = 1;
            for (Shape ref : dictionary) {
                double scale = ((double)width * ref.height) / (height * ref.width);
                if (scale < .70 || scale > 1.43) continue;
                int dot = 0;
                for (int i = 0; i < density.length; i++) dot += density[i] * ref.density[i];
                double distance = 1 - dot / Math.sqrt((double)energy * ref.energy);
                if ((best == '¥' || best == '￥') && ref.ch == '￥') {
                    first = Math.min(first, distance);
                    continue;
                }
                if (distance < first) {
                    second = first;
                    first = distance;
                    best = ref.ch;
                } else if (distance < second) second = distance;
            }
            return first <= limit && second - first > .035 ? best : 0;
        }
    }

    private static final class Row {
        int top, bottom, left, right;
        int height() { return bottom - top; }
        int width() { return right - left; }
    }

    private static final class Image {
        final int w, h;
        final byte[] ink;

        Image(int[] pixels, int width, int height) {
            w = width;
            h = height;
            ink = new byte[w * h];
            for (int y = 0; y < h; y++) {
                int bg = pixels[y * w + 1];
                for (int i = y * w; i < (y + 1) * w; i++) {
                    int c = pixels[i];
                    int contrast = Math.abs((c & 255) - (bg & 255))
                            + Math.abs(((c >> 8) & 255) - ((bg >> 8) & 255))
                            + Math.abs(((c >> 16) & 255) - ((bg >> 16) & 255));
                    if (contrast > 140) ink[i] = (byte)Math.min(7, (contrast+54)/109);
                }
            }
        }

        boolean empty(int x, int top, int bottom) {
            for (int y = top; y < bottom; y++) if (ink[y*w + x] != 0) return false;
            return true;
        }

        Shape shape(int left, int right, int top, int bottom) {
            while (left < right && empty(left, top, bottom)) left++;
            if (left >= right) return null;
            while (empty(right - 1, top, bottom)) right--;
            int y0 = bottom, y1 = top;
            for (int y = top; y < bottom; y++) {
                for (int x = left; x < right; x++) if (ink[y*w+x] != 0) {
                    y0 = Math.min(y0, y);
                    y1 = y + 1;
                    break;
                }
            }
            Shape s = new Shape();
            s.width = right - left;
            s.height = y1 - y0;
            // 每格 4 x 4 采样，得到与系统缩放、分辨率无关的特征。
            for (int y = 0; y < SIDE * 4; y++) {
                int offset = (y0 + (2*y+1)*s.height/(SIDE*8))*w + left;
                for (int x = 0; x < SIDE * 4; x++) {
                    s.density[(y/4)*SIDE + x/4] += ink[offset + (2*x+1)*s.width/(SIDE*8)];
                }
            }
            for (byte d : s.density) s.energy += d*d;
            return s.energy == 0 ? null : s;
        }

        List<Row> rows() {
            List<Row> lines = new ArrayList<>();
            Row row = null;
            for (int y = 0; y < h; y++) {
                int left = w, right = 0;
                for (int x = 0; x < w; x++) if (ink[y*w+x] != 0) {
                    left = Math.min(x, left);
                    right = x+1;
                }
                if (left >= right) continue;
                if (row == null || y - row.bottom > Math.max(2, w/220)) {
                    if (lines.size() >= 60) return new ArrayList<>();
                    row = new Row();
                    row.left = w;
                    row.top = y;
                    lines.add(row);
                }
                row.bottom = y+1;
                row.left = Math.min(left, row.left);
                row.right = Math.max(right, row.right);
            }
            return lines;
        }
    }

    private String amount(Image im, Row row) {
        if (row.height() < im.w/30) return null;
        StringBuilder text = new StringBuilder();
        for (int x = row.left; x < row.right;) {
            if (im.empty(x, row.top, row.bottom)) { x++; continue; }
            int begin = x++;
            while (x < row.right && !im.empty(x, row.top, row.bottom)) x++;
            Shape s = im.shape(begin, x, row.top, row.bottom);
            if (s == null || text.length() > 12) return null;
            if (s.height * 3 < row.height() && s.width * 3 < row.height()) {
                text.append('.');
            } else {
                char c = s.match(common, .19);
                if (c == 0) return null;
                text.append(c);
            }
        }
        return text.toString().matches("[¥￥][0-9]{1,7}\\.[0-9]{2}") ? text.toString() : null;
    }

    private String han(Image im, Row row, boolean title) {
        int count = title ? 4 : (int)Math.round((double)row.width() / (row.height()*1.04));
        if (count < 2 || count > 18) return null;
        if (row.width() < row.height()*count*.84 || row.width() > row.height()*count*1.25) return null;
        if (!title) prepareChinese();
        StringBuilder text = new StringBuilder();
        int start = row.left;
        for (int i = 1; i <= count; i++) {
            int end = row.left + (row.width()*i + count/2)/count;
            if (i < count) {
                int radius = Math.max(2, row.height()/9);
                int gap = 0;
                while (gap <= radius && !im.empty(end+gap, row.top, row.bottom)
                        && !im.empty(end-gap, row.top, row.bottom)) gap++;
                if (gap > radius) return null;
                end += im.empty(end+gap, row.top, row.bottom) ? gap : -gap;
            }
            Shape s = im.shape(start, end, row.top, row.bottom);
            if (s == null) return null;
            char c = s.match(title ? common : chinese, title ? .27 : .16);
            if (c == 0) return null;
            text.append(c);
            start = end;
        }
        return text.toString();
    }

    // 标题左边可能有独立的成功图标。只尝试跳过一个由明显空隙隔开的图标。
    private String header(Image im, Row row) {
        String direct = han(im, row, true);
        if (direct != null || row.width() < 4.6*row.height() || row.width() > 7*row.height()) return direct;
        int gap = 0;
        for (int x = row.left + row.height()/2; x < row.left + row.height()*2; x++) {
            if (im.empty(x, row.top, row.bottom)) { gap++; continue; }
            if (gap >= row.height()/5) {
                Row suffix = new Row();
                suffix.left = x;
                suffix.right = row.right;
                suffix.top = row.top;
                suffix.bottom = row.bottom;
                return han(im, suffix, true);
            }
            gap = 0;
        }
        return null;
    }

    public Txn read(String pkg, int[] pixels, int width, int height, long at) {
        if (width < 320 || width > 2500 || height < width/2 || height > 3500
                || pixels == null || pixels.length < width*height) return null;
        Image im = new Image(pixels, width, height);
        List<Row> rows = im.rows();
        String money = null;
        int title = -1, value = -1;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (Math.abs(r.left + r.right - width) > width/6 || r.height() < width/60) continue;
            String header = header(im, r);
            if ("支付成功".equals(header) || "付款成功".equals(header)) {
                if (title != -1) return null;
                title = i;
            }
            String found = amount(im, r);
            if (found != null) {
                if (money != null) return null;
                money = found;
                value = i;
            }
        }
        if (title < 0 || money == null || value <= title || value > title+2) return null;
        int index = value == title+2 ? title+1 : value+1;
        if (index >= rows.size()) return null;
        Row line = rows.get(index);
        if (Math.abs(line.left + line.right - width) > width/8 || line.height() < width/55
                || line.height() >= rows.get(value).height() || line.top - rows.get(title).bottom > width/2) return null;
        String merchant = han(im, line, false);
        if (merchant == null || merchant.matches(".*(?:完成|优惠|奖励|查看|返回|支付|账单|退款|到账|收款|转账|方式|成功|领取|积分|红包|提现|广告|推荐|银行|余额|零钱|客服|关注|服务通知).*")) return null;
        return PaymentPage.parse(pkg, Arrays.asList("支付成功", "商户名称:" + merchant, money), at);
    }
}
