package com.jizhang.assistant.core.llm;

import com.jizhang.assistant.core.parse.Payee;
import com.jizhang.assistant.core.parse.PaymentPage;
import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 单张付款凭证的本地证据。金额、时间和账户都不由云端提供。 */
final class ReceiptFacts {
    private static final Pattern TAIL = Pattern.compile("(?:[(（]|尾号)(\\d{4})(?:[)）]|$)");
    private static final Pattern CASH = Pattern.compile(
            "(?:现金支付|现金自付|实际扣款|银行卡支付|零钱支付)(?:金额)?:?[¥￥]?(\\d{1,8}\\.\\d{2})元?");
    private static final Pattern QR = Pattern.compile("^扫(?:二维)?码付款[-－—]?给(.+)$");
    final String title, alternative, account;
    final long cents;
    final boolean canAsk;

    private ReceiptFacts(String title, long cents, String account, boolean localOnly) {
        this.title = title;
        this.cents = cents;
        this.account = account;
        // 图标偶尔被读成一个字母或数字。真实品牌也可能带前缀，不能直接删掉。
        alternative = title.replaceFirst("^[a-zA-Z0-9](?=[\\u4e00-\\u9fff]{2,})", "");
        canAsk = !localOnly && !title.equals(alternative)
                && alternative.matches("[\\u4e00-\\u9fff]{2,28}")
                && alternative.matches(".*(?:店|商场|超市|公司|餐饮|美食|面馆|咖啡|便利|京东|淘宝|外卖|商城|商行|商贸|饭馆|餐厅)$");
    }

    static ReceiptFacts read(CardSegmenter.Block b) {
        int amountIndex = -1, methods = 0;
        long amount = 0, cash = -1;
        boolean medical = false, split = false, success = false;
        String account = null, qr = null;
        for (int i = 0; i < b.lines.size(); i++) {
            String s = b.lines.get(i).replaceAll("\\s+", "").replace('：', ':');
            if (s.contains("退款") && !s.endsWith("可在支持的商户扫码退款")) return null;
            if (s.matches(".*(?:已退|交易取消|处理中|待收款|支付中|未完成|过期|已取消|退还|退回|已撤销|已关闭|失败|待支付|待付款|未支付|转账|收款到账|记账日报|优惠券|返现券|昨日支出).*")) return null;
            split |= s.matches(".*(?:医保|统筹|个人账户|个人支付|社保).*");
            medical |= s.matches(".*(?:医保|统筹|个人账户|个人支付|医院|药房|药店|医疗|诊所|门诊|社保).*");
            success |= s.matches("(?:当前状态:?)?(?:支付成功|付款成功|对方已收款)");
            if (!b.detail && s.startsWith("当前状态")
                    && !s.matches("当前状态:?(?:支付成功|付款成功)?(?:对方已收款)?")) return null;
            Matcher q = QR.matcher(s);
            if (b.detail && q.matches()) {
                if (qr != null) return null;
                qr = q.group(1);
            }
            boolean method = b.detail ? s.matches("(?:支付|付款)[方万]式.*") : CardSegmenter.METHOD.matcher(s).matches();
            if (method) {
                if (!b.detail && !s.matches("使用.*(?:卡|零钱通?|银行|銀行|余额|分付|花呗|信用付|支付分|亲属卡).*支(?:付)?")) return null;
                if (++methods > 1 || !b.detail && i != 1) return null;
                Matcher tail = TAIL.matcher(s);
                if (tail.find()) {
                    account = "尾号" + tail.group(1);
                    if (tail.find()) return null;
                } else if (s.contains("零钱")) account = "微信零钱";
            }
            Matcher m = CardSegmenter.MONEY.matcher(s);
            if (m.matches()) {
                if (amountIndex >= 0 || b.detail && !s.matches("[-−－¥￥].*")) return null;
                amountIndex = i;
                amount = new BigDecimal(m.group(1)).movePointRight(2).longValueExact();
            }
            Matcher c = CASH.matcher(s);
            if (c.matches()) {
                if (cash >= 0) return null;
                cash = new BigDecimal(c.group(1)).movePointRight(2).longValueExact();
            }
        }
        if (methods != 1 || amountIndex < 0 || amount <= 0 || b.detail && !success
                || !b.detail && amountIndex != 2) return null;
        // 医保拆分必须有明确的实际扣款，普通医院消费无拆分字段仍可本机识别。
        if (split && cash < 0) return null;
        if (cash >= 0) {
            if (cash == 0 || cash > amount) return null;
            amount = cash;
        }
        String name = qr != null ? qr : b.detail ? PaymentPage.detailTitle(b.lines, amountIndex) : b.lines.get(0).trim();
        if (!Payee.known(name) || name.length() > 48 || name.matches(".*(?:广告|返现|提醒|充值|红包|提现|还款|领券|奖励|积分|到账).*")
                || name.matches(".*(?:微信支付|支付服务|支付成功|付款成功|支付金额|交易时间|信用卡|收款人|未知商户|支付提醒|订单号|详情|详信|账单|日报|设置|优惠|支付方式|付款方式|支付时间|收款方|二维码|当前状态|对方已|交易单号|商户单号|商户全称|手机号|身份证|地址|电话|备注|留言|验证码|密码|尾号|银行卡|\\d{5,}|[¥￥*:：@]).*")) return null;
        return new ReceiptFacts(Payee.clean(name), amount, account, medical || qr != null || cash >= 0);
    }

    LlmOutcome.Entry entry(CardSegmenter.Block b, String merchant, double confidence) {
        return new LlmOutcome.Entry(b.detail, "expense", merchant, cents, b.occurredAt, account, confidence, "");
    }
}
