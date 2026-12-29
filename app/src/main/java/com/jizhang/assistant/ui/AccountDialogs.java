package com.jizhang.assistant.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.jizhang.assistant.core.engine.BalanceBook;
import com.jizhang.assistant.db.SqliteStore;
import com.jizhang.assistant.util.Fmt;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

final class AccountDialogs {
    private final Activity activity;
    private final SqliteStore store;
    private final boolean visible;
    private final Runnable changed;

    AccountDialogs(Activity activity, SqliteStore store, boolean visible, Runnable changed) {
        this.activity = activity;
        this.store = store;
        this.visible = visible;
        this.changed = changed;
    }

    void show() {
        final BalanceBook book = store.balances();
        if (book.accounts.isEmpty()) { edit(null); return; }
        final List<String> items = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        for (BalanceBook.Account a : book.accounts.values()) {
            names.add(a.name);
            items.add(a.name + "　" + (visible ? Fmt.money(a.cents) : "••••"));
        }
        if (book.unmatched > 0) items.add("查看流水 · " + book.unmatched + " 笔未计入余额");
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity).setTitle("我的账户 · 点按校准余额")
                .setItems(items.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d,int i) {
                        if (i < names.size()) edit(names.get(i));
                        else activity.startActivity(new Intent(activity,TxnListActivity.class));
                    }
                }).setNegativeButton("关闭",null)
                .setPositiveButton("添加账户",new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d,int i) { edit(null); }
                });
        if (names.size() >= 2) dialog.setNeutralButton("转账",new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d,int i) {
                activity.startActivity(new Intent(activity,AddTxnActivity.class).putExtra("move",true));
            }
        });
        dialog.show();
    }

    private void edit(final String existing) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(activity,20);
        box.setPadding(pad,pad/2,pad,0);
        TextView tip = new TextView(activity);
        tip.setText("填写此刻的可用余额。只累计此后同名账户的流水，不改变历史收支。\n"
                + "微信和支付宝按渠道归集，识别出银行卡时优先使用「尾号1234」这样的账户。未设置的账户和未配对转账不计入余额。");
        box.addView(tip);
        final EditText name = new EditText(activity);
        name.setSingleLine();
        name.setHint("微信、支付宝、饭卡或尾号1234");
        if (existing != null) { name.setText(existing); name.setEnabled(false); }
        box.addView(name);
        final EditText amount = new EditText(activity);
        amount.setHint("当前余额（元）");
        amount.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                | InputType.TYPE_NUMBER_FLAG_SIGNED);
        box.addView(amount);
        final AlertDialog d = new AlertDialog.Builder(activity).setTitle(existing == null ? "添加账户" : "校准余额")
                .setView(box).setNegativeButton("取消",null).setPositiveButton("保存",null).show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String key = BalanceBook.key(name.getText().toString().trim());
                if (key.isEmpty() || key.length() > 20) { name.setError("请输入 1 到 20 个字的账户名"); return; }
                String value = amount.getText().toString().trim();
                if (!value.matches("-?[0-9]{1,10}(?:\\.[0-9]{1,2})?")) {
                    amount.setError("请输入余额，最多两位小数"); return;
                }
                synchronized (store) {
                    if (existing == null && store.balances().accounts.containsKey(key)) {
                        name.setError("该账户已存在，请点按已有账户校准"); return;
                    }
                    store.setBalance(key,new BigDecimal(value).movePointRight(2).longValueExact());
                }
                d.dismiss();
                changed.run();
                show();
            }
        });
    }
}
