package com.jizhang.assistant.ui;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.jizhang.assistant.App;
import com.jizhang.assistant.R;
import com.jizhang.assistant.capture.KeepAliveService;
import com.jizhang.assistant.capture.Notifier;
import com.jizhang.assistant.capture.NotifyListenerService;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.engine.BalanceBook;
import com.jizhang.assistant.db.SqliteStore;
import com.jizhang.assistant.util.Fmt;
import com.jizhang.assistant.util.Prefs;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 首页（账单）：渐变汇总头部 + 按日期分组的流水 + 悬浮记账按钮 + 底部导航。
 * 首页流水保持只读，编辑/删除统一在「流水明细」页完成。
 */
public class MainActivity extends Activity {

    private SqliteStore store;
    private LinearLayout recentList;
    private TextView emptyHint;
    private TextView monthTitle, monthOut, monthIn, monthBalance, headerStatus;
    private ImageView eyeToggle;
    private long anchor = System.currentTimeMillis();
    private boolean amountVisible = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        store = App.db();
        recentList = (LinearLayout) findViewById(R.id.recentList);
        emptyHint = (TextView) findViewById(R.id.emptyHint);
        monthTitle = (TextView) findViewById(R.id.monthTitle);
        monthOut = (TextView) findViewById(R.id.monthOut);
        monthIn = (TextView) findViewById(R.id.monthIn);
        monthBalance = (TextView) findViewById(R.id.monthBalance);
        headerStatus = (TextView) findViewById(R.id.headerStatus);
        eyeToggle = (ImageView) findViewById(R.id.eyeToggle);

        SharedPreferences sp = getSharedPreferences("ui", MODE_PRIVATE);
        amountVisible = sp.getBoolean("amount_visible", true);

        View.OnClickListener accounts = new View.OnClickListener() {
            public void onClick(View v) {
                new AccountDialogs(MainActivity.this, store, amountVisible, new Runnable() {
                    public void run() { refresh(); }
                }).show();
            }
        };
        findViewById(R.id.openAccounts).setOnClickListener(accounts);
        findViewById(R.id.currentBalance).setOnClickListener(accounts);
        Nav.bind(this, Nav.BILL);

        findViewById(R.id.btnAdd).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, AddTxnActivity.class));
            }
        });
        findViewById(R.id.btnAll).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, TxnListActivity.class));
            }
        });
        View.OnClickListener toSettings = new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        };
        findViewById(R.id.statusCard).setOnClickListener(toSettings);
        findViewById(R.id.statusAction).setOnClickListener(toSettings);
        headerStatus.setOnClickListener(toSettings);

        findViewById(R.id.prevMonth).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { anchor = Fmt.addMonths(anchor, -1); refresh(); }
        });
        findViewById(R.id.nextMonth).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { anchor = Fmt.addMonths(anchor, 1); refresh(); }
        });
        eyeToggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                amountVisible = !amountVisible;
                getSharedPreferences("ui", MODE_PRIVATE).edit()
                        .putBoolean("amount_visible", amountVisible).apply();
                refresh();
            }
        });

        // Android 13+ 需要运行时申请通知权限
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 100);
        }

        Notifier.ensureChannels(this);

        // 第一次打开且未授权，直接引导去开权限
        if (!Prefs.monitorEnabled(store)) {
            // 用户手动关过，不打扰
        } else if (!NotifyListenerService.isEnabled(this)
                && !store.getBool(Prefs.GUIDE_DONE, false)) {
            startActivity(new Intent(this, PermissionGuideActivity.class));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 自愈：已授权但服务未连接时，请求系统重新绑定
        if (Prefs.monitorEnabled(store)) {
            NotifyListenerService.ensureConnected(this);
        }
        refresh();
        // 自动记账开着就保活
        if (Prefs.monitorEnabled(store)) {
            KeepAliveService.start(this);
        }
    }

    private String hide(String money) {
        return amountVisible ? money : "••••";
    }

    private void refresh() {
        long from = Fmt.startOfMonth(anchor);
        long to = Fmt.endOfMonth(anchor);
        long[] t = store.totals(from, to);

        BalanceBook book = store.balances();
        boolean empty = book.accounts.isEmpty();
        ((TextView)findViewById(R.id.currentBalance)).setText(empty ? "—" : hide(Fmt.money(book.total())));
        ((TextView)findViewById(R.id.accountHint)).setText(empty ? "设置余额 ›" : book.unmatched > 0
                ? book.unmatched + " 笔未计入 ›" : book.accounts.size() + " 个账户 ›");
        monthTitle.setText(Fmt.month(anchor));
        monthOut.setText(hide(Fmt.money(t[1])));
        monthIn.setText(hide(Fmt.money(t[0])));
        monthBalance.setText(hide(Fmt.money(t[0] - t[1])));
        eyeToggle.setImageResource(amountVisible ? R.drawable.ic_eye : R.drawable.ic_eye_off);

        boolean enabled = Prefs.monitorEnabled(store);
        boolean access = NotifyListenerService.isEnabled(this);
        View dot = findViewById(R.id.statusDot);
        TextView title = (TextView) findViewById(R.id.statusTitle);
        TextView sub = (TextView) findViewById(R.id.statusSub);
        TextView action = (TextView) findViewById(R.id.statusAction);

        if (!enabled) {
            dot.setBackgroundResource(R.drawable.bg_pill_gray);
            title.setText("自动记账已暂停");
            sub.setText("点击右侧进入设置重新开启");
            action.setText("开启");
            headerStatus.setText("● 自动记账已暂停");
            headerStatus.setTextColor(0xFF78756F);
        } else if (!access) {
            dot.setBackgroundResource(R.drawable.bg_pill_gray);
            title.setText("还需要开启通知使用权");
            sub.setText("否则无法读取招行、微信、支付宝的付款通知");
            action.setText("去设置");
            headerStatus.setText("● 通知使用权未开启");
            headerStatus.setTextColor(0xFFC97B7B);
        } else {
            dot.setBackgroundResource(R.drawable.bg_dot);
            title.setText("自动记账运行中");
            sub.setText("正在监听招行、建行、微信、支付宝通知");
            action.setText("设置 ›");
            headerStatus.setText("● 自动记账运行中");
            headerStatus.setTextColor(0xFF6FA08E);
        }

        SqliteStore.TxnFilter f = new SqliteStore.TxnFilter();
        f.from = from;
        f.to = to;
        f.limit = 500;
        f.includeVoided = false;
        List<Txn> rows = store.query(f);

        recentList.removeAllViews();
        if (rows.isEmpty()) {
            recentList.setVisibility(View.GONE);
            emptyHint.setVisibility(View.VISIBLE);
            return;
        }
        recentList.setVisibility(View.VISIBLE);
        emptyHint.setVisibility(View.GONE);

        // 按日期分组（SQL 已按时间倒序，LinkedHashMap 保持这个顺序）
        LinkedHashMap<Long, List<Txn>> groups = new LinkedHashMap<Long, List<Txn>>();
        for (Txn txn : rows) {
            long day = Fmt.startOfDay(txn.occurredAt);
            List<Txn> g = groups.get(day);
            if (g == null) {
                g = new ArrayList<Txn>();
                groups.put(day, g);
            }
            g.add(txn);
        }

        LayoutInflater inf = LayoutInflater.from(this);
        for (Map.Entry<Long, List<Txn>> e : groups.entrySet()) {
            List<Txn> dayRows = e.getValue();
            long dayOut = 0, dayIn = 0;
            for (Txn x : dayRows) {
                if (x.originalTxnId != 0 || x.isTransfer || x.status == Txn.STATUS_VOIDED) continue;
                if (x.direction == Txn.DIR_IN) dayIn += x.amountCents;
                else dayOut += x.remainingCents();
            }

            // 日期分组头
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 6));
            TextView d = new TextView(this);
            d.setText(Fmt.dayGroup(e.getKey()));
            d.setTextSize(12);
            d.setTextColor(0xFF37352F);
            d.setTypeface(android.graphics.Typeface.defaultFromStyle(
                    android.graphics.Typeface.BOLD));
            head.addView(d, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            TextView sum = new TextView(this);
            sum.setText("支 " + hide(Fmt.money(dayOut)) + "　收 " + hide(Fmt.money(dayIn)));
            sum.setTextSize(10);
            sum.setTextColor(0xFF78756F);
            head.addView(sum);
            recentList.addView(head);

            // 该日的白色卡片
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.bg_card);
            for (int i = 0; i < dayRows.size(); i++) {
                if (i > 0) card.addView(divider());
                final Txn item = dayRows.get(i);
                View row = inf.inflate(R.layout.item_txn, card, false);
                TxnAdapter.bind(this, row, item);
                if (!amountVisible) {
                    ((TextView) row.findViewById(R.id.txnAmount)).setText("••••");
                }
                row.setOnClickListener(new RowClick(item.id));
                card.addView(row);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(this, 10);
            recentList.addView(card, lp);
        }
    }

    private View divider() {
        View line = new View(this);
        line.setBackgroundColor(0xFFE9E6E0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
        lp.leftMargin = Ui.dp(this, 56);
        lp.rightMargin = Ui.dp(this, 14);
        line.setLayoutParams(lp);
        return line;
    }

    private class RowClick implements View.OnClickListener {
        private final long id;
        RowClick(long id) { this.id = id; }
        public void onClick(View v) {
            Intent i = new Intent(MainActivity.this, AddTxnActivity.class);
            i.putExtra("txn_id", id);
            startActivity(i);
        }
    }
}
