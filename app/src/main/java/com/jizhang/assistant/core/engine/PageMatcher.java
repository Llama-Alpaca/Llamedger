package com.jizhang.assistant.core.engine;

import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.Payee;
import java.util.List;

/** 先到的页面最多在内存等 90 秒。永远不从浏览页面新建支出。 */
public final class PageMatcher {
    private static final long WINDOW = 90000L;
    private Txn waiting;

    public void clear() { waiting = null; }

    public static Txn matchWindow(Txn page, long now, TxnStore store) {
        if (page == null || page.amountCents <= 0 || !Payee.known(page.merchant)) return null;
        return new PageMatcher().match(page, now, store, true);
    }

    public Txn offer(Txn page, long now, TxnStore store) {
        return match(page, now, store, false);
    }

    private Txn match(Txn page, long now, TxnStore store, boolean windowOnly) {
        if (page != null) waiting = page;
        if (waiting == null || Math.abs(now - waiting.createdAt) > WINDOW) {
            clear();
            return null;
        }
        List<Txn> recent = store.findRecentByDirection(Txn.DIR_OUT, now - WINDOW - 60000, now + 60000, 200);
        Txn match = null;
        for (Txn row : recent) {
            if (!row.autoCreated || !row.isActive() || row.isTransfer || row.originalTxnId != 0
                    || row.channels == 0 || row.amountCents != waiting.amountCents
                    || Math.abs(row.createdAt - waiting.createdAt) > WINDOW
                    || DedupeEngine.conflicts(row, waiting)) continue;
            if (match != null || !DedupeEngine.explainable(row, waiting)) {
                clear();
                return null;
            }
            match = row;
        }
        if (match == null) return null;
        if (windowOnly && (match.createdAt > waiting.createdAt || match.merchantEdited
                || (Payee.known(match.merchant)
                && !Payee.platform(match.merchant)))) return null;
        if (windowOnly || (match.channels & Txn.PAGE) == 0 || waiting.note != null && !waiting.note.isEmpty()) {
            DedupeEngine.enrich(match, waiting, store);
        }
        clear();
        return match;
    }
}
