package com.jizhang.assistant.core.parse;

import com.jizhang.assistant.core.model.Txn;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 仅从一条已发生的资金动作取数。通知来源、标题及其他金额都不能独立证明交易。 */
public final class TransactionEvidence {
    private TransactionEvidence() {}
    private static final String MONEY = "(?:人民币|RMB|CNY|¥|￥)?\\s*"
            + "((?:\\d{1,3}(?:,\\d{3})+|\\d{1,10})(?:\\.\\d{1,2})?)(?![\\d.])\\s*(?:元)?";
    private static final String VERB = "转账已退回|过期已退还|退款到账|退款|退还|退回|返还|冲正|撤销交易|交易撤销"
            + "|转账汇款|汇出|汇入|收到|收款|收入|入账|到账|存入|转入|实收|返现到账|支出|消费|支付|付款|扣款|扣费"
            + "|代扣|缴费|还款|转出|取出|取现|提现|实付|刷卡|充值";
    private static final Pattern ACTION = Pattern.compile("(" + VERB + ")"
            + "(?:已成功|成功|完成|已到账|到账)?[,:，\\s]*(?:交易金额|金额|合计|共计|为|是)?[:\\s]*" + MONEY);
    private static final Pattern REVERSE = Pattern.compile("(?<![\\d.,])" + MONEY
            + "(?:的)?\\s*(支出|收入|已到账|支付成功|付款成功|扣款成功|退款成功|已退回|已退还|返现到账)(?!券)");
    private static final Pattern BLOCK = Pattern.compile("验证码|动态口令|动态码|交易密码|失败|未成功|未完成|未支付|未扣款|没有扣款"
            + "|待支付|待付款|待扣|待缴|待还|待退款|待到账|处理中|退款中|申请退款|退款申请|退还中|已取消|已关闭|交易关闭"
            + "|预授权|预扣|预缴提醒|将在|将于|即将扣|预计扣|预计支付|预计退|预计到账|拟扣|将扣|将自动|请支付|请付款|请及时|提醒您缴"
            + "|即将到期|已过期|还款日|最低还款|还款提醒|账单已出|应还|本期账单|欠费|透支提醒|停机|余额不足|余额提醒|催缴|额度提醒"
            + "|返现券|支付券|抵用券|优惠券|代金券|满减券|立减券|礼品券|现金券|奖品|抽奖|可领取|可获得|有机会|满\\d+(?:\\.\\d+)?元|立享|最高可"
            + "|本月累计|本月共|当月消费|累计消费|消费汇总|账单汇总|月度账单|本月消费|本月支出|今日累计"
            + "|尚未|未到账|未付款|未入账|未缴费|未扣费|预约|将从|即将|预计|将要|待确认|待收款|限时|有礼|有奖|可享|可得|可领|即享|即送|即可|赢取|免费提现|免息|开通|领券"
            + "|(?:今日|昨日|昨天|上月|本周|当日|本年度|本年|本期|本季|当月|半年|全年|年度|月度|每日|每月|累计|总计|合计|共计).{0,8}(?:收入|支出|消费|收款|支付|扣款|入账)");
    private static final Pattern INTENT = Pattern.compile(
            "(?:明天|明日|后天|下月|次月|下周|将|预计|应当|需要|待|尚需|请|提醒您|申请|计划|拟|建议|届时|可在|如果|若|每月|每日|每次|最多|最高|至少|限额|上限|预算|目标|累计|共计|总共)"
            + "[^,，。;；!]{0,32}(?:支付|缴费|扣款|扣费|消费|收款|入账|到账|退回|收入|支出|转入|转出|充值|还款|付款)");
    private static final Pattern COMPLETE = Pattern.compile("已(?:完成|成功)?(?:支付|付款|扣款|消费|入账|缴费|扣费|退回|退还|退款|到账|收款|还款|充值)"
            + "|(?:支付|付款|消费|扣款|扣费|缴费|退款|转账|提现|还款|充值|收款)(?:已)?(?:成功|完成)|退款到账|已到账|过期已退还|返现到账");
    private static final Pattern ACCOUNT = Pattern.compile("(?:尾号|账户|账号|卡号|卡末|储蓄卡|信用卡|借记卡|银行卡)\\D{0,5}\\d{4}|\\*{2,}\\d{4}");
    private static final Pattern PROMO_TAIL = Pattern.compile("[，,。；;！!\\s]+(?:恭喜|获赠|您获得|获得|赠送|送您|可领取|已使用|优惠券|本次优惠|享受优惠|点击领取|领取|还可享|余额提醒|当前余额|账户余额|可用余额|余额为|剩余可用|可用额度|可在支持的商户扫码退款)");
    private static final Pattern QUANTITY = Pattern.compile("^(?:小时|分钟|秒|天|日|月|年|时|分后|笔|折|次|条|张|个|积分|万|倍|%|:|券|可用|起享|立减|返现券|优惠券)");

    public static boolean blocked(String text) {
        return BLOCK.matcher(withoutEta(Lexicon.normalize(text))).find();
    }

    private static String withoutEta(String s) {
        return s.replaceAll("(?<=提现成功)[,，\\s]*预计\\d+(?:小时|分钟|个工作日)内到账", "");
    }

    public static boolean isTransferHint(String text) {
        String s = Lexicon.normalize(text);
        return !blocked(s) && Lexicon.containsAny(s, Lexicon.INTERNAL_TRANSFER_WORDS)
                && withoutEta(s).matches(".*(?:提现|还款|充值到零钱|零钱充值)(?:成功|已到账|到账成功|已完成)[。! ]*")
                && AmountParser.parseAbsCents(s) == null;
    }

    public static boolean hasBankProof(String s) {
        return ACCOUNT.matcher(s).find() && (s.contains("人民币") || s.contains("银行") || s.contains("储蓄") || s.contains("快捷支付"));
    }

    public static String transactionText(String raw, boolean bank) {
        String s = Lexicon.normalize(raw);
        Matcher tail = PROMO_TAIL.matcher(s);
        if (tail.find()) {
            String first = s.substring(0,tail.start());
            if (ACTION.matcher(first).find() && (COMPLETE.matcher(first).find()
                    || bank && ACCOUNT.matcher(first).find())) s = first;
        }
        return s;
    }

    public static ParseResult detect(String raw, boolean bank) {
        if (raw == null || raw.length() > 2048) return ParseResult.fail("通知为空或过长");
        String s = withoutEta(Lexicon.normalize(raw));
        if (s.matches(".*(?:验证码|动态口令|动态码|交易密码|失败|未成功|未扣款|已撤销|已取消|交易关闭|处理中).*"))
            return ParseResult.fail("验证信息或交易未完成");
        s = transactionText(s, bank);
        if (blocked(s) || INTENT.matcher(s).find()) return ParseResult.fail("提醒、营销或交易未完成");
        if (s.matches(".*(?:请向|请在|请于|点击|前往|扫码|请尽快|马上|立即|可以|可享|可抵|可用|记得).{0,10}(?:充值|缴费|支付|付款|还款|领取).*"))
            return ParseResult.fail("引导操作，未确认资金变动");
        ParseResult found = null;
        int start = -1, end = -1;
        for (Pattern p : new Pattern[]{ACTION, REVERSE}) {
            Matcher m = p.matcher(s);
            while (m.find()) {
                boolean forward = p == ACTION;
                String action = m.group(forward ? 1 : 2);
                String number = m.group(forward ? 2 : 1);
                if (forward && (QUANTITY.matcher(s.substring(m.end())).find()
                        || s.substring(m.end()).matches("^(?:送|赠|返|享|可|得|起|换|抵|红包|奖励|补贴|券|优惠|礼包|特权|免单|以上|以内|以下|及以上|起步|门槛|额度|限额).*"))) continue;
                if (!m.group().matches(".*(?:人民币|RMB|CNY|¥|￥|元|\\.\\d{1,2}).*")) continue;
                String prefix = s.substring(0,m.start()).trim();
                if (prefix.matches(".*(?:待|将|需|拟|预|可|未|请|应|累计|预计|本期|本月|每日|最高|至少|每笔|提醒|满|再|最多|若|如|需再|计划|准备|自动续费|希望|建议|要求|尝试|准备好|申请)$")) continue;
                boolean complete = COMPLETE.matcher((prefix.endsWith("已") ? "已" : "") + m.group()).find()
                        || prefix.endsWith("已成功") || prefix.endsWith("已完成");
                boolean account = bank && ACCOUNT.matcher(prefix).find();
                boolean directional = account && action.matches("收到|收款|收入|入账|支出|扣款|扣费|转入|转出|到账|实收|实付|汇入|汇出|退回|退还|冲正|消费|支付|代扣")
                        || action.matches("收到|实收|实付") && prefix.matches(".*(?:微信支付|支付宝|银行|您|你|已)|")
                        || !forward && prefix.matches(".*(?:有一笔|发生一笔|收到一笔)");
                boolean payee = action.matches("付款|消费|支付|扣款|转账汇款")
                        && prefix.matches(".*(?:在|向|给)[^,，;；。]{1,44}$");
                boolean bankEntry = account
                        && prefix.matches(".*(?:\\d时\\d|\\d:\\d|\\d日|网上|快捷|刷卡|POS|交易|发生).*");
                if (m.start() < end && m.end() > start) continue;
                if (found != null) return ParseResult.fail("多笔交易无法唯一识别");
                if (!complete && !directional && !payee && !bankEntry) continue;
                Long cents = AmountParser.parseAbsCents("¥" + number);
                if (cents == null || cents <= 0) continue;
                boolean refund = action.matches(".*(?:退款|退回|退还|冲正|返还|撤销).*")
                        || !forward && action.equals("已到账") && prefix.endsWith("退款");
                boolean income = refund || action.matches("收入|入账|收到|到账|已到账|转入|收款|实收|存入|汇入|返现到账");
                int direction = income ? Txn.DIR_IN : Txn.DIR_OUT;
                start = m.start();
                end = m.end();
                found = new ParseResult();
                found.amountCents = cents;
                found.direction = direction;
                found.refund = refund;
                found.success = true;
                found.reason = "资金变动：" + action;
            }
        }
        return found != null ? found : ParseResult.fail("缺少与金额对应的已发生交易");
    }
}
