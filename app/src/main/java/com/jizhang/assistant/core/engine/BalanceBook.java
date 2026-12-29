package com.jizhang.assistant.core.engine;

import com.jizhang.assistant.core.model.Txn;
import java.util.LinkedHashMap;
import java.util.Map;

/** 每个账户有独立的余额校准时刻。按实际现金流计算，和月份筛选无关。 */
public final class BalanceBook {
    public static final class Account {
        public final String name;
        public final long since;
        public long cents;
        Account(String name, long cents, long since) {
            this.name = name;
            this.cents = cents;
            this.since = since;
        }
    }

    public final Map<String, Account> accounts = new LinkedHashMap<>();
    public int unmatched;
    public long earliest = Long.MAX_VALUE;

    public static String key(String name) {
        return "微信支付".equals(name) || "微信零钱".equals(name) ? "微信" : name;
    }

    public void add(String name, long cents, long since) {
        accounts.put(key(name), new Account(name,cents,since));
        earliest = Math.min(earliest, since);
    }

    public boolean canMove(String from, String to) {
        return accounts.containsKey(key(from)) && accounts.containsKey(key(to))
                && !key(from).equals(key(to));
    }

    public long total() {
        long value = 0;
        for (Account a : accounts.values()) value += a.cents;
        return value;
    }

    public void apply(Txn row, long now) {
        if (row.occurredAt < earliest || row.occurredAt > now
                || row.status == Txn.STATUS_VOIDED && row.refundedCents == 0) return;
        Account source = accounts.get(key(row.account));
        if (row.isTransfer && row.transferTo != null) {
            if (!canMove(row.account, row.transferTo)) { unmatched++; return; }
            Account dest = accounts.get(key(row.transferTo));
            if (row.occurredAt >= source.since) source.cents -= row.amountCents;
            if (row.occurredAt >= dest.since) dest.cents += row.amountCents;
            return;
        }
        if ((row.isTransfer && row.pairTxnId == 0) || source == null) {
            unmatched++;
            return;
        }
        // 全额退款的原支出仍有资金流出。退款到账按自己的发生时间计入，避免跨校准日重复抵扣。
        if (row.occurredAt >= source.since) source.cents += row.signedCents();
    }
}
