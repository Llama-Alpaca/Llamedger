package com.jizhang.assistant.core.parse;

import com.jizhang.assistant.core.model.Txn;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 微信支付服务页的可见文字。每张卡独立取值，不把整屏当成一笔通知。 */
public final class WechatPage {
    private WechatPage() {}
    private static final Pattern STAMP = Pattern.compile(
            "(?:(\\d{1,2})月(\\d{1,2})日|今天|昨天|前天)?\\s*(\\d{1,2}):(\\d{2})");
    private static final Pattern METHOD = Pattern.compile(
            "使用\\s*(?:[^()]{0,24}(?:储蓄卡|信用卡|银行卡|借记卡)\\s*\\((\\d{4})\\)|(?:微信)?零钱通?)\\s*支付");
    private static final Pattern PRICE = Pattern.compile("[¥￥]\\s*(\\d{1,8}\\.\\d{2})");
    private static final Pattern GROUP = Pattern.compile(
            "(.{1,60}?)[,，\\s]+(使用[^,，]{1,40}支付)[,，\\s]+([¥￥]\\s*\\d{1,8}\\.\\d{2})(?:[,，\\s]+(交易详情|账单详情))?");
    private static final Pattern TAIL = Pattern.compile("(?:储蓄卡|信用卡|银行卡|借记卡)\\s*\\((\\d{4})\\)");

    private static List<String> fields(List<String> lines) {
        List<String> fields = new ArrayList<>();
        for (String line : lines) {
            for (String part : line.split("[\\r\\n]+")) {
                String s = Lexicon.normalize(part);
                if (s.isEmpty()) continue;
                if (fields.size() >= 120 || s.length() > 160 || s.matches(".*(?:验证码|密码|发送消息|聊天记录).*"))
                    return new ArrayList<>();
                // 部分卡片通过单条内容描述暴露商户、付款方式和金额。
                Matcher group = GROUP.matcher(s);
                if (group.matches()) {
                    for (int i=1; i<=4; i++) if (group.group(i) != null) fields.add(group.group(i));
                } else fields.add(s);
            }
        }
        return fields;
    }

    public static boolean isFeed(List<String> lines) {
        List<String> f = fields(lines);
        return f.contains("微信支付") && (f.contains("我的账单") || f.contains("支付服务"))
                && (f.contains("账单详情") || f.contains("交易详情"));
    }

    // 卡片时间只精确到分钟，禁止用浏览时间替代缺失或不可读的时间。
    static long stamp(String s, long now) {
        Matcher m = STAMP.matcher(s);
        if (!m.matches()) return -1;
        Calendar c = Calendar.getInstance(Locale.CHINA);
        c.setTimeInMillis(now);
        c.setLenient(false);
        if (s.startsWith("昨天")) c.add(Calendar.DATE,-1);
        if (s.startsWith("前天")) c.add(Calendar.DATE,-2);
        int year = c.get(Calendar.YEAR);
        if (m.group(1) != null) {
            int month = Integer.parseInt(m.group(1)) - 1;
            if (c.get(Calendar.MONTH) == Calendar.JANUARY && month == Calendar.DECEMBER) year--;
            c.set(year, month, Integer.parseInt(m.group(2)));
        }
        c.set(Calendar.HOUR_OF_DAY, Integer.parseInt(m.group(3)));
        c.set(Calendar.MINUTE, Integer.parseInt(m.group(4)));
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        try { return c.getTimeInMillis(); }
        catch (IllegalArgumentException invalid) { return -1; }
    }

    public static List<Txn> cards(List<String> lines, long now) {
        List<Txn> result = new ArrayList<>();
        if (!isFeed(lines)) return result;
        List<String> f = fields(lines);
        for (int end = 4; end < f.size(); end++) {
            if (!f.get(end).matches("交易详情|账单详情")) continue;
            int pos = end - 1;
            if (f.get(pos).matches("当前状态[ :]*(?:支付成功[ ]*)?对方已收款|当前状态[ :]*支付成功")) pos--;
            else if (pos >= 2 && f.get(pos).equals("对方已收款")
                    && f.get(pos - 1).equals("支付成功") && f.get(pos - 2).equals("当前状态")) pos -= 3;
            if (pos < 3) continue;
            String money = f.get(pos--);
            if (money.matches("\\d{1,8}\\.\\d{2}") && pos >= 3 && f.get(pos).matches("[¥￥]"))
                money = f.get(pos--) + money;
            Matcher price = PRICE.matcher(money);
            Matcher method = METHOD.matcher(f.get(pos--));
            if (!price.matches() || !method.matches()) continue;
            String merchant = Payee.clean(f.get(pos--));
            if (!Payee.known(merchant) || merchant.matches(".*(?:医保|统筹|个人账户|退款|退还|转账|红包|详情|撤销|充值|提现|失败|\\d{7,}).*")) continue;
            String when = f.get(pos);
            if (pos > 0 && when.matches("\\d{1,2}:\\d{2}")) {
                String day = f.get(pos-1);
                if (day.matches("\\d{1,2}月\\d{1,2}日|昨天|前天|星期.|周.|.*年.*月.*日")) when = day + " " + when;
            }
            long at = stamp(when, now);
            Long cents = AmountParser.parseAbsCents("¥" + price.group(1));
            if (at <= 0 || cents == null || cents <= 0) continue;
            if (when.matches("\\d{1,2}:\\d{2}") && now-at>=150000L) continue;
            Txn evidence = new Txn();
            evidence.merchant = merchant;
            evidence.account = method.group(1) == null ? "微信零钱" : "尾号" + method.group(1);
            evidence.channels = Txn.PAGE | Txn.PAGE_WECHAT;
            evidence.createdAt = now;
            evidence.occurredAt = at;
            evidence.amountCents = cents;
            result.add(evidence);
        }
        return result;
    }

    public static final class Return {
        public final boolean transfer;
        public final long paidAt, returnedAt, cents;
        public final String payee, account;

        private Return(boolean transfer, long paidAt, long returnedAt, long cents, String payee, String account) {
            this.transfer = transfer;
            this.paidAt = paidAt;
            this.returnedAt = returnedAt;
            this.cents = cents;
            this.payee = payee;
            this.account = account;
        }

        public String label() { return transfer ? "转账过期退还" : "商户全额退款"; }
    }

    // 微信详情页同时出现原扣款和退款额。只接受一条已完成、全额、时间顺序正确的退款。
    public static Return refund(List<String> lines, long now) {
        List<String> f = fields(lines);
        if (!f.contains("全部账单") || isFeed(lines)) return null;
        String state = null, name = null, account = null;
        long paidAt = -1, returnedAt = -1, cents = -1, returned = -1;
        boolean transferTime = false, record = false;
        for (int i = 0; i < f.size(); i++) {
            String s = f.get(i);
            String next = i+1 < f.size() ? f.get(i+1) : "";
            if (s.matches(".*(?:处理中|退款中|失败|部分退款|已取消|待退款).*")) return null;
            if (s.matches("[-−]\\s*[¥￥]?\\s*\\d{1,8}\\.\\d{2}")) {
                if (i < 1 || cents >= 0) return null;
                Long amount = AmountParser.parseAbsCents("¥" + s.replaceAll("[-−¥￥\\s]", ""));
                if (amount == null || amount == 0) return null;
                cents = amount;
                name = f.get(i-1);
            }
            if (s.startsWith("退款记录")) {
                if (record) return null;
                record = true;
                s = s.substring(4).replaceFirst("^\\s*:?\\s*", "");
            }
            if (s.startsWith("已退款")) {
                if (!record || returned >= 0) return null;
                String value = s.substring(3).trim();
                if (value.isEmpty() && i+1 < f.size()) value = f.get(++i);
                Matcher price = PRICE.matcher(value);
                if (!price.matches() || i+1 >= f.size()) return null;
                Long amount = AmountParser.parseAbsCents("¥" + price.group(1));
                if (amount == null) return null;
                returned = amount;
                returnedAt = PaymentPage.parseTime(f.get(i+1));
            }
            if (s.startsWith("当前状态")) {
                if (state != null) return null;
                state = s.substring(4).replaceFirst("^\\s*:?\\s*", "");
                if (state.isEmpty()) state = next;
            }
            if (s.startsWith("支付时间") || s.startsWith("转账时间")) {
                if (paidAt >= 0) return null;
                transferTime = s.startsWith("转账");
                String value = s.substring(4).replaceFirst("^\\s*:?\\s*", "");
                paidAt = PaymentPage.parseTime(value.isEmpty() ? next : value);
                if (paidAt < 0) return null;
            }
            Matcher tail = TAIL.matcher(s);
            if (tail.find()) {
                if (account != null) return null;
                account = "尾号" + tail.group(1);
            }
        }
        if (paidAt <= 0 || returnedAt < paidAt || returnedAt > now + 5000 || returned != cents
                || cents <= 0 || name == null) return null;
        if (transferTime) {
            if (!"过期已退还".equals(state) || !name.matches("转账\\s*[-—]\\s*转给.+")) return null;
            name = name.replaceFirst("^转账\\s*[-—]\\s*转给", "");
        } else if (!"已全额退款".equals(state) || name.contains("转账")) return null;
        name = Payee.clean(name);
        if (!Payee.known(name) || name.matches(".*(?:详情|账单|退款|\\d{7,}).*")) return null;
        return new Return(transferTime, paidAt, returnedAt, cents, name, account);
    }
}
