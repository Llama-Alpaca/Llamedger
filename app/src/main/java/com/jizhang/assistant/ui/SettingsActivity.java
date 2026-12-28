package com.jizhang.assistant.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Switch;
import android.widget.TextView;

import com.jizhang.assistant.App;
import com.jizhang.assistant.R;
import com.jizhang.assistant.capture.KeepAliveService;
import com.jizhang.assistant.capture.PaymentService;
import com.jizhang.assistant.capture.NotifyListenerService;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.db.SqliteStore;
import com.jizhang.assistant.util.Prefs;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.util.List;

/** 设置页 */
public class SettingsActivity extends Activity {

    private SqliteStore store;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        store = App.db();

        Nav.bind(this, Nav.SETTINGS);
        bindSwitches();
        bindRows();
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncUi();
    }

    private void bindOption(int id, final String key, boolean defaultValue) {
        Switch control = (Switch)findViewById(id);
        control.setChecked(store.getBool(key, defaultValue));
        control.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton button, boolean on) {
                store.setBool(key, on);
                if (!on && "auto_page".equals(key)) com.jizhang.assistant.capture.Monitor.clearPage();
            }
        });
    }

    private void bindSwitches() {
        bindOption(R.id.swOnlyMissing, "only_missing", false);
        bindOption(R.id.swAutoPage, "auto_page", true);
        bindOption(R.id.swWindowOcr, "manual_window_ocr", false);
        boolean ocr = android.os.Build.VERSION.SDK_INT >= 34;
        findViewById(R.id.swWindowOcr).setVisibility(ocr ? View.VISIBLE : View.GONE);
        findViewById(R.id.addPaymentTile).setVisibility(android.os.Build.VERSION.SDK_INT >= 33 ? View.VISIBLE : View.GONE);
        findViewById(R.id.addPaymentTile).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (android.os.Build.VERSION.SDK_INT >= 33) addTile();
            }
        });
        final String scope = "授权后可读取微信和支付宝的支付成功页文字，匹配 90 秒内的扣款。"
                + (ocr ? "截图识别默认关闭。开启后，仅在你手动点按补全且文字不足时截取当前支付窗口，本机识别后释放截图。" : "")
                + "无法唯一匹配时保留原账单。";
        ((TextView)findViewById(R.id.paymentHelp)).setText(scope
                + (android.os.Build.VERSION.SDK_INT >= 24 ? "\n可将「补全账单」添加到控制中心，在支付成功页点一下。" : ""));
        findViewById(R.id.rowPayment).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                new AlertDialog.Builder(SettingsActivity.this).setTitle("支付页补全")
                        .setMessage(scope + "\n\n在系统无障碍设置中选择「羊驼记账 · 支付页补全」即可开启或关闭。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("前往设置", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int which) {
                                startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));
                            }
                        }).show();
            }
        });
        ((Switch) findViewById(R.id.swMonitor)).setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                        Prefs.setMonitorEnabled(store, on);
                        if (on) {
                            KeepAliveService.start(SettingsActivity.this);
                        } else {
                            com.jizhang.assistant.capture.Monitor.clearPage();
                            KeepAliveService.stop(SettingsActivity.this);
                        }
                        syncUi();
                    }
                });

        ((Switch) findViewById(R.id.swNotify)).setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                        Prefs.setNotifyOnRecord(store, on);
                        findViewById(R.id.swOnlyMissing).setEnabled(on);
                    }
                });

        ((Switch) findViewById(R.id.swAutoStart)).setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                        Prefs.setAutoStart(store, on);
                    }
                });

        ((Switch) findViewById(R.id.swAutoRemove)).setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                        Prefs.setAutoRemoveRefund(store, on);
                        syncUi();
                    }
                });

        ((Switch) findViewById(R.id.swPartial)).setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                        Prefs.setAllowPartial(store, on);
                    }
                });
    }

    private void bindRows() {
        findViewById(R.id.rowWindow).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickWindow(); }
        });
        findViewById(R.id.rowScore).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickScore(); }
        });
        findViewById(R.id.rowGuide).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(SettingsActivity.this, PermissionGuideActivity.class));
            }
        });
        findViewById(R.id.rowDiagnose).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(SettingsActivity.this, DiagnoseActivity.class));
            }
        });
        findViewById(R.id.rowBattery).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { Ui.requestIgnoreBattery(SettingsActivity.this); }
        });
        findViewById(R.id.rowOverview).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showOverview(); }
        });
        findViewById(R.id.rowExport).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { exportCsv(); }
        });
        findViewById(R.id.rowClear).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmClear(); }
        });
    }

    private void syncUi() {
        ((Switch) findViewById(R.id.swMonitor)).setChecked(Prefs.monitorEnabled(store));
        ((Switch) findViewById(R.id.swNotify)).setChecked(Prefs.notifyOnRecord(store));
        ((Switch) findViewById(R.id.swAutoStart)).setChecked(Prefs.autoStart(store));
        ((Switch) findViewById(R.id.swAutoRemove)).setChecked(Prefs.autoRemoveRefund(store));
        ((Switch) findViewById(R.id.swPartial)).setChecked(Prefs.allowPartial(store));

        ((TextView) findViewById(R.id.tvWindow))
                .setText(Prefs.refundWindowDays(store) + " 天");
        ((TextView) findViewById(R.id.tvScore))
                .setText(String.valueOf(Prefs.refundMinScore(store)));
        ((TextView) findViewById(R.id.tvOverview))
                .setText(store.countTxns() + " 笔记录");

        ((TextView)findViewById(R.id.rowPayment)).setText(PaymentService.connected()
                ? "支付页补全 · 已连接  ›" : "支付页补全 · 去授权  ›");
        findViewById(R.id.swAutoPage).setEnabled(PaymentService.connected());
        findViewById(R.id.swWindowOcr).setEnabled(PaymentService.connected());
        findViewById(R.id.swOnlyMissing).setEnabled(Prefs.notifyOnRecord(store));
        boolean access = NotifyListenerService.isEnabled(this);
        ((TextView) findViewById(R.id.tvNotifyState))
                .setText(access ? "已开启 ›" : "未开启 ›");

        TextView sub = (TextView) findViewById(R.id.autoRemoveSub);
        if (Prefs.autoRemoveRefund(store)) {
            sub.setText("识别到退款时直接删掉原支出记录（可一键恢复）");
        } else {
            sub.setText("识别到退款时标记为「待确认」，由你手动处理");
        }
    }

    @android.annotation.TargetApi(33)
    private void addTile() {
        final String fallback = "可在控制中心编辑快捷开关，添加「补全账单」";
        try {
            android.app.StatusBarManager manager = getSystemService(android.app.StatusBarManager.class);
            if (manager == null) { Ui.toast(this, fallback); return; }
            manager.requestAddTileService(
                    new android.content.ComponentName(this, com.jizhang.assistant.capture.PaymentTile.class),
                    "补全账单", android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_stat_jz),
                    getMainExecutor(), new java.util.function.Consumer<Integer>() {
                        public void accept(Integer result) {
                            boolean ready = result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                                    || result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED;
                            Ui.toast(SettingsActivity.this, ready ? "控制中心已添加「补全账单」" : fallback);
                        }
                    });
        } catch (RuntimeException unavailable) { Ui.toast(this, fallback); }
    }

    private void pickWindow() {
        final int[] opts = {7, 30, 60, 90, 180, 365};
        String[] labels = new String[opts.length];
        for (int i = 0; i < opts.length; i++) labels[i] = opts[i] + " 天";
        new AlertDialog.Builder(this)
                .setTitle("回溯查找天数")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        Prefs.setRefundWindowDays(store, opts[w]);
                        syncUi();
                    }
                }).show();
    }

    private void pickScore() {
        final int[] opts = {40, 45, 50, 55, 60, 70};
        String[] labels = new String[opts.length];
        for (int i = 0; i < opts.length; i++) {
            labels[i] = opts[i] + (opts[i] <= 45 ? "（宽松，易误判）"
                    : opts[i] >= 60 ? "（严格，可能漏判）" : "（推荐）");
        }
        new AlertDialog.Builder(this)
                .setTitle("匹配严格度")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        Prefs.setRefundMinScore(store, opts[w]);
                        syncUi();
                    }
                }).show();
    }

    private void showOverview() {
        int total = store.countTxns();
        long now = System.currentTimeMillis();
        long[] month = store.totals(
                com.jizhang.assistant.util.Fmt.startOfMonth(now),
                com.jizhang.assistant.util.Fmt.endOfMonth(now));
        String msg = "全部流水：" + total + " 笔\n"
                + "本月支出：" + com.jizhang.assistant.util.Fmt.money(month[1]) + "\n"
                + "本月收入：" + com.jizhang.assistant.util.Fmt.money(month[0]) + "\n"
                + "退款冲销：共 " + store.recentRefundLinks(9999).size() + " 条关联\n\n"
                + "数据全部保存在本机，不联网、不上传。";
        new AlertDialog.Builder(this)
                .setTitle("数据概览")
                .setMessage(msg)
                .setPositiveButton("知道了", null)
                .show();
    }

    private void exportCsv() {
        try {
            List<Txn> all = store.query(buildExportFilter());
            File dir = getExternalFilesDir(null);
            if (dir == null) dir = getFilesDir();
            File out = new File(dir, "jizhang_export_" + System.currentTimeMillis() + ".csv");
            FileOutputStream fos = new FileOutputStream(out);
            OutputStreamWriter w = new OutputStreamWriter(fos, "UTF-8");
            w.write('\ufeff');   // BOM，Excel 打开不乱码
            w.write("时间,方向,金额,分类,商户,账户,来源,状态,已退金额,备注\n");
            for (Txn t : all) {
                w.write(csv(com.jizhang.assistant.util.Fmt.dateTime(t.occurredAt)) + ",");
                w.write((t.direction == Txn.DIR_OUT ? "支出" : "收入") + ",");
                w.write(com.jizhang.assistant.util.Fmt.money(t.amountCents) + ",");
                w.write(csv(t.category) + ",");
                w.write(csv(t.merchant) + ",");
                w.write(csv(t.account) + ",");
                w.write(sourceName(t.source) + ",");
                w.write(statusName(t.status) + ",");
                w.write((t.refundedCents > 0
                        ? com.jizhang.assistant.util.Fmt.money(t.refundedCents) : "") + ",");
                w.write(csv(t.note));
                w.write("\n");
            }
            w.close();
            new AlertDialog.Builder(this)
                    .setTitle("导出成功")
                    .setMessage("文件位置：\n" + out.getAbsolutePath())
                    .setPositiveButton("知道了", null)
                    .show();
        } catch (Throwable e) {
            Ui.toast(this, "导出失败：" + e.getMessage());
        }
    }

    private SqliteStore.TxnFilter buildExportFilter() {
        SqliteStore.TxnFilter f = new SqliteStore.TxnFilter();
        f.includeVoided = true;
        f.limit = 100000;
        return f;
    }

    private static String sourceName(int s) {
        switch (s) {
            case Txn.SRC_SMS: return "银行短信";
            case Txn.SRC_NOTIFICATION: return "通知自动";
            case Txn.SRC_IMPORT: return "导入";
            default: return "手动";
        }
    }

    private static String statusName(int s) {
        switch (s) {
            case Txn.STATUS_VOIDED: return "已撤销";
            case Txn.STATUS_PENDING: return "待确认";
            default: return "有效";
        }
    }

    private static String csv(String s) {
        if (s == null) return "";
        String v = s.replace("\"", "\"\"");
        return "\"" + v + "\"";
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("清空所有数据？")
                .setMessage("将删除全部流水、退款关联和原始事件记录，不可恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        com.jizhang.assistant.capture.Monitor.clearPage();
                        store.clearAll();
                        Ui.toast(SettingsActivity.this, "已清空");
                        syncUi();
                    }
                }).show();
    }
}
