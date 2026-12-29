package com.jizhang.assistant.core.engine;

import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.Lexicon;

import com.jizhang.assistant.core.parse.Payee;
import java.util.List;

/**
 * 去重引擎。
 *
 * 同一笔支出经常会同时惊动两个通道：招行 App 通知报一次、微信通知再报一次，
 * 若不去重会重复记账。这里按「金额 + 方向 + 时间邻近 + 商户/渠道可解释」判定重复，
 * 并在新数据信息更全时回填商户名等字段（而不是简单丢弃）。
 */
public final class DedupeEngine {

    private DedupeEngine() {}

    /** 跨通道去重窗口（毫秒） */
    private static final long CROSS_WINDOW = 5 * 60 * 1000L;
    /** 同通道去重窗口，同一渠道的重复推送间隔更短 */
    private static final long SAME_WINDOW = 3 * 60 * 1000L;

    public static class DupResult {
        public boolean duplicate;
        public Txn existing;
        public String reason = "";
    }

    /**
     * @param recent 同一时间区间内的近期流水（调用方限定 direction 与时间范围）
     */
    public static DupResult check(Txn incoming, List<Txn> recent) {
        DupResult r = new DupResult();
        if (incoming == null || recent == null) return r;

        for (Txn o : recent) {
            if (o == null || o.id == incoming.id) continue;
            if (o.direction != incoming.direction || !o.autoCreated || o.channels == 0) continue;
            if (o.isOut() && !o.isActive()) continue;
            if (!o.isOut() && (o.originalTxnId != 0 || "退款".equals(o.category))
                    != "退款".equals(incoming.category)) continue;
            if (conflicts(o, incoming)) continue;
            if (o.amountCents != incoming.amountCents) continue;
            // 一笔是转账、一笔是消费，即便金额相同也不是同一件事
            if (o.isTransfer != incoming.isTransfer) continue;

            long window;
            long dt;
            boolean sameSource = (o.channels & incoming.channels) != 0;
            if (sameSource) {
                // 同通道：必须交易时间对得上
                dt = Math.abs(incoming.occurredAt - o.occurredAt);
                window = SAME_WINDOW;
                if (o.isOut() && !o.isTransfer && Math.abs(o.createdAt - incoming.createdAt) > 5000
                        && (Payee.known(o.merchant) || !Payee.known(incoming.merchant))) continue;
            } else {
                // 跨通道：招行通知的时间是从文案里解析的，微信/支付宝通知往往没带时间
                // 只能用接收时间，两者天然可能对不齐。取「交易时间差」和「入库时间差」
                // 中较小的那个，任一维度对得上即认为时间邻近。
                long byOccur = Math.abs(incoming.occurredAt - o.occurredAt);
                long byIngest = Math.abs(incoming.createdAt - o.createdAt);
                dt = byOccur <= CROSS_WINDOW * 2 ? Math.min(byOccur, byIngest) : byOccur;
                window = CROSS_WINDOW;
            }
            if (dt > window) continue;

            if (!explainable(o, incoming)) continue;

            // 多个候选时不凭金额选第一条。
            if (r.duplicate) return new DupResult();
            r.duplicate = true;
            r.existing = o;
            r.reason = "金额方向一致，时间相差 " + (dt / 1000) + " 秒，"
                    + (sameSource ? "同通道" : "跨通道") + "判定为同一笔";
        }
        return r;
    }

    /** 不匹配明确不同的支付钱包或银行卡。 */
    public static boolean conflicts(Txn a, Txn b) {
        if (a.viaWechat() && b.viaAlipay() || a.viaAlipay() && b.viaWechat()) return true;
        if (walletConflict(a, b) || walletConflict(b, a)) return true;
        return card(a.account) && card(b.account) && !a.account.equals(b.account);
    }

    private static boolean walletConflict(Txn bank, Txn payment) {
        if (bank.merchant == null) return false;
        if (payment.viaWechat() && bank.merchant.matches("支付宝(?:中国)?")) return true;
        return payment.viaAlipay() && bank.merchant.matches("微信(?:支付)?|财付通");
    }

    private static boolean card(String s) {
        return s != null && s.matches("尾号[0-9]{4}");
    }

    public static boolean explainable(Txn a, Txn b) {
        if (!Payee.known(a.merchant) || !Payee.known(b.merchant)) return true;
        if (Payee.platform(a.merchant) != Payee.platform(b.merchant)
                && ((a.channels | b.channels) & Txn.PAGE) != 0) return true;
        String left = LocalClassifier.key(a.merchant), right = LocalClassifier.key(b.merchant);
        return left.contains(right) || right.contains(left);
    }

    /** 只合并信息，不改变原金额、备注、退款和配对关系。 */
    public static void enrich(Txn existing, Txn incoming, TxnStore store) {
        boolean betterName = Payee.known(incoming.merchant) && (!Payee.known(existing.merchant)
                || incoming.merchant.contains(existing.merchant) && incoming.merchant.length() > existing.merchant.length());
        if (Payee.platform(existing.merchant) && Payee.known(incoming.merchant)
                && !Payee.platform(incoming.merchant)) betterName = true;
        if (!existing.merchantEdited && betterName) existing.merchant = incoming.merchant;
        if (!existing.accountEdited && incoming.account != null && (existing.account == null || existing.account.isEmpty()
                || card(incoming.account) && !card(existing.account))) {
            existing.account = incoming.account;
        }
        if (!existing.categoryEdited && existing.isOut() && !existing.isTransfer && existing.isActive()
                && (betterName || "其他".equals(existing.category) || Payee.product(incoming.note) != null)) {
            String details = Payee.product(incoming.note) != null ? incoming.note : existing.note;
            String label = LocalClassifier.predict(existing, details, store);
            if ("其他".equals(label) && "其他".equals(existing.category)) {
                label = LocalClassifier.predict(existing, incoming.note, store);
            }
            if (label != null && !"其他".equals(label)) existing.category = label;
        }
        existing.channels |= incoming.channels;
        existing.confidence = Math.max(existing.confidence, incoming.confidence);
        existing.dedupeKey = buildKey(existing);
        existing.updatedAt = System.currentTimeMillis();
        store.updateTxn(existing);
    }

    /** 生成去重指纹（存库便于排查） */
    public static String buildKey(Txn t) {
        long bucket = t.occurredAt / CROSS_WINDOW;   // 按去重窗口分档
        return t.direction + "|" + t.amountCents + "|" + bucket + "|" + norm(t.merchant);
    }

    private static String norm(String s) {
        if (s == null) return "";
        return Lexicon.normalize(s).toLowerCase().replace(" ", "");
    }
}
