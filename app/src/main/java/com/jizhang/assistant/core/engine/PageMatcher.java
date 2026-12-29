package com.jizhang.assistant.core.engine;

import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.Payee;
import java.util.ArrayList;
import java.util.List;

/** 先到的页面最多在内存等 90 秒。永远不从浏览页面新建支出。 */
public final class PageMatcher {
    private static final long WINDOW = 90000L;
    private static final long HISTORY = 7L * 86400000;
    public static final String EXPIRED = "已识别付款，超过 7 天补全范围，未改账";
    public static boolean expired(long at, long now) {
        return at > 0 && now - at > HISTORY;
    }

    private Txn waiting;

    /** 手动核对带支付时间的微信详情。无日期的成功页仍受 90 秒限制。 */
    public static Txn manualDetail(Txn page, long now, TxnStore store) {
        return manualDetail(page, now, store, true);
    }

    /** 仅预检，使用与最终写入相同的唯一匹配条件。 */
    public static boolean canComplete(Txn page, boolean detail, long now, TxnStore store) {
        if (detail) return manualDetail(page, now, store, false) != null;
        return !matchCards(java.util.Collections.singletonList(page), now, store, true, false).isEmpty();
    }

    private static Txn manualDetail(Txn page, long now, TxnStore store, boolean apply) {
        if (page == null || !Payee.known(page.merchant) || page.amountCents <= 0
                || now < page.createdAt || now - page.createdAt > WINDOW) return null;
        if (isRecent(page)) return new PageMatcher().match(page, now, store, true, apply);
        if (!page.viaWechat() || page.occurredAt > now || now - page.occurredAt > HISTORY) return null;
        List<Txn> rows = store.findRecentByDirection(Txn.DIR_OUT, page.occurredAt - 60000,
                page.occurredAt + 60000, 200);
        if (rows.size() >= 200) return null;
        Txn selected = null;
        for (Txn row : rows) {
            if (!row.autoCreated || row.createdAt > page.createdAt || !row.viaWechat() || row.isTransfer || row.originalTxnId != 0
                    || row.amountCents != page.amountCents || DedupeEngine.conflicts(row,page)) continue;
            if (selected != null) return null;
            selected = row;
        }
        if (selected == null || !selected.isActive() || selected.merchantEdited || !missingMerchant(selected)
                || !DedupeEngine.explainable(selected,page)) return null;
        if (apply) DedupeEngine.enrich(selected, page, store);
        return selected;
    }

    public void clear() { waiting = null; }

    public static Txn matchWindow(Txn page, long now, TxnStore store) {
        if (page == null || page.amountCents <= 0 || !Payee.known(page.merchant)) return null;
        return new PageMatcher().match(page, now, store, true, true);
    }

    public Txn offer(Txn page, long now, TxnStore store) {
        return match(page, now, store, false, true);
    }

    private Txn match(Txn page, long now, TxnStore store, boolean windowOnly, boolean apply) {
        if (page != null) waiting = page;
        if (waiting == null || Math.abs(now - waiting.createdAt) > WINDOW
                || !isRecent(waiting)) {
            clear();
            return null;
        }
        List<Txn> recent = store.findRecentByDirection(Txn.DIR_OUT, now - WINDOW - 60000, now + 60000, 200);
        Txn match = null;
        for (Txn row : recent) {
            if (!row.autoCreated || !row.isActive() || row.isTransfer || row.originalTxnId != 0
                    || row.channels == 0 || row.amountCents != waiting.amountCents
                    || Math.abs(row.createdAt - waiting.createdAt) > WINDOW
                    || Math.abs(row.occurredAt - waiting.occurredAt) > WINDOW
                    || DedupeEngine.conflicts(row, waiting)) continue;
            if (match != null || !DedupeEngine.explainable(row, waiting)) {
                clear();
                return null;
            }
            match = row;
        }
        if (match == null) return null;
        if (match.merchantEdited || windowOnly && (match.createdAt > waiting.createdAt
                || !missingMerchant(match))) {
            clear();
            return null;
        }
        if (windowOnly || (match.channels & Txn.PAGE) == 0 || waiting.note != null && !waiting.note.isEmpty()) {
            if (apply) DedupeEngine.enrich(match, waiting, store);
        }
        clear();
        return match;
    }

    public static boolean isRecent(Txn page) {
        long age = page.createdAt - page.occurredAt;
        return age >= -5000 && age <= WINDOW;
    }

    /** 同屏卡片必须与已入账扣款双向唯一。分钟标签覆盖该分钟，不允许跨卡借时间。 */
    public static List<Txn> matchCards(List<Txn> cards, long now, TxnStore store) {
        return matchCards(cards, now, store, false);
    }

    public static List<Txn> matchCards(List<Txn> cards, long now, TxnStore store, boolean manual) {
        return matchCards(cards, now, store, manual, true);
    }

    private static List<Txn> matchCards(List<Txn> cards, long now, TxnStore store, boolean manual, boolean apply) {
        List<Txn> changed = new ArrayList<>();
        if (cards.isEmpty()) return changed;
        long span = manual ? HISTORY : WINDOW + 60000;
        int limit = manual ? 1000 : 200;
        List<Txn> rows = store.findRecentByDirection(Txn.DIR_OUT, now - span, now + 5000, limit);
        if (rows.size() >= limit) return changed;
        int[] counts = new int[cards.size()];
        int[] uses = new int[rows.size()];
        int[] selected = new int[cards.size()];
        for (int i = 0; i < cards.size(); i++) {
            Txn page = cards.get(i);
            if (page.occurredAt > page.createdAt || now - page.occurredAt >= span
                    || now < page.createdAt || now - page.createdAt > WINDOW) continue;
            for (int j = 0; j < rows.size(); j++) {
                Txn row = rows.get(j);
                if (!row.autoCreated || row.channels == 0 || row.isTransfer || row.originalTxnId != 0
                        || (row.channels & Txn.UNION) != 0
                        || page.account == null && !row.viaWechat()
                        || "微信零钱".equals(page.account) && (!row.viaWechat() || (row.channels & (Txn.BANK | Txn.SMS)) != 0)
                        || row.createdAt > page.createdAt
                        || now - row.createdAt > WINDOW && (!manual || !row.viaWechat())
                        || row.amountCents != page.amountCents || DedupeEngine.conflicts(row, page)
                        || row.occurredAt < page.occurredAt || row.occurredAt >= page.occurredAt + 60000) continue;
                counts[i]++;
                uses[j]++;
                selected[i] = j;
            }
        }
        for (int i = 0; i < cards.size(); i++) {
            if (counts[i] != 1 || uses[selected[i]] != 1) continue;
            Txn row = rows.get(selected[i]), page = cards.get(i);
            if (!row.isActive() || row.merchantEdited || !missingMerchant(row)
                    || page.merchant.equals(row.merchant) || !DedupeEngine.explainable(row, page)) continue;
            if (apply) DedupeEngine.enrich(row, page, store);
            changed.add(row);
        }
        return changed;
    }

    private static boolean missingMerchant(Txn row) {
        return !Payee.known(row.merchant) || Payee.platform(row.merchant);
    }

    public static boolean needsWindow(String pkg, long now, TxnStore store) {
        return needsWindow(pkg, now, store, false);
    }

    public static boolean needsWindow(String pkg, long now, TxnStore store, boolean manual) {
        long span = manual && "com.tencent.mm".equals(pkg) ? HISTORY : WINDOW;
        for (Txn row : store.findRecentByDirection(Txn.DIR_OUT, now - span - 60000, now + 60000, 1000)) {
            if (!row.autoCreated || !row.isActive() || row.isTransfer || row.originalTxnId != 0
                    || row.channels == 0 || row.merchantEdited || !missingMerchant(row)
                    || row.createdAt > now || now - row.createdAt > span
                    || now - row.createdAt > WINDOW && !row.viaWechat()) continue;
            if ("com.tencent.mm".equals(pkg) ? !row.viaAlipay() : !row.viaWechat()) return true;
        }
        return false;
    }
}
