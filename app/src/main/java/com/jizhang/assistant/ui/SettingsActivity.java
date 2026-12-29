package com.jizhang.assistant.ui;

import com.jizhang.assistant.capture.LlmKeyStore;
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
                if ("manual_window_ocr".equals(key)) syncUi();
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
        final String scope = "授权后可读取微信和支付宝的支付成功页、微信支付卡片及账单详情文字，自动补全 90 秒内的扣款。手动补全还可核对近 7 天有明确时间的微信账单，需已有对应微信通知。"
                + (ocr ? "截图识别默认关闭。开启后，仅在你手动点按补全且文字不足时截取当前支付窗口，本机识别后释放截图。" : "")
                + "在微信退款详情手动补全时，按退款设置关联已有原支出和退款流水。无法唯一匹配时保留原账单。";
        ((TextView)findViewById(R.id.paymentHelp)).setText(scope
                + (android.os.Build.VERSION.SDK_INT >= 24 ? "\n可将「补全账单」添加到控制中心，在支付成功页点一下。" : ""));
        findViewById(R.id.rowPayment).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                boolean connected = PaymentService.connected();
                boolean unbound = !connected && PaymentService.listed(SettingsActivity.this);
                String help = unbound ? "系统已开启服务，但羊驼记账还没连接。请稍等片刻，仍未连接时可在无障碍设置中关闭再开启「羊驼记账 · 支付页补全」。"
                        : "在系统无障碍设置中选择「羊驼记账 · 支付页补全」即可开启或关闭。";
                AlertDialog.Builder dialog = new AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(unbound ? "支付页补全已开启但未连接" : "支付页补全")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("无障碍设置", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int which) {
                                openPaymentSettings(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));
                            }
                        });
                if (!connected && android.os.Build.VERSION.SDK_INT >= 33) {
                    help += "\n\n若系统提示「受限设置」，请先确认安装来源可信，再到应用详情右上角菜单查看「允许受限设置」，之后返回无障碍设置。";
                    dialog.setNeutralButton("应用详情", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int which) {
                            openPaymentSettings(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.fromParts("package", getPackageName(), null)));
                        }
                    });
                }
                dialog.setMessage(help + "\n\n" + scope).show();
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
        findViewById(R.id.rowLlm).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showLlmDialog(); }
        });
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

    private void showLlmDialog() {
        final boolean moduleOk = com.jizhang.assistant.capture.LlmCapture.moduleAvailable();
        if (!moduleOk && store.getSetting("llm_api_key", "").isEmpty()) {
            Ui.toast(this, "本版本使用离线识别，未包含联网模块");
            return;
        }
        final android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        android.widget.TextView intro = new android.widget.TextView(this);
        intro.setText(moduleOk
                ? "Android 14 及以上需先开启手动截图识别。点「补全账单」后优先在本机处理，仅在商户名前缀不清时向指定接口发送候选店名。图片、金额、卡号和时间留在本机。测试连接会发送一条测试消息。"
                : "当前安装包不含大模型模块。");
        intro.setTextSize(12);
        box.addView(intro);

        final Switch enable = new Switch(this);
        enable.setText("启用手动点按大模型补全（联网）");
        enable.setTextSize(14);
        enable.setChecked(moduleOk && android.os.Build.VERSION.SDK_INT >= 34 && store.getBool("llm_enabled", false));
        enable.setEnabled(moduleOk && android.os.Build.VERSION.SDK_INT >= 34);
        box.addView(enable);

        final android.widget.EditText url = llmField("接口地址 Base URL", "https://api.deepseek.com",
                store.getSetting("llm_base_url", "https://api.deepseek.com"), false, box);
        final android.widget.EditText model = llmField("模型 Model", "deepseek-flash",
                store.getSetting("llm_model", "deepseek-flash"), false, box);
        final boolean hasKey = !store.getSetting("llm_api_key", "").isEmpty();
        final android.widget.EditText key = llmField("API Key（更换地址需重新填写）",
                hasKey ? "留空保留已保存的密钥" : "sk-...", "", true, box);
        final android.widget.CheckBox clear = new android.widget.CheckBox(this);
        clear.setText("清除已存密钥并关闭云端补全");
        clear.setVisibility(hasKey ? View.VISIBLE : View.GONE);
        box.addView(clear);

        final android.widget.TextView testStatus = new android.widget.TextView(this);
        testStatus.setTextSize(12);
        box.addView(testStatus);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("大模型语义补全")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setNeutralButton("测试连接", null)
                .setPositiveButton("保存", null).create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            public void onShow(final DialogInterface d) {
                final android.widget.Button save = ((AlertDialog) d).getButton(AlertDialog.BUTTON_POSITIVE);
                save.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        final String base = url.getText().toString().trim();
                        final String name = model.getText().toString().trim();
                        final String secret = key.getText().toString().trim();
                        final boolean remove = clear.isChecked();
                        final boolean active = moduleOk && enable.isChecked() && !remove;
                        save.setEnabled(false);
                        new Thread(new Runnable() {
                            public void run() {
                                try {
                                    LlmKeyStore.save(store, base, name, secret, remove, active);
                                    runOnUiThread(new Runnable() {
                                        public void run() { d.dismiss(); syncUi(); }
                                    });
                                } catch (final RuntimeException failure) {
                                    runOnUiThread(new Runnable() {
                                        public void run() { save.setEnabled(true); testStatus.setText(failure.getMessage()); }
                                    });
                                }
                            }
                        }).start();
                    }
                });
                final android.widget.Button btn = ((AlertDialog) d).getButton(AlertDialog.BUTTON_NEUTRAL);
                btn.setEnabled(moduleOk);
                btn.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        final String u = url.getText().toString().trim();
                        final String m = model.getText().toString().trim();
                        final String k = key.getText().toString().trim();
                        if (clear.isChecked()) { testStatus.setText("请先取消清除密钥"); return; }
                        btn.setEnabled(false);
                        testStatus.setText("正在连接大模型接口，请稍候…");
                        new Thread(new Runnable() {
                            public void run() {
                                String result;
                                boolean ok;
                                try {
                                    result = String.valueOf(Class.forName("com.jizhang.assistant.capture.LlmBridge")
                                            .getMethod("testConnection", String.class, String.class, String.class)
                                            .invoke(null, u, m, k.isEmpty() ? LlmKeyStore.load(store, u) : k));
                                    ok = true;
                                } catch (Throwable err) {
                                    Throwable cause = err instanceof java.lang.reflect.InvocationTargetException && err.getCause() != null
                                            ? err.getCause() : err;
                                    String msg = cause.getMessage();
                                    result = "连接失败：" + (msg == null ? cause.getClass().getSimpleName() : msg);
                                    ok = false;
                                }
                                final String text = result;
                                final boolean good = ok;
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        btn.setEnabled(true);
                                        testStatus.setText(text);
                                        Ui.toast(SettingsActivity.this, text);
                                    }
                                });
                            }
                        }).start();
                    }
                });
            }
        });
        dialog.show();
    }

    private android.widget.EditText llmField(String label, String hint, String value, boolean password,
                                             android.widget.LinearLayout parent) {
        android.widget.TextView tv = new android.widget.TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        parent.addView(tv);
        final android.widget.EditText edit = new android.widget.EditText(this);
        edit.setSingleLine(true);
        edit.setHint(hint);
        edit.setText(value == null ? "" : value);
        edit.setTextSize(14);
        if (password) {
            edit.setSaveEnabled(false);
            edit.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            }
        }
        parent.addView(edit);
        return edit;
    }

    private void openPaymentSettings(Intent intent) {
        try { startActivity(intent); }
        catch (android.content.ActivityNotFoundException | SecurityException e) {
            Ui.toast(this, "请在系统设置中搜索「羊驼记账」或「无障碍」");
        }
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

        String page = PaymentService.state(this);
        ((TextView)findViewById(R.id.rowPayment)).setText("支付页补全 · "
                + ("未连接".equals(page) ? "去授权" : page) + "  ›");
        boolean moduleOk = com.jizhang.assistant.capture.LlmCapture.moduleAvailable();
        boolean llmOn = moduleOk && store.getBool("llm_enabled", false);
        String cloudState = !moduleOk ? "当前版本未包含" : android.os.Build.VERSION.SDK_INT < 34
                ? "需 Android 14 及以上" : !llmOn ? "已关闭" : !store.getBool("manual_window_ocr", false)
                ? "需开启手动截图识别" : "已开启（手动点按生效）";
        ((TextView)findViewById(R.id.rowLlm)).setText("大模型语义补全 · " + cloudState + "  ›");
        ((TextView)findViewById(R.id.about)).setText(llmOn
                ? "Llamedger 1.8.0（大模型增强版）\n手动补全时仅在需要时发送候选店名"
                : "Llamedger 1.8.0\n账单保存在本机，云端补全未开启");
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
                + (com.jizhang.assistant.capture.LlmCapture.enabled()
                    ? "手动补全时可能发送候选店名，账单和截图留在本机。" : "账单保存在本机，云端补全未开启。");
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
            w.write("时间,方向,金额,分类,商户,账户,来源,状态,已退金额,备注,转入账户\n");
            for (Txn t : all) {
                w.write(csv(com.jizhang.assistant.util.Fmt.dateTime(t.occurredAt)) + ",");
                w.write((t.isTransfer ? (t.isOut() ? "转出" : "转入")
                        : t.isOut() ? "支出" : "收入") + ",");
                w.write(com.jizhang.assistant.util.Fmt.money(t.amountCents) + ",");
                w.write(csv(t.category) + ",");
                w.write(csv(t.merchant) + ",");
                w.write(csv(t.account) + ",");
                w.write(sourceName(t.source) + ",");
                w.write(statusName(t.status) + ",");
                w.write((t.refundedCents > 0
                        ? com.jizhang.assistant.util.Fmt.money(t.refundedCents) : "") + ",");
                w.write(csv(t.note) + "," + csv(t.transferTo));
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
