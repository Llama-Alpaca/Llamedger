package com.jizhang.assistant.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.jizhang.assistant.App;
import com.jizhang.assistant.R;
import com.jizhang.assistant.capture.KeepAliveService;
import com.jizhang.assistant.capture.NotifyListenerService;
import com.jizhang.assistant.capture.PaymentService;
import com.jizhang.assistant.db.SqliteStore;
import com.jizhang.assistant.util.Fmt;
import com.jizhang.assistant.util.Prefs;

import java.util.List;

/**
 * 识别诊断。
 *
 * 当「消费没有被记录」时，这个页面用来回答三个问题：
 *   1. 通知到底有没有到达本应用？   -> 看「最近收到的通知」，为空说明根本没收到
 *   2. 到达了但被忽略？             -> 看该条是否标记为「未识别」
 *   3. 权限/开关是不是被关了？       -> 看顶部「权限与开关」
 */
public class DiagnoseActivity extends Activity {

    private SqliteStore store;
    private LinearLayout statusBox, srcList;
    private TextView empty, connHint, btnReconnect;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_diagnose);
        store = App.db();

        statusBox = (LinearLayout) findViewById(R.id.statusBox);
        srcList = (LinearLayout) findViewById(R.id.srcList);
        empty = (TextView) findViewById(R.id.empty);
        connHint = (TextView) findViewById(R.id.connHint);
        btnReconnect = (TextView) findViewById(R.id.btnReconnect);

        btnReconnect.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { tryReconnect(); }
        });

        findViewById(R.id.btnRefresh).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                refresh();
                Ui.toast(DiagnoseActivity.this, "已刷新");
            }
        });
        findViewById(R.id.btnClear).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new AlertDialog.Builder(DiagnoseActivity.this)
                        .setTitle("清空通知记录？")
                        .setMessage("只清空本页的来源记录，不影响已入账的流水。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                store.clearNotifySources();
                                refresh();
                            }
                        }).show();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        renderStatus();
        renderSources();
    }

    /**
     * 尝试恢复监听服务。
     * 已授权但未连接时，先请系统重新绑定；仍不行就引导用户去系统设置里关掉再打开。
     */
    private void tryReconnect() {
        if (!NotifyListenerService.isEnabled(this)) {
            Ui.openNotificationAccess(this);
            return;
        }
        boolean ok = NotifyListenerService.requestReconnect(this);
        Ui.toast(this, ok ? "已请求系统重新连接，请稍候查看「监听服务连接」"
                : "请求失败，请到系统设置里关掉通知使用权再重新打开");
        // 系统重新绑定需要一点时间，1.5 秒后自动复查一次
        statusBox.postDelayed(new Runnable() {
            public void run() {
                renderStatus();
            }
        }, 1500);
    }

    // ------------------------------------------------------------ 权限与开关

    private void renderStatus() {
        statusBox.removeAllViews();
        boolean access = NotifyListenerService.isEnabled(this);
        boolean connected = NotifyListenerService.connected;
        boolean monitor = Prefs.monitorEnabled(store);
        boolean keep = KeepAliveService.running;

        addRow("通知使用权", access, "已开启", "未开启 —— 点这里去开启", true);
        addRow("监听服务连接", connected, "已连接", "未连接（可能被系统回收，打开一次应用即可）", false);
        addRow("自动记账总开关", monitor, "已开启", "已关闭 —— 到设置里打开", false);
        addRow("后台常驻服务", keep, "运行中", "未运行", false);

        String page = PaymentService.connected() ? "已连接" : "未连接";
        String scan = Build.VERSION.SDK_INT < 34 ? "需 Android 14 及以上"
                : store.getBool("manual_window_ocr", false) ? "已允许" : "未开启";
        ((TextView)findViewById(R.id.pageStatus)).setText("支付页补全 · " + page
                + "\n自动读取文字 · " + (store.getBool("auto_page", true) ? "已开启" : "已关闭")
                + "\n手动截图识别 · " + scan + "\n" + PaymentService.status());

        // 监听服务未连接时，给出可操作的处置指引
        if (access && !connected) {
            connHint.setVisibility(View.VISIBLE);
            connHint.setText("监听服务未连接 —— 这是「消费完全没有记录」的直接原因。\n"
                    + "按顺序试：\n"
                    + "1) 点下方按钮请求系统重新连接\n"
                    + "2) 进系统设置 → 通知使用权，把「Llamedger」关掉再打开\n"
                    + "3) 重启手机\n"
                    + "注意：应用每次更新后，部分手机系统的通知使用权会被重置，需要重新确认一次。");
            btnReconnect.setVisibility(View.VISIBLE);
        } else {
            connHint.setVisibility(View.GONE);
            btnReconnect.setVisibility(View.GONE);
        }
    }

    private void addRow(String name, boolean ok, String okText, String badText,
                        final boolean clickableToSettings) {
        View row = LayoutInflater.from(this).inflate(android.R.layout.simple_list_item_2,
                statusBox, false);
        TextView t1 = (TextView) row.findViewById(android.R.id.text1);
        TextView t2 = (TextView) row.findViewById(android.R.id.text2);
        t1.setText(name);
        t1.setTextSize(13f);
        t1.setTextColor(0xFF37352F);
        t2.setText(ok ? okText : badText);
        t2.setTextSize(11f);
        t2.setTextColor(ok ? 0xFF6FA08E : 0xFFC97B7B);
        if (!ok) t1.setTypeface(null, Typeface.BOLD);
        row.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        row.setBackgroundResource(android.R.drawable.list_selector_background);

        if (!ok && clickableToSettings) {
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { Ui.openNotificationAccess(DiagnoseActivity.this); }
            });
        } else if (!ok) {
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Ui.toast(DiagnoseActivity.this, "打开一次本应用通常可恢复监听");
                }
            });
        }
        statusBox.addView(row);

        View line = new View(this);
        line.setBackgroundColor(0xFFE9E6E0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
        lp.leftMargin = Ui.dp(this, 14);
        line.setLayoutParams(lp);
        statusBox.addView(line);
    }

    // ------------------------------------------------------------ 通知来源

    private void renderSources() {
        List<Object[]> rows = store.recentNotifySources(80);
        srcList.removeAllViews();
        if (rows.isEmpty()) {
            srcList.setVisibility(View.GONE);
            empty.setVisibility(View.VISIBLE);
            return;
        }
        srcList.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);

        LayoutInflater inf = LayoutInflater.from(this);
        for (int i = 0; i < rows.size(); i++) {
            Object[] r = rows.get(i);
            long at = (Long) r[0];
            String pkg = (String) r[1];
            String title = (String) r[2];
            boolean watched = (Boolean) r[3];

            View v = inf.inflate(R.layout.item_source, srcList, false);
            ((TextView) v.findViewById(R.id.srcTime)).setText(Fmt.time(at));
            ((TextView) v.findViewById(R.id.srcPkg)).setText(pkg == null ? "?" : pkg);
            TextView badge = (TextView) v.findViewById(R.id.srcBadge);
            if (watched) {
                badge.setText("已识别");
                badge.setTextColor(0xFF6FA08E);
                badge.setBackgroundResource(R.drawable.bg_pill_green);
            } else {
                badge.setText("未识别");
                badge.setTextColor(0xFFC97B7B);
                badge.setBackgroundResource(R.drawable.bg_pill_red);
            }
            TextView tv = (TextView) v.findViewById(R.id.srcTitle);
            tv.setText(title == null || title.length() == 0 ? "（无标题）" : title);

            if (i > 0) {
                View line = new View(this);
                line.setBackgroundColor(0xFFF1F2F7);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
                lp.leftMargin = Ui.dp(this, 14);
                line.setLayoutParams(lp);
                srcList.addView(line);
            }
            srcList.addView(v);
        }
    }
}
