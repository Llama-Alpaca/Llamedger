package com.jizhang.assistant.core.parse;

import com.jizhang.assistant.core.model.Txn;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 页面只作为近期扣款的补充证据。只保留金额、商户、商品和卡尾号。 */
public final class PaymentPage {
    private PaymentPage() {}
    private static final Pattern LABEL = Pattern.compile("商户全称|商户名称|商家名称|商家|收款方|收款人|交易对方|商户|商品说明|商品名称|商品");
    private static final Pattern MONEY = Pattern.compile("^(?:支付成功|付款成功|实付金额|付款金额|支付金额|实付|支出)?\\s*:?\\s*[-−]?\\s*(?:[¥￥]|人民币)?\\s*(\\d{1,8}(?:\\.\\d{1,2})?)\\s*元?$");
    private static final Pattern CARD = Pattern.compile("(?:银行卡|银行|储蓄卡|信用卡|尾号)\\s*[(尾号 ]*(\\d{4})(?!\\d)");

    public static Txn parse(String pkg, List<String> lines, long now) {
        if (!"com.tencent.mm".equals(pkg) && !"com.eg.android.AlipayGphone".equals(pkg)) return null;
        List<String> fields = new ArrayList<>();
        boolean success = false;
        for (String line : lines) {
            for (String part : line.split("[\\r\\n]+")) {
                String s = Lexicon.normalize(part);
                if (s.isEmpty()) continue;
                if (s.length() > 120 || fields.size() >= 70
                        || s.matches(".*(?:验证码|密码|退款|转账|提现|还款|充值|红包|收款成功|付款失败|交易关闭|聊天记录|发送消息).*")) return null;
                if (s.matches("(?:微信|支付宝)?(?:支付|付款)成功(?:\\s*[¥￥]?\\s*\\d+(?:\\.\\d{1,2})?元?)?")) success = true;
                fields.add(s);
            }
        }
        if (!success) return null;
        String merchant = null, product = null, card = null;
        long cents = 0;
        int moneyAt = -1;
        for (int i = 0; i < fields.size(); i++) {
            String field = fields.get(i);
            String next = i + 1 < fields.size() ? fields.get(i + 1) : "";
            String prior = i > 0 ? fields.get(i - 1) : "";
            if (LABEL.matcher(field.replaceFirst(":$", "")).matches() && !next.isEmpty()) {
                field = field.replaceFirst(":$", "") + ":" + next;
            }
            String name = Payee.extract(field);
            if (name != null) {
                if (merchant != null && !merchant.equals(name)) return null;
                merchant = name;
            }
            String item = Payee.product(field);
            if (item != null) product = item;
            Matcher last = CARD.matcher(field);
            if (last.find()) card = "尾号" + last.group(1);
            Matcher amount = MONEY.matcher(field);
            if (amount.matches() && (field.matches(".*[¥￥元.].*") || prior.matches("[¥￥]|实付|付款金额|支付金额"))) {
                Long value = AmountParser.parseAbsCents("¥" + amount.group(1));
                if (value == null || value == 0 || cents != 0 && cents != value) return null;
                cents = value;
                moneyAt = i;
            }
        }
        if (moneyAt < 0) return null;
        // 金额和货币符号有时分别是两个控件。
        if (moneyAt > 0 && fields.get(moneyAt - 1).matches("[¥￥]")) moneyAt--;
        // 常见无标签版式为「支付成功 / 门店名 / ￥金额」。
        if (merchant == null && moneyAt >= 2 && fields.get(moneyAt - 2).matches("支付成功|付款成功")) {
            String candidate = fields.get(moneyAt - 1);
            if (!candidate.matches(".*(?:完成|优惠|随机|银行卡|方式|查看|服务|详情|积分|奖励|返回|[¥￥:]).*"))
                merchant = Payee.clean(candidate);
        }
        if (!Payee.known(merchant)) return null;
        Txn evidence = new Txn();
        evidence.channels = Txn.PAGE | ("com.tencent.mm".equals(pkg) ? Txn.PAGE_WECHAT : Txn.PAGE_ALIPAY);
        evidence.merchant = merchant;
        evidence.account = card;
        evidence.note = product == null ? "" : "商品:" + product;
        evidence.amountCents = cents;
        evidence.occurredAt = evidence.createdAt = now;
        return evidence;
    }
}
