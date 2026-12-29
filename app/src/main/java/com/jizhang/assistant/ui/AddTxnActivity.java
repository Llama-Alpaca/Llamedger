package com.jizhang.assistant.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.TextView;

import com.jizhang.assistant.App;
import com.jizhang.assistant.R;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.AmountParser;
import com.jizhang.assistant.db.SqliteStore;
import com.jizhang.assistant.ui.widget.CategoryIconView;
import com.jizhang.assistant.util.Fmt;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * 记一笔 / 编辑一笔：单屏交互。
 * 分类宫格 + 渠道/应用/日期 chip + 自绘数字键盘 + 常驻保存按钮。
 * 「不计入收支」目前只做界面占位，不接数据模型与统计。
 */
public class AddTxnActivity extends Activity {

    private static final int MODE_OUT = 0, MODE_IN = 1, MODE_NONE = 2;

    private static final String[] NONE_CATS = {
            "本人转账", "提现充值", "信用借还", "理财", "其他"
    };
    private static final String[] CHANNELS = {
            "支付宝", "微信支付", "云闪付", "现金", "Honor Pay", "抖音支付",
            "多多支付", "京东支付", "美团支付", "滴滴支付", "其他"
    };
    private static final String[] APPS = {
            "淘宝", "拼多多", "京东", "抖音", "美团", "饿了么"
    };

    private SqliteStore store;
    private int mode = MODE_OUT;
    private int direction = Txn.DIR_OUT;
    private long occurredAt = System.currentTimeMillis();
    private long editingId = 0;

    private String amountInput = "";
    private String channel = "", appName = "", destination = "";
    private List<String> cats = new ArrayList<String>();
    private String selectedCat = "其他";
    private boolean touchedCategory;
    private String initialMerchant = "", initialCategory, initialAccount = "";

    private GridView categoryGrid;
    private TextView amountView, noteView, chipChannel, chipApp, chipTime, saveView, pageTitle;
    private CategoryAdapter catAdapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add_txn);
        store = App.db();

        categoryGrid = (GridView) findViewById(R.id.categoryGrid);
        amountView = (TextView) findViewById(R.id.amountText);
        noteView = (EditText) findViewById(R.id.note);
        chipChannel = (TextView) findViewById(R.id.chipChannel);
        chipApp = (TextView) findViewById(R.id.chipApp);
        chipTime = (TextView) findViewById(R.id.chipTime);
        saveView = (TextView) findViewById(R.id.save);
        pageTitle = (TextView) findViewById(R.id.pageTitle);
        catAdapter = new CategoryAdapter();
        categoryGrid.setAdapter(catAdapter);

        findViewById(R.id.back).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        findViewById(R.id.tabOut).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { setMode(MODE_OUT); }
        });
        findViewById(R.id.tabIn).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { setMode(MODE_IN); }
        });
        findViewById(R.id.tabNone).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (store.balances().accounts.size()<2) {
                    Ui.toast(AddTxnActivity.this,"请先在首页的「当前总余额」添加两个账户");
                    return;
                }
                setMode(MODE_NONE);
            }
        });
        chipChannel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (mode == MODE_NONE) { chooseAccount(true); return; }
                List<String> options = new ArrayList<>(store.balances().accounts.keySet());
                for (String c : CHANNELS) if (!options.contains(c)) options.add(c);
                showOptionDialog("交易账户或渠道", options.toArray(new String[0]), true);
            }
        });
        chipApp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (mode == MODE_NONE) chooseAccount(false);
                else showOptionDialog("商户或收款方", APPS, false);
            }
        });
        chipTime.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showDateTimeDialog(); }
        });
        saveView.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { save(); }
        });
        categoryGrid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos >= 0 && pos < cats.size()) {
                    touchedCategory = true;
                    selectedCat = cats.get(pos);
                    catAdapter.notifyDataSetChanged();
                }
            }
        });

        bindKeys();

        editingId = getIntent().getLongExtra("txn_id", 0);
        if (editingId > 0) {
            loadTxn(editingId);
            View del = findViewById(R.id.delete);
            del.setVisibility(View.VISIBLE);
            del.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Txn t = store.findTxnById(editingId);
                    if (t == null) { finish(); return; }
                    TxnActions.confirmDelete(AddTxnActivity.this, store, t,
                            new TxnActions.Callback() {
                                public void onChanged() { finish(); }
                            });
                }
            });
        } else {
            setMode(getIntent().getBooleanExtra("move",false) ? MODE_NONE : MODE_OUT);
        }
        refresh();
    }

    private void bindKeys() {
        int[] ids = {R.id.key0, R.id.key1, R.id.key2, R.id.key3, R.id.key4,
                R.id.key5, R.id.key6, R.id.key7, R.id.key8, R.id.key9};
        for (int i = 0; i < ids.length; i++) {
            final String digit = String.valueOf(i);
            findViewById(ids[i]).setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { append(digit); }
            });
        }
        findViewById(R.id.keyDot).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { append("."); }
        });
        findViewById(R.id.keyDel).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { backspace(); }
        });
    }

    private void chooseAccount(final boolean from) {
        final String[] names = store.balances().accounts.keySet().toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle(from ? "转出账户" : "转入账户")
                .setItems(names, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        if (from) channel = names[i]; else destination = names[i];
                        refresh();
                    }
                }).show();
    }

    private void setMode(int m) {
        mode = m;
        direction = (m == MODE_IN) ? Txn.DIR_IN : Txn.DIR_OUT;
        styleTab((TextView) findViewById(R.id.tabOut), m == MODE_OUT);
        styleTab((TextView) findViewById(R.id.tabIn), m == MODE_IN);
        styleTab((TextView) findViewById(R.id.tabNone), m == MODE_NONE);

        cats.clear();
        if (m == MODE_NONE) {
            for (String s : NONE_CATS) cats.add(s);
            selectedCat = NONE_CATS[0];
        } else {
            List<String> all = store.categories();
            if (all != null) cats.addAll(all);
            if (cats.isEmpty()) cats.add("其他");
            selectedCat = cats.contains("餐饮") && m == MODE_OUT ? "餐饮"
                    : (cats.contains("工资") && m == MODE_IN ? "工资" : cats.get(0));
        }
        catAdapter.notifyDataSetChanged();
        refresh();
    }

    /** 当前收支方向的语义色 / 浅色调 */
    private int modeColor() {
        if (mode == MODE_IN) return 0xFF6FA08E;
        if (mode == MODE_NONE) return 0xFF4C5A56;
        return 0xFFC2847A;
    }

    private int modeSoft() {
        if (mode == MODE_IN) return 0xFFE7F0EB;
        if (mode == MODE_NONE) return 0xFFE8ECEA;
        return 0xFFF7EBE8;
    }

    private android.graphics.drawable.GradientDrawable round(int fill, float radiusDp) {
        android.graphics.drawable.GradientDrawable d =
                new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(Ui.dp(this, radiusDp));
        return d;
    }

    /** 标签：选中 = 浅底 + 模式色粗体字；未选中 = 灰底灰字 */
    private void styleTab(TextView v, boolean on) {
        v.setBackground(on ? round(modeSoft(), 999) : round(0xFFE8ECEA, 999));
        v.setTextColor(on ? modeColor() : 0xFF78756F);
        v.setTypeface(null, on ? android.graphics.Typeface.BOLD
                : android.graphics.Typeface.NORMAL);
    }

    private void loadTxn(long id) {
        Txn t = store.findTxnById(id);
        if (t == null) { finish(); return; }
        direction = t.direction;
        occurredAt = t.occurredAt;
        amountInput = AmountParser.yuan(t.amountCents);
        noteView.setText(t.note == null ? "" : t.note);
        channel = t.account == null ? "" : t.account;
        appName = t.merchant == null ? "" : t.merchant;
        destination = t.transferTo == null ? "" : t.transferTo;
        setMode(t.transferTo != null ? MODE_NONE : direction == Txn.DIR_IN ? MODE_IN : MODE_OUT);
        if (t.category != null && cats.contains(t.category)) {
            selectedCat = t.category;
            catAdapter.notifyDataSetChanged();
        }
        initialMerchant = appName;
        initialCategory = selectedCat;
        initialAccount = channel;
        pageTitle.setText("编辑记录");
    }

    private void append(String s) {
        if (".".equals(s)) {
            if (amountInput.contains(".")) return;
            amountInput = amountInput.length() == 0 ? "0." : amountInput + ".";
        } else {
            int dot = amountInput.indexOf('.');
            if (dot >= 0 && amountInput.length() - dot - 1 >= 2) return;
            if (amountInput.length() >= 10) return;
            if ("0".equals(amountInput)) amountInput = s;
            else amountInput += s;
        }
        refresh();
    }

    private void backspace() {
        if (amountInput.length() == 0) return;
        amountInput = amountInput.substring(0, amountInput.length() - 1);
        if ("0".equals(amountInput)) amountInput = "";
        refresh();
    }

    private void refresh() {
        amountView.setText(amountInput.length() == 0 ? "0" : amountInput);
        chipChannel.setText((channel.length() == 0 ? "交易渠道" : channel) + " ▾");
        chipApp.setText((appName.length() == 0 ? "商户" : appName) + " ▾");
        if (mode == MODE_NONE) {
            chipChannel.setText("转出 " + (channel.isEmpty() ? "账户" : channel) + " ▾");
            chipApp.setText("转入 " + (destination.isEmpty() ? "账户" : destination) + " ▾");
        }
        chipTime.setText(Fmt.dateTime(occurredAt) + " ▾");
        boolean ok = false;
        try {
            ok = amountInput.length() > 0
                    && new BigDecimal(amountInput).compareTo(BigDecimal.ZERO) > 0;
        } catch (Exception ignored) {
            ok = false;
        }
        saveView.setEnabled(ok);
        saveView.setBackground(round(ok ? modeColor() : 0xFFE8ECEA, 20));
        saveView.setTextColor(ok ? 0xFFFFFFFF : 0xFFA8A59E);
    }

    /** 渠道/应用：常用推荐宫格 + 自定义输入 */
    private void showOptionDialog(String title, final String[] options, final boolean isChannel) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 18), Ui.dp(this, 6));

        final EditText custom = new EditText(this);
        custom.setHint("自定义" + title);
        custom.setSingleLine(true);
        custom.setTextSize(13);
        custom.setBackgroundResource(R.drawable.bg_input);
        custom.setPadding(Ui.dp(this, 10), Ui.dp(this, 9), Ui.dp(this, 10), Ui.dp(this, 9));
        root.addView(custom, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final String[] selected = new String[]{isChannel ? channel : appName};
        final GridView grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(Ui.dp(this, 6));
        grid.setVerticalSpacing(Ui.dp(this, 6));
        grid.setAdapter(new OptionAdapter(options, selected));
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                selected[0] = options[pos];
                custom.setText("");
                ((BaseAdapter) grid.getAdapter()).notifyDataSetChanged();
            }
        });
        int rows = (options.length + 2) / 3;
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, rows * Ui.dp(this, 44));
        gp.topMargin = Ui.dp(this, 10);
        root.addView(grid, gp);

        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(root)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface di, int which) {
                        String typed = custom.getText().toString().trim();
                        String value = typed.length() > 0 ? typed : (selected[0] == null ? "" : selected[0]);
                        if (isChannel) channel = value; else appName = value;
                        refresh();
                    }
                }).create();
        showBottom(d);
    }

    private class OptionAdapter extends BaseAdapter {
        private final String[] opts;
        private final String[] selected;
        OptionAdapter(String[] o, String[] s) { opts = o; selected = s; }
        public int getCount() { return opts.length; }
        public Object getItem(int p) { return opts[p]; }
        public long getItemId(int p) { return p; }
        public View getView(int p, View convert, ViewGroup parent) {
            TextView v = new TextView(AddTxnActivity.this);
            v.setText(opts[p]);
            v.setGravity(Gravity.CENTER);
            v.setTextSize(12);
            boolean on = opts[p].equals(selected[0]);
            v.setBackgroundResource(on ? R.drawable.bg_pill_green : R.drawable.bg_pill_gray);
            v.setTextColor(on ? 0xFF37352F : 0xFF78756F);
            v.setPadding(Ui.dp(AddTxnActivity.this, 4), Ui.dp(AddTxnActivity.this, 8),
                    Ui.dp(AddTxnActivity.this, 4), Ui.dp(AddTxnActivity.this, 8));
            return v;
        }
    }

    /** 日期时间：年月日三列 + 单独时间行 */
    private void showDateTimeDialog() {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(occurredAt);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 8));

        LinearLine pickers = new LinearLine(this);
        final NumberPicker yp = new NumberPicker(this);
        final NumberPicker mp = new NumberPicker(this);
        final NumberPicker dp = new NumberPicker(this);
        yp.setMinValue(2000); yp.setMaxValue(2100); yp.setValue(c.get(Calendar.YEAR));
        mp.setMinValue(1); mp.setMaxValue(12); mp.setValue(c.get(Calendar.MONTH) + 1);
        dp.setMinValue(1); dp.setMaxValue(31); dp.setValue(c.get(Calendar.DAY_OF_MONTH));
        yp.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        mp.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        dp.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        pickers.addPicker("年", yp);
        pickers.addPicker("月", mp);
        pickers.addPicker("日", dp);
        root.addView(pickers, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 130)));

        final TextView timeRow = new TextView(this);
        timeRow.setText("时间   " + Fmt.time(occurredAt) + "   >");
        timeRow.setTextSize(13);
        timeRow.setTextColor(0xFF37352F);
        timeRow.setBackgroundResource(R.drawable.bg_input);
        timeRow.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 11));
        timeRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Calendar cur = Calendar.getInstance();
                cur.setTimeInMillis(occurredAt);
                new TimePickerDialog(AddTxnActivity.this,
                        new TimePickerDialog.OnTimeSetListener() {
                            public void onTimeSet(android.widget.TimePicker view, int h, int mi) {
                                Calendar cc = Calendar.getInstance();
                                cc.setTimeInMillis(occurredAt);
                                cc.set(Calendar.HOUR_OF_DAY, h);
                                cc.set(Calendar.MINUTE, mi);
                                occurredAt = cc.getTimeInMillis();
                                timeRow.setText("时间   " + Fmt.time(occurredAt) + "   >");
                            }
                        }, cur.get(Calendar.HOUR_OF_DAY), cur.get(Calendar.MINUTE), true).show();
            }
        });
        LinearLayout.LayoutParams tr = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tr.topMargin = Ui.dp(this, 12);
        root.addView(timeRow, tr);

        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("选择日期和时间")
                .setView(root)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface di, int which) {
                        Calendar cc = Calendar.getInstance();
                        cc.setTimeInMillis(occurredAt);
                        cc.set(Calendar.YEAR, yp.getValue());
                        cc.set(Calendar.MONTH, mp.getValue() - 1);
                        int max = cc.getActualMaximum(Calendar.DAY_OF_MONTH);
                        cc.set(Calendar.DAY_OF_MONTH, Math.min(dp.getValue(), max));
                        occurredAt = cc.getTimeInMillis();
                        refresh();
                    }
                }).create();
        showBottom(d);
    }

    private void showBottom(AlertDialog d) {
        d.show();
        Window w = d.getWindow();
        if (w != null) {
            w.setGravity(Gravity.BOTTOM);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            w.setAttributes(lp);
        }
    }

    private void save() {
        synchronized (store) { saveLocked(); }
    }

    private void saveLocked() {
        if (mode == MODE_NONE && !store.balances().canMove(channel,destination)) {
            Ui.toast(this, "请选择两个不同的转出和转入账户");
            return;
        }
        long cents;
        try {
            cents = new BigDecimal(amountInput).movePointRight(2)
                    .setScale(0, BigDecimal.ROUND_HALF_UP).longValueExact();
        } catch (Exception e) {
            Ui.toast(this, "金额格式不正确");
            return;
        }
        if (cents <= 0) {
            Ui.toast(this, "金额必须大于 0");
            return;
        }

        Txn t;
        boolean isNew = editingId == 0;
        if (isNew) {
            t = new Txn();
            t.createdAt = System.currentTimeMillis();
            t.source = Txn.SRC_MANUAL;
            t.confidence = 100;
            t.autoCreated = false;
        } else {
            t = store.findTxnById(editingId);
            if (t == null) { finish(); return; }
        }

        if (mode == MODE_NONE || t.transferTo != null) {
            if (t.pairTxnId != 0 || t.originalTxnId != 0 || t.refundedCents > 0 || !t.isActive()) {
                Ui.toast(this,"已配对或关联退款的流水不能改成账户转账");
                return;
            }
            if (mode == MODE_NONE && !t.isOut() && !isNew) {
                Ui.toast(this,"请选择转出流水设置转账，转入流水可在明细中配对");
                return;
            }
            t.isTransfer = mode == MODE_NONE;
            t.transferTo = t.isTransfer ? destination : null;
        }
        if (t.refundedCents > cents) t.refundedCents = cents;
        // 编辑窗口打开时后台仍可能补全商户。只改回用户真正动过的字段。
        if (isNew || touchedCategory || !selectedCat.equals(initialCategory)) {
            t.categoryEdited = true;
            t.category = selectedCat;
        }
        if (!appName.isEmpty() && !appName.equals(initialMerchant)) {
            t.merchantEdited = true;
            t.merchant = appName;
        }
        if (!channel.isEmpty() && (!channel.equals(initialAccount) || mode == MODE_NONE)) {
            t.account = channel;
            t.accountEdited = true;
        }
        t.amountCents = cents;
        t.direction = direction;
        String nt = noteView.getText().toString().trim();
        t.note = nt.length() > 0 ? nt : t.note;
        t.occurredAt = occurredAt;
        t.updatedAt = System.currentTimeMillis();

        if (isNew) {
            t.note = nt;
            if (store.insertTxn(t) < 0) { Ui.toast(this,"保存失败，请重试"); return; }
            Ui.toast(this, "已记一笔");
        } else {
            store.updateTxn(t);
            com.jizhang.assistant.capture.Notifier.cancel(this, t.id);
            Ui.toast(this, "已保存");
        }
        finish();
    }

    /** 分类宫格适配器：选中 = 实心模式色圆 + 黑色粗体标签，未选中 = 浅色圆 + 灰色标签 */
    private class CategoryAdapter extends BaseAdapter {
        public int getCount() { return cats.size(); }
        public Object getItem(int p) { return cats.get(p); }
        public long getItemId(int p) { return p; }

        public View getView(int p, View convert, android.view.ViewGroup parent) {
            String cat = cats.get(p);
            boolean on = cat.equals(selectedCat);
            LinearLayout cell = new LinearLayout(AddTxnActivity.this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(Ui.dp(AddTxnActivity.this, 2), Ui.dp(AddTxnActivity.this, 8),
                    Ui.dp(AddTxnActivity.this, 2), Ui.dp(AddTxnActivity.this, 8));

            CategoryIconView icon = new CategoryIconView(AddTxnActivity.this, null);
            icon.setTextSize(21);
            icon.setPicker(cat, direction, on);
            cell.addView(icon, Ui.dp(AddTxnActivity.this, 46), Ui.dp(AddTxnActivity.this, 46));

            TextView label = new TextView(AddTxnActivity.this);
            label.setText(cat);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            label.setTextSize(11);
            label.setTextColor(on ? 0xFF37352F : 0xFF78756F);
            label.setTypeface(null, on ? android.graphics.Typeface.BOLD
                    : android.graphics.Typeface.NORMAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(AddTxnActivity.this, 7);
            cell.addView(label, lp);
            return cell;
        }
    }

    /** 年月日三列：每列一个标题 + NumberPicker */
    private class LinearLine extends LinearLayout {
        LinearLine(android.content.Context c) {
            super(c);
            setOrientation(LinearLayout.HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
        }
        void addPicker(String name, NumberPicker picker) {
            LinearLayout col = new LinearLine(getContext());
            col.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(getContext());
            t.setText(name);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(11);
            t.setTextColor(0xFF78756F);
            col.addView(t, LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            col.addView(picker, LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            addView(col, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
    }
}
