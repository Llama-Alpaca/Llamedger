package com.jizhang.assistant.capture;

import android.content.Context;
import android.util.Log;

import com.jizhang.assistant.App;
import com.jizhang.assistant.core.engine.IngestEngine;
import com.jizhang.assistant.core.engine.PageMatcher;
import com.jizhang.assistant.core.parse.Payee;
import com.jizhang.assistant.core.engine.TransferEngine;
import com.jizhang.assistant.core.model.RawEvent;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.db.SqliteStore;
import com.jizhang.assistant.util.Prefs;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 采集总入口：把一条原始事件（通知/短信）走完「落原文 → 解析 → 去重 → 入账 → 退款冲销」。
 */
public final class Monitor {

    private Monitor() {}

    private static final String TAG = "JZMonitor";

    /** 单线程串行处理，保证同一笔不会被并发重复入账 */
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();

    /**
     * 记录一条通知的来源（只存包名和标题，不存正文，降低隐私风险）。
     * 目的是：即使这条通知因为包名不认识被过滤掉，也能在诊断界面看到它来过。
     */
    public static void recordSource(Context ctx, String pkg, String title, boolean watched) {
        try {
            SqliteStore store = App.db();
            if (store != null) {
                store.recordNotifySource(System.currentTimeMillis(), pkg, title, watched);
            }
        } catch (Throwable t) {
            Log.w(TAG, "记录通知来源失败", t);
        }
    }

    private static final PageMatcher PAGES = new PageMatcher();

    public static void clearPage() {
        EXEC.execute(new Runnable() { public void run() { PAGES.clear(); } });
    }

    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final Runnable EXPIRE = new Runnable() {
        public void run() { clearPage(); }
    };

    // 截图只匹配当时已有的扣款，识别失败或无法唯一匹配时不影响随后到达的交易。
    public static void windowPage(final Txn evidence) {
        EXEC.execute(new Runnable() {
            public void run() {
                SqliteStore db = App.db();
                synchronized (db) {
                    if (!Prefs.monitorEnabled(db) || !PaymentService.connected()
                            || !db.getBool("manual_window_ocr", false)) return;
                    Txn match = PageMatcher.matchWindow(evidence, System.currentTimeMillis(), db);
                    if (match != null) {
                        notifyTxn(App.get(), db, match);
                    }
                    PaymentService.feedback(match == null ? "没有唯一可补全的近期扣款，账单未改动"
                            : "已通过截图补全近期扣款");
                }
            }
        });
    }

    public static void page(final Txn evidence, final boolean manual) {
        MAIN.removeCallbacks(EXPIRE);
        MAIN.postDelayed(EXPIRE, 90000L);
        EXEC.execute(new Runnable() {
            public void run() {
                SqliteStore db = App.db();
                if (!Prefs.monitorEnabled(db) || !PaymentService.connected()) return;
                synchronized (db) {
                    Txn t = PAGES.offer(evidence, System.currentTimeMillis(), db);
                    PaymentService.mark(t != null ? "支付页文字已匹配" : "已读取支付页，暂未匹配唯一扣款");
                    if (t != null) notifyTxn(App.get(), db, t);
                    if (manual) PaymentService.feedback(t == null ? "暂未匹配到唯一的近期扣款" : "已补全账单");
                }
            }
        });
    }

    private static void notifyTxn(Context c, SqliteStore db, Txn t) {
        if (!Prefs.notifyOnRecord(db)) return;
        boolean unknown = "其他".equals(t.category) && !t.categoryEdited;
        boolean missing = !Payee.known(t.merchant);
        if (!unknown && !missing && db.getBool("only_missing", false)) {
            Notifier.cancel(c, t.id);
            return;
        }
        String text = IngestEngine.Format.money(t.amountCents) + " · "
                + (missing ? "收款方未提供" : t.merchant) + " · " + (unknown ? "待分类" : t.category);
        Notifier.record(c, "已记支出", text, t);
    }

    public static void handleAsync(final Context ctx, final RawEvent e) {
        EXEC.execute(new Runnable() {
            public void run() {
                try {
                    synchronized (App.db()) { handle(ctx, e); }
                } catch (Throwable t) {
                    Log.e(TAG, "处理失败", t);
                }
            }
        });
    }

    public static IngestEngine.Result handle(Context ctx, RawEvent e) {
        SqliteStore store = App.db();
        if (store == null) return null;

        // 总开关
        if (!Prefs.monitorEnabled(store)) {
            Log.i(TAG, "自动记账已关闭，忽略本次事件");
            return null;
        }

        // 同一通知可能被系统重复回调，用 key+时间 做幂等
        if (e.dedupeKey != null && store.rawEventExists(e.dedupeKey)) {
            return null;
        }
        long rawId = store.insertRawEvent(e);
        e.id = rawId;

        IngestEngine.Result res;
        try {
            res = IngestEngine.ingest(e, store, App.refundPolicy());
        } catch (Throwable t) {
            Log.e(TAG, "入账异常", t);
            e.parsed = 2;
            store.updateRawEvent(e);
            return null;
        }

        if (res != null && res.parsed) {
            e.parsed = 1;
        } else if (TransferEngine.noteHintIfInternalTransfer(e, res == null ? null : res.parse, store)) {
            // 微信/支付宝只说「零钱提现已到账」却不给金额：
            // 记一条线索，等银行那侧「收款」到达时据此判定为转账。
            e.parsed = 3;
            Log.i(TAG, "识别为无金额的转账通知，已记下线索");
        } else {
            e.parsed = 2;
        }
        store.updateRawEvent(e);

        if (res != null && res.parsed && res.txn != null && res.txn.isOut() && !res.txn.isTransfer) {
            Txn filled = PAGES.offer(null, System.currentTimeMillis(), store);
            if (filled != null) PaymentService.mark("支付页文字已匹配");
            notifyTxn(ctx, store, filled != null && filled.id == res.txnId ? filled : res.txn);
        } else if (res != null && res.parsed && !res.duplicate && Prefs.notifyOnRecord(store)) {
            String title;
            if (res.refundMatched) {
                title = res.originalRemoved ? "已撤销一笔支出" : "已冲减一笔支出";
            } else {
                title = res.txn != null && res.txn.direction == Txn.DIR_IN ? "记了一笔收入" : "记了一笔支出";
            }
            Notifier.record(ctx, title, res.message, null);
        }
        Log.i(TAG, "处理完成");
        return res;
    }
}
