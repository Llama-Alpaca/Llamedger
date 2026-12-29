package com.jizhang.assistant.capture;

import android.content.Context;
import android.util.Log;

import com.jizhang.assistant.App;
import com.jizhang.assistant.core.engine.IngestEngine;
import com.jizhang.assistant.core.engine.PageMatcher;
import com.jizhang.assistant.core.engine.RefundEngine;
import com.jizhang.assistant.core.parse.Payee;
import com.jizhang.assistant.core.parse.WechatPage;
import com.jizhang.assistant.core.engine.TransferEngine;
import com.jizhang.assistant.core.model.RawEvent;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.db.SqliteStore;
import com.jizhang.assistant.util.Prefs;

import java.util.List;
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
    public static void windowPage(final Txn evidence, final long token) {
        EXEC.execute(new Runnable() {
            public void run() {
                SqliteStore db = App.db();
                synchronized (db) {
                    if (!LlmCapture.permitted(token, false)) return;
                    long now = System.currentTimeMillis();
                    if (PageMatcher.expired(evidence.occurredAt, now)) {
                        PaymentService.feedback(PageMatcher.EXPIRED);
                        return;
                    }
                    Txn match = PageMatcher.manualDetail(evidence, now, db);
                    if (match != null) {
                        notifyTxn(App.get(), db, match);
                    }
                    PaymentService.feedback(match == null ? "未找到金额、时间和渠道唯一匹配的待补全扣款"
                            : "已通过截图补全账单");
                }
            }
        });
    }

    // 按截图时刻匹配，避免误用识别期间新增的同额交易。
    static void llmOutcome(final com.jizhang.assistant.core.llm.LlmOutcome outcome,
                           final long capturedAt, final long token, final boolean cloud) {
        EXEC.execute(new Runnable() {
            public void run() {
                SqliteStore db = App.db();
                synchronized (db) {
                    if (!LlmCapture.permitted(token, cloud)) return;
                    long now = System.currentTimeMillis();
                    List<Txn> cards = new java.util.ArrayList<>();
                    List<Txn> matched = new java.util.ArrayList<>();
                    for (com.jizhang.assistant.core.llm.LlmOutcome.Entry e : outcome.entries) {
                        if (!"expense".equals(e.kind) || !Payee.known(e.merchant) || e.amountCents <= 0
                                || !(e.confidence >= com.jizhang.assistant.core.llm.LlmOutcome.MIN_AUTO_CONFIDENCE)
                                || e.occurredAt <= 0 || e.occurredAt > capturedAt
                                || now - e.occurredAt > 7L * 86400000L) continue;
                        Txn evidence = evidenceOf(outcome.pkg, e, capturedAt);
                        if (e.detail) {
                            Txn row = PageMatcher.manualDetail(evidence, now, db);
                            if (row != null) matched.add(row);
                        } else cards.add(evidence);
                    }
                    if (!cards.isEmpty()) matched.addAll(PageMatcher.matchCards(cards, now, db, true));
                    for (Txn row : matched) notifyTxn(App.get(), db, row);
                    PaymentService.feedback(matched.isEmpty() ? "未找到时间、金额和渠道唯一匹配的待补全扣款"
                            : "已补全 " + matched.size() + " 笔商户"
                            + (matched.size() < outcome.cardCount ? "，其余卡片未改动" : ""));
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
                    if (!manual && !PageMatcher.isRecent(evidence)) {
                        PaymentService.mark("已跳过非近期支付");
                        return;
                    }
                    long now = System.currentTimeMillis();
                    if (manual && PageMatcher.expired(evidence.occurredAt, now)) {
                        PaymentService.feedback(PageMatcher.EXPIRED);
                        return;
                    }
                    Txn t = manual ? PageMatcher.manualDetail(evidence, now, db) : PAGES.offer(evidence, now, db);
                    if (!manual) PaymentService.mark(t != null ? "支付页文字已匹配" : "已读取支付页，暂未匹配唯一扣款");
                    if (t != null) notifyTxn(App.get(), db, t);
                    if (manual) PaymentService.feedback(t == null ? "没有唯一匹配的待补全扣款，请核对支付时间和金额" : "已补全账单");
                }
            }
        });
    }

    public static void cards(final List<Txn> cards, final boolean manual) {
        cards(cards,manual,false,0);
    }

    static void cards(final List<Txn> cards, final boolean manual, final boolean screenshot, final long token) {
        EXEC.execute(new Runnable() {
            public void run() {
                SqliteStore db = App.db();
                synchronized (db) {
                    if (!PaymentService.connected() || !Prefs.monitorEnabled(db)
                            || !manual && !db.getBool("auto_page", true)
                            || screenshot && !LlmCapture.permitted(token, false)) return;
                    long now = System.currentTimeMillis();
                    boolean allOld = manual && !cards.isEmpty();
                    for (Txn card : cards) allOld &= PageMatcher.expired(card.occurredAt, now);
                    if (allOld) {
                        PaymentService.feedback(PageMatcher.EXPIRED);
                        return;
                    }
                    List<Txn> matched = PageMatcher.matchCards(cards, now, db, manual);
                    for (Txn row : matched) notifyTxn(App.get(), db, row);
                    String result = matched.isEmpty() ? "卡片与待补全扣款不匹配，请打开对应账单详情"
                            : "已通过微信支付卡片补全 " + matched.size() + " 笔";
                    if (manual) PaymentService.feedback(result);
                    else PaymentService.mark(result);
                }
            }
        });
    }

    static Txn evidenceOf(String pkg, com.jizhang.assistant.core.llm.LlmOutcome.Entry e, long now) {
        Txn ev = new Txn();
        ev.merchant = e.merchant; ev.amountCents = e.amountCents; ev.occurredAt = e.occurredAt;
        ev.createdAt = now; ev.account = e.account; ev.confidence = (int) Math.round(e.confidence * 100);
        ev.channels = Txn.PAGE | ("com.tencent.mm".equals(pkg) ? Txn.PAGE_WECHAT : Txn.PAGE_ALIPAY);
        return ev;
    }

    public static void returnPage(final WechatPage.Return page) {
        EXEC.execute(new Runnable() {
            public void run() {
                SqliteStore db = App.db();
                if (!PaymentService.connected() || !Prefs.monitorEnabled(db)) return;
                try {
                    RefundEngine.Outcome out = db.reconcile(page, App.refundPolicy());
                    if (out.removed) Notifier.cancel(App.get(), out.originalTxnId);
                    PaymentService.feedback(page.label() + " · " + (out.matched
                            ? (out.removed ? "已冲销原支出" : "已标为待确认") : out.rejectHint));
                } catch (RuntimeException error) {
                    PaymentService.feedback("退款核对异常，请在流水明细中检查");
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
        if (missing && t.viaWechat() && PaymentService.connected()) {
            text += "\n打开微信单笔账单，点控制中心的「补全账单」";
            if (android.os.Build.VERSION.SDK_INT >= 34 && !db.getBool("manual_window_ocr",false))
                text += "。如读不到文字，请在羊驼设置中开启截图识别";
        }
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
                title = !Prefs.autoRemoveRefund(store) ? "退款待确认"
                        : res.originalRemoved ? "已撤销一笔支出" : "已冲减一笔支出";
            } else {
                title = res.txn != null && res.txn.direction == Txn.DIR_IN ? "记了一笔收入" : "记了一笔支出";
            }
            Notifier.record(ctx, title, res.message, null);
        }
        Log.i(TAG, "处理完成");
        return res;
    }
}
