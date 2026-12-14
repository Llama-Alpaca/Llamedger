package com.jizhang.assistant.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.jizhang.assistant.App;
import com.jizhang.assistant.R;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.db.SqliteStore;
import com.jizhang.assistant.ui.widget.CategoryIconView;
import com.jizhang.assistant.util.Fmt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 报表分类明细：周期 + 分类汇总 + 按日分组的账单 */
public class CategoryDetailActivity extends Activity {

    private SqliteStore store;
    private LinearLayout detailList;
    private TextView detailEmpty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_category_detail);
        store = App.db();
        detailList = (LinearLayout) findViewById(R.id.detailList);
        detailEmpty = (TextView) findViewById(R.id.detailEmpty);

        ((ImageView) findViewById(R.id.back)).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });

        final Intent in = getIntent();
        final String cat = in.getStringExtra("category");
        final long from = in.getLongExtra("from", 0);
        final long to = in.getLongExtra("to", 0);
        final int direction = in.getIntExtra("direction", Txn.DIR_OUT);
        String label = in.getStringExtra("period_label");
        String name = cat == null || cat.length() == 0 ? "其他" : cat;

        ((TextView) findViewById(R.id.detailName)).setText(name);
        ((TextView) findViewById(R.id.detailCat)).setText(name);
        ((TextView) findViewById(R.id.detailPeriod)).setText(label == null ? "" : label);
        CategoryIconView icon = (CategoryIconView) findViewById(R.id.detailIcon);
        icon.setCategory(name, direction);

        SqliteStore.TxnFilter f = new SqliteStore.TxnFilter();
        f.from = from;
        f.to = to;
        f.direction = direction;
        f.category = cat;
        f.includeVoided = false;
        f.limit = 1000;
        List<Txn> all = store.query(f);

        List<Txn> rows = new ArrayList<Txn>();
        long total = 0;
        for (Txn t : all) {
            if (t.originalTxnId != 0 || t.isTransfer || t.status == Txn.STATUS_VOIDED) continue;
            rows.add(t);
            total += (direction == Txn.DIR_OUT ? t.remainingCents() : t.amountCents);
        }
        ((TextView) findViewById(R.id.detailTotalLabel))
                .setText(direction == Txn.DIR_IN ? "总收入" : "总支出");
        TextView totalView = (TextView) findViewById(R.id.detailTotal);
        totalView.setText(Fmt.money(total));
        totalView.setTextColor(direction == Txn.DIR_IN ? 0xFF6FA08E : 0xFFC2847A);
        ((TextView) findViewById(R.id.detailCount)).setText(rows.size() + "笔");

        detailList.removeAllViews();
        if (rows.isEmpty()) {
            detailList.setVisibility(View.GONE);
            detailEmpty.setVisibility(View.VISIBLE);
            return;
        }
        detailList.setVisibility(View.VISIBLE);
        detailEmpty.setVisibility(View.GONE);

        LinkedHashMap<Long, List<Txn>> groups = new LinkedHashMap<Long, List<Txn>>();
        for (Txn t : rows) {
            long day = Fmt.startOfDay(t.occurredAt);
            List<Txn> g = groups.get(day);
            if (g == null) {
                g = new ArrayList<Txn>();
                groups.put(day, g);
            }
            g.add(t);
        }

        LayoutInflater inf = LayoutInflater.from(this);
        for (Map.Entry<Long, List<Txn>> e : groups.entrySet()) {
            List<Txn> dayRows = e.getValue();
            long daySum = 0;
            for (Txn x : dayRows) {
                daySum += (direction == Txn.DIR_OUT ? x.remainingCents() : x.amountCents);
            }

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
            sum.setText(Fmt.money(daySum));
            sum.setTextSize(10);
            sum.setTextColor(0xFF78756F);
            head.addView(sum);
            detailList.addView(head);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.bg_card);
            for (int i = 0; i < dayRows.size(); i++) {
                if (i > 0) card.addView(divider());
                final Txn item = dayRows.get(i);
                View row = inf.inflate(R.layout.item_txn, card, false);
                TxnAdapter.bind(this, row, item);
                row.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        Intent edit = new Intent(CategoryDetailActivity.this, AddTxnActivity.class);
                        edit.putExtra("txn_id", item.id);
                        startActivity(edit);
                    }
                });
                card.addView(row);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(this, 10);
            detailList.addView(card, lp);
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
}
