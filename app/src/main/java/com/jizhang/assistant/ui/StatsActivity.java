package com.jizhang.assistant.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.jizhang.assistant.App;
import com.jizhang.assistant.R;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.db.SqliteStore;
import com.jizhang.assistant.ui.widget.CategoryIconView;
import com.jizhang.assistant.ui.widget.DonutChartView;
import com.jizhang.assistant.ui.widget.TrendChartView;
import com.jizhang.assistant.util.Fmt;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 报表：周 / 月 / 年切换 + 支出/收入切换 + 趋势折线 + 分类环形图 + 可下钻排行。
 * 数据全部来自本机 SQLite，按区间在 Java 里聚合，不动 core 层。
 */
public class StatsActivity extends Activity {

    private static final int WEEK = 0, MONTH = 1, YEAR = 2;

    private SqliteStore store;
    private long anchor = System.currentTimeMillis();
    private int direction = Txn.DIR_OUT;
    private int period = MONTH;

    private TextView segWeek, segMonth, segYear, tabOut, tabIn;
    private TextView monthLabel, mainLabel, avgLabel, totalOut, totalIn, trendTitle, pieTitle;
    private TrendChartView trendChart;
    private DonutChartView donut;
    private LinearLayout statList;
    private TextView statEmpty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_stats);
        store = App.db();

        segWeek = (TextView) findViewById(R.id.segWeek);
        segMonth = (TextView) findViewById(R.id.segMonth);
        segYear = (TextView) findViewById(R.id.segYear);
        tabOut = (TextView) findViewById(R.id.tabOut);
        tabIn = (TextView) findViewById(R.id.tabIn);
        monthLabel = (TextView) findViewById(R.id.monthLabel);
        mainLabel = (TextView) findViewById(R.id.mainLabel);
        avgLabel = (TextView) findViewById(R.id.avgLabel);
        totalOut = (TextView) findViewById(R.id.totalOut);
        totalIn = (TextView) findViewById(R.id.totalIn);
        trendTitle = (TextView) findViewById(R.id.trendTitle);
        pieTitle = (TextView) findViewById(R.id.pieTitle);
        trendChart = (TrendChartView) findViewById(R.id.trendChart);
        donut = (DonutChartView) findViewById(R.id.donutChart);
        statList = (LinearLayout) findViewById(R.id.statList);
        statEmpty = (TextView) findViewById(R.id.statEmpty);

        Nav.bind(this, Nav.STATS);

        ((ImageView) findViewById(R.id.prev)).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { shift(-1); }
        });
        ((ImageView) findViewById(R.id.next)).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { shift(1); }
        });
        monthLabel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showPeriodPicker(); }
        });
        segWeek.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { period = WEEK; render(); }
        });
        segMonth.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { period = MONTH; render(); }
        });
        segYear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { period = YEAR; render(); }
        });
        tabOut.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { direction = Txn.DIR_OUT; render(); }
        });
        tabIn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { direction = Txn.DIR_IN; render(); }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        anchor = System.currentTimeMillis();
        render();
    }

    private void shift(int delta) {
        if (period == WEEK) anchor = Fmt.addDays(anchor, delta * 7);
        else if (period == MONTH) anchor = Fmt.addMonths(anchor, delta);
        else anchor = Fmt.addYears(anchor, delta);
        render();
    }

    private long[] range() {
        if (period == WEEK) {
            long s = Fmt.startOfWeek(anchor);
            return new long[]{s, s + 7L * 24 * 3600 * 1000 - 1};
        }
        if (period == MONTH) return new long[]{Fmt.startOfMonth(anchor), Fmt.endOfMonth(anchor)};
        return new long[]{Fmt.startOfYear(anchor), Fmt.endOfYear(anchor)};
    }

    private void render() {
        final long[] r = range();
        final long from = r[0], to = r[1];
        final String what = direction == Txn.DIR_OUT ? "支出" : "收入";

        monthLabel.setText(Fmt.rangeLabel(anchor, period) + "  ▾");
        styleSegment();
        styleTabs();
        mainLabel.setText("总" + what);
        avgLabel.setText((period == YEAR ? "月均" : "日均") + what);
        totalOut.setTextColor(direction == Txn.DIR_IN ? 0xFF6FA08E : 0xFFC2847A);
        trendTitle.setText(what + "趋势");
        pieTitle.setText(what + "分类排行");

        Map<String, Long> map = store.categoryTotals(from, to, direction);
        List<Map.Entry<String, Long>> rows =
                new ArrayList<Map.Entry<String, Long>>(map.entrySet());
        Collections.sort(rows, new Comparator<Map.Entry<String, Long>>() {
            public int compare(Map.Entry<String, Long> a, Map.Entry<String, Long> b) {
                return b.getValue().compareTo(a.getValue());
            }
        });

        long total = 0;
        for (Map.Entry<String, Long> e : rows) total += e.getValue();

        long days = daysInRange();
        totalOut.setText(Fmt.money(total));
        long avg = period == YEAR ? total / 12 : (days > 0 ? total / days : 0);
        totalIn.setText(Fmt.money(avg));

        buildTrend(from, to);

        statList.removeAllViews();
        if (rows.isEmpty() || total <= 0) {
            statList.setVisibility(View.GONE);
            statEmpty.setVisibility(View.VISIBLE);
            statEmpty.setText("本期还没有" + what + "记录");
            donut.setData(new float[0], new String[0], Fmt.money(0), "总" + what);
            return;
        }
        statList.setVisibility(View.VISIBLE);
        statEmpty.setVisibility(View.GONE);
        donut.setDirection(direction);

        float[] vals = new float[rows.size()];
        String[] names = new String[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            vals[i] = rows.get(i).getValue();
            names[i] = rows.get(i).getKey();
        }
        donut.setData(vals, names, Fmt.money(total), "总" + what);

        LayoutInflater inf = LayoutInflater.from(this);
        for (int i = 0; i < rows.size(); i++) {
            final Map.Entry<String, Long> e = rows.get(i);
            View v = inf.inflate(R.layout.item_stat, statList, false);
            ((TextView) v.findViewById(R.id.statRank)).setText(String.valueOf(i + 1));
            CategoryIconView dot = (CategoryIconView) v.findViewById(R.id.statDot);
            String cat = e.getKey();
            dot.setCategory(cat, direction);
            ((TextView) v.findViewById(R.id.statName)).setText(cat);
            int pct = (int) Math.round(e.getValue() * 100.0 / total);
            ((TextView) v.findViewById(R.id.statPct)).setText(pct + "%");
            ((TextView) v.findViewById(R.id.statAmount)).setText(Fmt.money(e.getValue()));
            ProgressBar bar = (ProgressBar) v.findViewById(R.id.statBar);
            bar.setProgressDrawable(getResources().getDrawable(direction == Txn.DIR_IN
                    ? R.drawable.bg_progress_income : R.drawable.bg_progress));
            bar.setProgress(Math.max(2, pct));
            v.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    Intent i2 = new Intent(StatsActivity.this, CategoryDetailActivity.class);
                    i2.putExtra("category", e.getKey());
                    i2.putExtra("from", from);
                    i2.putExtra("to", to);
                    i2.putExtra("direction", direction);
                    i2.putExtra("period_label", Fmt.rangeLabel(anchor, period));
                    startActivity(i2);
                }
            });
            statList.addView(v);
        }
    }

    /** 点周期文字弹出滚轮选择器 */
    private void showPeriodPicker() {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(anchor);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 8));

        final NumberPicker yp = new NumberPicker(this);
        yp.setMinValue(2000); yp.setMaxValue(2100); yp.setValue(c.get(Calendar.YEAR));
        final NumberPicker sp = new NumberPicker(this);
        if (period == WEEK) {
            sp.setMinValue(1); sp.setMaxValue(53);
            int w = c.get(Calendar.WEEK_OF_YEAR);
            sp.setValue(w >= 1 && w <= 53 ? w : 1);
        } else if (period == MONTH) {
            sp.setMinValue(1); sp.setMaxValue(12); sp.setValue(c.get(Calendar.MONTH) + 1);
        }
        yp.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        sp.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);

        addPicker(root, "年", yp);
        if (period != YEAR) addPicker(root, period == WEEK ? "周" : "月", sp);

        String title = period == WEEK ? "选择周" : (period == MONTH ? "选择月" : "选择年");
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(root)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface di, int which) {
                        Calendar cc = Calendar.getInstance();
                        if (period == YEAR) {
                            cc.set(yp.getValue(), 0, 1, 12, 0);
                        } else if (period == MONTH) {
                            cc.set(yp.getValue(), sp.getValue() - 1, 1, 12, 0);
                        } else {
                            cc.setFirstDayOfWeek(Calendar.MONDAY);
                            cc.set(yp.getValue(), 0, 4, 12, 0);
                            cc.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY);
                            anchor = cc.getTimeInMillis()
                                    + (long) (sp.getValue() - 1) * 7 * 24 * 3600 * 1000;
                            render();
                            return;
                        }
                        anchor = cc.getTimeInMillis();
                        render();
                    }
                }).create();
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

    private void addPicker(LinearLayout root, String name, NumberPicker picker) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(name);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(11);
        t.setTextColor(0xFF78756F);
        col.addView(t, LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        col.addView(picker, LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        root.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
    }

    private long daysInRange() {
        long[] r = range();
        long span = r[1] - r[0];
        long d = span / (24L * 3600 * 1000) + 1;
        return Math.max(1, d);
    }

    private void buildTrend(long from, long to) {
        SqliteStore.TxnFilter f = new SqliteStore.TxnFilter();
        f.from = from;
        f.to = to;
        f.direction = direction;
        f.includeVoided = false;
        f.limit = 10000;
        List<Txn> txns = store.query(f);

        int buckets = period == YEAR ? 12 : (period == WEEK ? 7 : daysInMonth());
        float[] vals = new float[buckets];
        String[] labels = new String[buckets];

        if (period == YEAR) {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(from);
            for (int i = 0; i < 12; i++) labels[i] = (i + 1) + "月";
            for (Txn t : txns) {
                if (!countable(t)) continue;
                c.setTimeInMillis(t.occurredAt);
                int m = c.get(Calendar.MONTH);
                if (m >= 0 && m < 12) vals[m] += cents(t) / 100f;
            }
        } else {
            long step = 24L * 3600 * 1000;
            for (int i = 0; i < buckets; i++) labels[i] = (i + 1) + "日";
            if (period == WEEK) {
                for (int i = 0; i < 7; i++) labels[i] = Fmt.monthDay(from + i * step).replace("-", ".");
            }
            for (Txn t : txns) {
                if (!countable(t)) continue;
                int idx = (int) ((t.occurredAt - from) / step);
                if (idx >= 0 && idx < buckets) vals[idx] += cents(t) / 100f;
            }
        }
        trendChart.setDirection(direction);
        trendChart.setData(vals, labels);
    }

    private boolean countable(Txn t) {
        return t.originalTxnId == 0 && !t.isTransfer && t.status != Txn.STATUS_VOIDED;
    }

    private long cents(Txn t) {
        return t.direction == Txn.DIR_OUT ? t.remainingCents() : t.amountCents;
    }

    private int daysInMonth() {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(range()[0]);
        return c.getActualMaximum(Calendar.DAY_OF_MONTH);
    }

    private void styleSegment() {
        styleSeg(segWeek, period == WEEK);
        styleSeg(segMonth, period == MONTH);
        styleSeg(segYear, period == YEAR);
    }

    private void styleSeg(TextView v, boolean on) {
        if (on) {
            v.setBackgroundResource(R.drawable.bg_segment_on);
            v.setTextColor(0xFF37352F);
        } else {
            v.setBackgroundResource(0);
            v.setTextColor(0xFF78756F);
        }
    }

    private void styleTabs() {
        boolean out = direction == Txn.DIR_OUT;
        tabOut.setBackgroundResource(out ? R.drawable.bg_pill_expense : R.drawable.bg_pill_gray);
        tabOut.setTextColor(out ? 0xFFC2847A : 0xFF78756F);
        tabIn.setBackgroundResource(out ? R.drawable.bg_pill_gray : R.drawable.bg_pill_income);
        tabIn.setTextColor(out ? 0xFF78756F : 0xFF6FA08E);
    }
}
