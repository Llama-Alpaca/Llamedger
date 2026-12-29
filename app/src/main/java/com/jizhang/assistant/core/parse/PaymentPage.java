package com.jizhang.assistant.core.parse;

import com.jizhang.assistant.core.model.Txn;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Locale;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 页面只作为近期扣款的补充证据。交易时间与页面读取时间分开处理。 */
public final class PaymentPage {
    private PaymentPage() {}
    private static final Pattern LABEL = Pattern.compile("商户全称|商户名称|商家名称|商家|收款方|收款人|交易对方|商户|商品说明|商品名称|商品");
    private static final Pattern MONEY = Pattern.compile("^(?:支付成功|付款成功|实付金额|付款金额|支付金额|实付|支出)?\\s*:?\\s*[-−]?\\s*(?:[¥￥]|人民币)?\\s*(\\d{1,8}(?:\\.\\d{1,2})?)\\s*元?$");
    private static final Pattern CARD = Pattern.compile("(?:银行卡|银行|储蓄卡|信用卡|尾号)\\s*[(尾号 ]*(\\d{4})(?!\\d)");
    private static final Pattern CLOCK = Pattern.compile(
            "(\\d{4})[年/-](\\d{1,2})[月/-](\\d{1,2})(?:日\\s*|\\s+)(\\d{1,2}):(\\d{2}):(\\d{2})");
    private static final Pattern DEBIT = Pattern.compile("[-−]\\s*[¥￥]?\\s*\\d{1,8}\\.\\d{2}");
    private static final Pattern BLOCKED = Pattern.compile("验证码|密码|退款|转账|提现|还款|充值|红包|收款成功|付款失败|支付失败|交易关闭|已撤销|聊天记录|发送消息");

    private static boolean hint(String s) {
        return s.matches("(?:商户单号\\s*:?\\s*)?可在支持的商户扫码退款")
                || s.matches("(?:已使用)?(?:微信支付)?红包抵扣\\s*[¥￥]?\\d+(?:\\.\\d{1,2})?元?");
    }

    // WebView 可能完全没有文字。可读取文字时不对首页、聊天或明确的非支付页面截屏。
    public static boolean canTryImage(List<String> lines) {
        boolean readable = false, payment = false;
        for (String line : lines) {
            for (String part : line.split("[\\r\\n]+")) {
                String s = Lexicon.normalize(part);
                if (s.isEmpty() || s.matches("微信|支付宝|WebView|返回|关闭") || hint(s)) continue;
                if (BLOCKED.matcher(s).find() || s.matches("通讯录|发现|首页|扫一扫|朋友圈|消息")) return false;
                readable = true;
                if (s.matches("(?:微信|支付宝)?(?:支付成功|付款成功|账单详情|全部账单|当前状态|支付时间).*")) payment = true;
            }
        }
        return !readable || payment;
    }

    static long parseTime(String value) {
        Matcher m = CLOCK.matcher(value);
        if (!m.matches()) return -1;
        Calendar time = Calendar.getInstance(Locale.CHINA);
        time.clear();
        time.setLenient(false);
        time.set(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) - 1,
                Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)),
                Integer.parseInt(m.group(5)), Integer.parseInt(m.group(6)));
        try { return time.getTimeInMillis(); }
        catch (IllegalArgumentException invalid) { return -1; }
    }

    // 兼容「标签 / 值」两个节点以及同一行的「标签:值」。
    private static String value(String field, String next, String label) {
        String s = field.substring(label.length()).replaceFirst("^\\s*:?\\s*", "");
        return s.isEmpty() ? next : s;
    }

    // 微信商家页将「服务 / 交易详情」放在金额上方，展示名在金额与当前状态之间。
    // 只有识别到这个结构时才向下取值，避免把商品、优惠或登记名当成收款方。
    public static String detailTitle(List<String> fields, int amount) {
        if (amount < 0 || amount >= fields.size()) return null;
        String above = amount == 0 ? "" : fields.get(amount - 1).trim();
        String header = above.replaceAll("\\s+", "");
        boolean shopTab = header.contains("详情") || header.matches("服务.{0,4}交易详.");
        if (shopTab || header.equals("服务") || header.isEmpty()) {
            if (amount + 2 >= fields.size()
                    || !fields.get(amount + 2).replaceAll("\\s+", "").startsWith("当前状态")) return null;
            String below = fields.get(amount + 1).trim();
            if (below.matches(".*(?:成功|商品|账单|详情|关注|喜欢|服务|备注|留言|优惠|返现|收单机构|支付|退款|商户全称|单号|交易时间|卡号|[¥￥:：]|\\d{5,}).*")) return null;
            if (!shopTab && !fields.subList(0, amount).contains(below)) return null;
            return below;
        }
        return above;
    }

    public static Txn parse(String pkg, List<String> lines, long now) {
        if (!"com.tencent.mm".equals(pkg) && !"com.eg.android.AlipayGphone".equals(pkg)) return null;
        List<String> fields = new ArrayList<>();
        boolean success = false, detail = false;
        for (String line : lines) {
            for (String part : line.split("[\\r\\n]+")) {
                String s = Lexicon.normalize(part);
                if (s.isEmpty()) continue;
                if (s.length() > 120 || fields.size() >= 70) return null;
                if (hint(s)) continue;
                if (BLOCKED.matcher(s).find()) return null;
                if (s.matches("全部账单|账单详情|交易详情|当前状态.*|交易单号.*|商户单号.*")) detail = true;
                if (s.matches("(?:微信|支付宝)?(?:支付|付款)成功(?:\\s*[¥￥]?\\s*\\d+(?:\\.\\d{1,2})?元?)?")) success = true;
                fields.add(s);
            }
        }
        boolean split = false;
        long cash = -1;
        String merchant = null, legalName = null, product = null, card = null;
        long paidAt = -1;
        int statusAt = -1;
        long cents = 0;
        int moneyAt = -1;
        for (int i = 0; i < fields.size(); i++) {
            String field = fields.get(i);
            String next = i + 1 < fields.size() ? fields.get(i + 1) : "";
            String prior = i > 0 ? fields.get(i - 1) : "";
            String compact = field.replace(" ", "");
            if (compact.matches(".*(?:医保|统筹|个人账户|个人支付|社保).*")) split = true;
            if (compact.matches("(?:现金支付|现金自付|实际扣款|银行卡支付|零钱支付)(?:金额)?:?[¥￥]?\\d{1,8}\\.\\d{2}元?")) {
                if (cash >= 0) return null;
                Long value = AmountParser.parseAbsCents("¥" + compact.replaceAll("[^0-9.]", ""));
                if (value == null || value <= 0) return null;
                cash = value;
                continue;
            }
            if (field.startsWith("当前状态")) {
                if (statusAt >= 0 || !"支付成功".equals(value(field, next, "当前状态"))) return null;
                statusAt = i;
                success = true;
                continue;
            }
            if (field.matches("(?:支付|付款|交易)时间.*")) {
                long time = parseTime(value(field, next, field.substring(0, 4)));
                if (time < 0 || paidAt >= 0 && time != paidAt) return null;
                paidAt = time;
                continue;
            }
            if (field.matches("(?:商户全称|商户名称|商品|支付方式) [^:].*")) field = field.replaceFirst(" ", ":");
            if (LABEL.matcher(field.replaceFirst(":$", "")).matches() && !next.isEmpty()) {
                field = field.replaceFirst(":$", "") + ":" + next;
            }
            String name = Payee.extract(field);
            if (name != null && field.startsWith("商户全称")) {
                if (legalName != null && !legalName.equals(name)) return null;
                legalName = name;
            } else if (name != null) {
                if (merchant != null && !merchant.equals(name)) return null;
                merchant = name;
            }
            String item = Payee.product(field);
            if (item != null) product = item;
            Matcher last = CARD.matcher(field);
            if (last.find()) {
                String tail = "尾号" + last.group(1);
                if (card != null && !card.equals(tail)) return null;
                card = tail;
            }
            Matcher amount = MONEY.matcher(field);
            if (amount.matches() && (field.matches(".*[¥￥元.].*") || prior.matches("[¥￥]|实付|付款金额|支付金额"))) {
                Long value = AmountParser.parseAbsCents("¥" + amount.group(1));
                if (value == null || value == 0 || cents != 0 && (detail || cents != value)) return null;
                cents = value;
                moneyAt = i;
            }
        }
        if (!success || moneyAt < 0 || split && cash < 0 || cash > cents) return null;
        if (cash > 0) cents = cash;
        if (detail) {
            // 根据详情页版式取展示名，商户全称可能是个人登记名。
            if (!"com.tencent.mm".equals(pkg) || paidAt < 0 || statusAt <= moneyAt || moneyAt < 1
                    || !DEBIT.matcher(fields.get(moneyAt)).matches()) return null;
            String display = Payee.clean(detailTitle(fields, moneyAt));
            if (!Payee.known(display) || display.matches(".*(?:账单|详情|成功|金额|收单机构|交易单号|商户单号|支付方式|\\d{7,}).*")
                    || merchant != null && !display.equals(merchant)) return null;
            merchant = display;
        }
        // 金额和货币符号有时分别是两个控件。
        if (moneyAt > 0 && fields.get(moneyAt - 1).matches("[¥￥]")) moneyAt--;
        // 常见无标签版式为「支付成功 / 门店名 / ￥金额」。
        if (merchant == null && moneyAt >= 2 && fields.get(moneyAt - 2).matches("支付成功|付款成功")) {
            String candidate = fields.get(moneyAt - 1);
            if (!candidate.matches(".*(?:完成|优惠|随机|银行卡|方式|查看|服务|详情|积分|奖励|返回|[¥￥:]).*"))
                merchant = Payee.clean(candidate);
        }
        if (merchant == null) merchant = legalName;
        if (!Payee.known(merchant)) return null;
        Txn evidence = new Txn();
        evidence.channels = Txn.PAGE | ("com.tencent.mm".equals(pkg) ? Txn.PAGE_WECHAT : Txn.PAGE_ALIPAY);
        evidence.merchant = merchant;
        evidence.account = card;
        evidence.note = product == null ? "" : "商品:" + product;
        evidence.amountCents = cents;
        evidence.createdAt = now;
        evidence.occurredAt = paidAt < 0 ? now : paidAt;
        return evidence;
    }
}
