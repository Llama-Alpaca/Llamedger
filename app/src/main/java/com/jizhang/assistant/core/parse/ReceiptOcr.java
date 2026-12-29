package com.jizhang.assistant.core.parse;

import com.jizhang.assistant.core.model.Txn;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 识别居中支付成功页及微信双栏账单。字模由运行设备的字体生成。
 * 双栏账单必须读出实际支付时间。结果仍须匹配通知，不能单独生成流水。
 * 调用方在同一工作线程上复用字模，不缓存页面。
 */
public final class ReceiptOcr {
    public interface Font {
        // 在 64 x 64 的白底上按指定字号绘制单个黑色字。
        void draw(char ch, int size, int[] argb);
    }

    private static final int SIDE = 16;
    private static final String SYMBOLS = "0123456789¥￥支付成功款当前状态时间年月日:";
    private final List<Shape> common = new ArrayList<>();
    private final List<Shape> chinese = new ArrayList<>();
    private final List<Shape> cardLetters = new ArrayList<>();
    private final Font font;

    public ReceiptOcr(Font font) {
        this.font = font;
        int[] buffer = new int[64 * 64];
        for (char ch : SYMBOLS.toCharArray()) add(common, ch, 44, buffer);
        for (char ch : "微信支付使用交易详情账单昨今天前领取优惠积分奖励券退款失败处理中当前状态成功款撤销待".toCharArray()) {
            for (int size : new int[]{38,44,54}) {
                add(cardLetters,ch,size,buffer);
                // 系统导航栏会使用更粗的字重。仅为固定标签增加粗笔画参考。
                Image bold = new Image(buffer,64,64);
                for (int y=0;y<64;y++) for (int x=63;x>0;x--) {
                    int pos=y*64+x;
                    bold.ink[pos]=(byte)Math.max(bold.ink[pos],bold.ink[pos-1]);
                }
                Shape thicker=bold.shape(0,64,0,64);
                if (thicker != null) { thicker.ch=ch; cardLetters.add(thicker); }
            }
        }
    }

    private void add(List<Shape> dict, char ch, int size, int[] buffer) {
        font.draw(ch, size, buffer);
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
                if (ch >= 0x4e00 && ch <= 0x9fff) add(chinese, ch, 44, buffer);
            }
        }
    }

    private static final class Shape {
        final byte[] density = new byte[SIDE * SIDE];
        int width, height, energy;
        char ch;

        double distance(Shape ref) {
            double scale = ((double)width * ref.height) / (height * ref.width);
            if (scale < .70 || scale > 1.43) return 1;
            int dot = 0;
            for (int i = 0; i < density.length; i++) dot += density[i] * ref.density[i];
            return 1 - dot / Math.sqrt((double)energy * ref.energy);
        }

        // 比较归一化后的笔画密度，拒绝相似度不足或第一、第二候选太近的字。
        char match(List<Shape> dictionary, double limit) {
            char best = 0;
            double first = 1, second = 1;
            for (Shape ref : dictionary) {
                double distance = distance(ref);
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
            if (text.length() == 0 && s.height * 3 < row.height() && s.width >= row.height() / 4
                    && s.width > s.height * 2 && s.width < row.height()) {
                text.append('-');
            } else if (s.height * 3 < row.height() && s.width * 3 < row.height()) {
                text.append('.');
            } else {
                char c = s.match(common, .19);
                if (c == 0) return null;
                text.append(c);
            }
        }
        String normalized = text.toString().replace('−', '-').replace('￥', '¥');
        return normalized.matches("(?:-¥?|¥)[0-9]{1,7}\\.[0-9]{2}") ? normalized : null;
    }

    // 用行内字距估算字号，仅为最接近的几个汉字重绘字模，避免缩放导致的相似字误判。
    private char merchantChar(Shape glyph, int size) {
        if (size < 24 || size > 56 || size == 44) return glyph.match(chinese, .16);
        double[] distances = new double[8];
        char[] candidates = new char[8];
        Arrays.fill(distances, .32);
        for (Shape ref : chinese) {
            double d = glyph.distance(ref);
            int i = distances.length - 1;
            if (d >= distances[i]) continue;
            while (i > 0 && d < distances[i-1]) {
                distances[i] = distances[i-1];
                candidates[i] = candidates[i-1];
                i--;
            }
            distances[i] = d;
            candidates[i] = ref.ch;
        }
        int[] buffer = new int[64*64];
        List<Shape> refined = new ArrayList<>();
        for (char c : candidates) {
            if (c == 0) break;
            add(refined, c, size, buffer);
        }
        char best = glyph.match(refined, .16);
        if (best == 0) return 0;
        char original = glyph.match(chinese, .16);
        return original == 0 || original == best ? best : 0;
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
            char c = title ? s.match(common, .30) : merchantChar(s, Math.round((row.width()+3f)/count));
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

    private static Row slice(Image im, Row row, int left, int right) {
        while (left < right && im.empty(left, row.top, row.bottom)) left++;
        if (left == right) return null;
        while (im.empty(right - 1, row.top, row.bottom)) right--;
        Row part = new Row();
        part.left = left;
        part.right = right;
        part.top = row.top;
        part.bottom = row.bottom;
        return part;
    }

    // 首个宽空隙划分两栏，禁止把右侧的长订单号当作时间。
    private Row column(Image im, Row row, String label) {
        int gap = 0;
        for (int x = row.left; x < row.right && x < im.w/2; x++) {
            if (im.empty(x, row.top, row.bottom)) { gap++; continue; }
            if (gap >= Math.max(im.w/32, row.height())) {
                Row key = slice(im, row, row.left, x);
                if (key == null || !label.equals(han(im, key, true))) return null;
                return slice(im, row, x, row.right);
            }
            gap = 0;
        }
        return null;
    }

    private String date(Image im, Row row) {
        return clock(im,row,false);
    }

    private String clock(Image im, Row row, boolean card) {
        StringBuilder text = new StringBuilder();
        for (int x = row.left; x < row.right;) {
            if (im.empty(x, row.top, row.bottom)) { x++; continue; }
            int begin = x++;
            while (x < row.right && !im.empty(x, row.top, row.bottom)) x++;
            Shape s = im.shape(begin, x, row.top, row.bottom);
            if (s == null || text.length() >= 19) return null;
            char c = s.match(common, .23);
            if (c == 0) return null;
            text.append(c);
        }
        String result = text.toString();
        if (card) return result.matches("(?:\\d{1,2}月\\d{1,2}日)?\\d{1,2}:\\d{2}") ? result : null;
        return result.matches("\\d{4}年\\d{1,2}月\\d{1,2}日\\d{1,2}:\\d{2}:\\d{2}") ? result : null;
    }

    private Txn wechatDetail(Image im, List<Row> rows, int value, String money, long at) {
        if (value < 1 || value + 2 >= rows.size()) return null;
        Row name = rows.get(value - 1), amount = rows.get(value);
        Row status = rows.get(value + 1), time = rows.get(value + 2);
        if (Math.abs(name.left + name.right - im.w) > im.w/10 || name.height() < im.w/55
                || name.height() >= amount.height() || amount.top - name.bottom > im.w/4
                || status.top - amount.bottom > im.w/2 || time.top - status.bottom > im.w/8
                || Math.abs(status.left - time.left) > im.w/40) return null;
        Row state = column(im, status, "当前状态"), clock = column(im, time, "支付时间");
        if (state == null || clock == null || Math.abs(state.left - clock.left) > im.w/40
                || !"支付成功".equals(han(im, state, true))) return null;
        String paidAt = date(im, clock);
        if (paidAt == null) return null;
        String merchant = han(im, name, false);
        if (merchant == null) return null;
        return PaymentPage.parse("com.tencent.mm", Arrays.asList(merchant, money, "当前状态",
                "支付成功", "支付时间", paidAt), at);
    }

    /** 只核对支付时间上一行的固定文字，同时匹配左右两列，不推断未知结果。 */
    public int successRow(int[] pixels, int width, int height) {
        Image im = new Image(pixels, width, height);
        int found = -1;
        for (Row r : im.rows()) {
            if (r.left >= width / 4 || r.right <= width / 4) continue;
            Row left = slice(im, r, r.left, width / 4);
            Row right = slice(im, r, width / 4, r.right);
            if (!matchesLabel(im, left, "当前状态") || !matchesLabel(im, right, "支付成功")) continue;
            if (found >= 0) return -1;
            found = (r.top + r.bottom) / 2;
        }
        return found;
    }

    private boolean matchesLabel(Image im, Row r, String label) {
        if (r == null || r.height() < im.w/60 || r.height() > im.w/14
                || Math.abs((double)r.width()/r.height()-label.length()) > .9) return false;
        int left=r.left;
        for (int i=0; i<label.length(); i++) {
            int right=r.left+(i+1)*r.width()/label.length();
            if (i+1<label.length()) {
                for (int d=0;d<=r.height()/8;d++) {
                    if (im.empty(right+d,r.top,r.bottom)) { right+=d; break; }
                    if (im.empty(right-d,r.top,r.bottom)) { right-=d; break; }
                }
            }
            Shape s = im.shape(left,right,r.top,r.bottom);
            left=right;
            if (s == null) return false;
            double expected=1, other=1;
            for (Shape ref : cardLetters) {
                if (ref.ch==label.charAt(i)) expected=Math.min(expected,s.distance(ref));
                else other=Math.min(other,s.distance(ref));
            }
            if (expected>.25 || other-expected<.035) return false;
        }
        return true;
    }

    private String cardStamp(Image im, Row r) {
        String numeric=clock(im,r,true);
        if (numeric!=null) return numeric;
        // 先分离相对日期，再读取时分。「昨」左右笔画之间的空隙不能当作分隔符。
        int gap=0;
        for (int x=r.left;x<r.right;x++) {
            if (im.empty(x,r.top,r.bottom)) { gap++; continue; }
            if (gap>=Math.max(3,r.height()/6) && x-r.left>r.height()*1.7 && x-r.left<r.height()*3) {
                Row day=slice(im,r,r.left,x);
                Row time=slice(im,r,x,r.right);
                String value=time==null?null:clock(im,time,true);
                if (value==null || value.contains("月")) return null;
                for (String label : new String[]{"昨天","前天","今天"})
                    if (matchesLabel(im,day,label)) return label+value;
                return null;
            }
            gap=0;
        }
        return null;
    }

    // 以支付卡片上方的时间标签为准，不从状态栏取时间，也不用截图时间代替。
    private long cardTime(int[] pixels, int w, Row name, long now) {
        int top = name.top-w*19/100, bottom = name.top-w*6/100;
        if (top < 0) return -1;
        int[] patch = new int[w*(bottom-top)];
        Arrays.fill(patch,0xffffffff);
        try {
            for (int y=top; y<bottom; y++) {
                int light = 0;
                for (int x=w*46/100; x<w*54/100; x++) if ((pixels[y*w+x]&255)>145) light++;
                if (light < w/25) continue;
                int left=w*34/100, right=w*66/100;
                while (left<right && (pixels[y*w+left]&255)<155) left++;
                while (right>left && (pixels[y*w+right-1]&255)<155) right--;
                for (int x=left; x<right; x++) {
                    int c = pixels[y*w+x];
                    if ((c&255)<145 && (c>>8&255)<145 && (c>>16&255)<145)
                        patch[(y-top)*w+x] = c;
                }
            }
            Image im = new Image(patch,w,bottom-top);
            for (Row r : im.rows()) {
                if (r.height()<w/55 || r.height()>w/24) continue;
                int l=w/2, h=w/2, gap=0;
                while (l>w/3 && gap<w/70) gap=im.empty(--l,r.top,r.bottom)?gap+1:0;
                gap=0;
                while (h<2*w/3 && gap<w/70) gap=im.empty(h++,r.top,r.bottom)?gap+1:0;
                Row middle = slice(im,r,l,h);
                if (middle == null || Math.abs(middle.left+middle.right-w)>w/32) continue;
                String stamp = cardStamp(im,middle);
                if (stamp != null) {
                    long time=WechatPage.stamp(stamp,now);
                    // 无日期的卡片只允许匹配刚发生的交易。
                    return !stamp.contains("月") && !stamp.contains("天") && now-time>=150000L ? -1 : time;
                }
            }
            return -1;
        } finally { Arrays.fill(patch,0); }
    }

    // 仅允许跳过已确认的非交易说明，不跨不明状态、退款或其他金额提取。
    private boolean promotion(Image im, Row row) {
        if (row.left>im.w/5 || row.height()>im.w/18 || row.width()<row.height()*3) return false;
        if (matchesLabel(im,row,"领取支付优惠") || matchesLabel(im,row,"领取优惠券")
                || matchesLabel(im,row,"领取积分") || matchesLabel(im,row,"领取奖励")) return true;
        String label=han(im,row,false);
        return label!=null && label.matches("(?:领取|积分|优惠|奖励)[一-龥]{1,16}")
                && !label.matches(".*(?:退款|退还|撤销|失败|处理中|未完成|转账|到账|退回|已取消).*");
    }

    /** 仅记录本次识别阶段，不保留页面内容。 */
    public enum CardStage {
        HEADER("未读到微信支付标题，请打开单笔账单详情"),
        LAYOUT("支付卡片不完整，请让时间、店名和详情入口同时可见"),
        METHOD("未读清支付方式，请打开单笔账单详情"),
        MONEY("未读清卡片金额，请打开单笔账单详情"),
        DATE("未读到近 7 天内的卡片时间，请露出上方时间标签"),
        NAME("未读清店名，请打开单笔账单详情"),
        READY("");
        public final String message;
        CardStage(String text) { message=text; }
    }

    private CardStage stage=CardStage.HEADER;
    public CardStage cardStage() { return stage; }
    private void reached(CardStage value) {
        if (stage.ordinal()<value.ordinal()) stage=value;
    }

    /** 微信浅色支付卡片。只接受同一张卡内完整的店名、支付方式、金额、详情入口与时间。 */
    public List<Txn> readCards(int[] pixels,int w,int h,long now) {
        stage=CardStage.HEADER;
        List<Txn> result = new ArrayList<>();
        if (w<320 || w>2500 || h<w || h>4200 || pixels==null || pixels.length<w*h) return result;
        int[] mask = new int[w*h];
        Arrays.fill(mask,0xffffffff);
        try {
            for (int y=0;y<h;y++) {
                int light=0;
                for (int x=w/10;x<9*w/10;x++) if ((pixels[y*w+x]&255)>225) light++;
                if (light<w*.50) continue;
                int inset = y<w/5 ? w/3 : w*15/100;
                for (int x=inset;x<w-inset;x++) {
                    int c=pixels[y*w+x];
                    if ((c&255)<178 && (c>>8&255)<178 && (c>>16&255)<178) mask[y*w+x]=c;
                }
            }
            Image im = new Image(mask,w,h);
            List<Row> rows=im.rows();
            boolean header=false;
            for (Row r : rows) {
                if (r.top>w/4) break;
                if (matchesLabel(im,r,"微信支付")) header=true;
            }
            if (!header) return result;
            reached(CardStage.LAYOUT);
            for (int i=3;i+1<rows.size();i++) {
                Row name=rows.get(i-2), method=rows.get(i-1), amount=rows.get(i), link=rows.get(i+1);
                if (amount.height()<w/18 || Math.abs(amount.left+amount.right-w)>w/10
                        || name.left>w/5 || name.height()<w/42 || name.height()>w/16
                        || method.top-name.bottom<w/10 || method.top-name.bottom>w/4
                        || amount.top-method.bottom>w/8 || link.top-amount.bottom>w/6
                        || Math.abs(method.left+method.right-w)>w/10 || method.width()<w/5) continue;
                if (i+2<rows.size() && promotion(im,link)) {
                    link=rows.get(i+2);
                    if (link.top-amount.bottom>w/3 || link.left>w/5) continue;
                }
                if (link.width()>w/3 || (link.left>w/5 && Math.abs(link.left+link.right-w)>w/10)) continue;
                // 「详情」后面可能有一个小箭头。
                int right=link.right;
                for (int x=right-1;x>link.left+link.width()*3/4;x--) {
                    if (im.empty(x,link.top,link.bottom) && im.empty(x-1,link.top,link.bottom)
                            && im.empty(x-2,link.top,link.bottom)) { right=x; break; }
                }
                Row label=slice(im,link,link.left,right);
                if (!matchesLabel(im,link,"交易详情") && !matchesLabel(im,link,"账单详情")
                        && !matchesLabel(im,label,"交易详情") && !matchesLabel(im,label,"账单详情")) continue;
                reached(CardStage.METHOD);
                boolean begin=false, end=false;
                for (int chars=method.height()*17/10;chars<=method.height()*23/10;chars++) {
                    begin |= matchesLabel(im,slice(im,method,method.left,method.left+chars),"使用");
                    end |= matchesLabel(im,slice(im,method,method.right-chars,method.right),"支付");
                }
                if (!begin || !end) continue;
                reached(CardStage.MONEY);
                String money=amount(im,amount);
                if (money==null || !money.startsWith("¥")) continue;
                reached(CardStage.DATE);
                long time=cardTime(pixels,w,name,now);
                if (time<=0 || time>now || now-time>7L*86400000) continue;
                Long cents=AmountParser.parseAbsCents(money);
                if (cents==null || cents<=0) continue;
                reached(CardStage.NAME);
                String merchant=han(im,name,false);
                if (!Payee.known(merchant) || merchant.matches(".*(?:转账|红包|退款|优惠|领取|广告|提现|充值|失败).*")) continue;
                Txn t = new Txn();
                t.merchant=merchant;
                t.channels=Txn.PAGE|Txn.PAGE_WECHAT;
                t.amountCents=cents;
                t.occurredAt=time;
                t.createdAt=now;
                reached(CardStage.READY);
                result.add(t);
            }
            return result;
        } finally { Arrays.fill(mask,0); }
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
        if (money == null) return null;
        if (money.startsWith("-")) {
            return "com.tencent.mm".equals(pkg) && title < 0 ? wechatDetail(im, rows, value, money, at) : null;
        }
        if (title < 0 || value <= title || value > title+2) return null;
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
