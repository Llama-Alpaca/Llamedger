package com.jizhang.assistant.ui;

import android.content.Context;
import android.graphics.Paint;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.jizhang.assistant.R;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.ui.widget.CategoryIconView;
import com.jizhang.assistant.util.Fmt;

import java.util.ArrayList;
import java.util.List;

/** 流水列表适配器 */
public class TxnAdapter extends BaseAdapter {

    private final Context ctx;
    private final List<Txn> data = new ArrayList<Txn>();

    public TxnAdapter(Context ctx) {
        this.ctx = ctx;
    }

    public void setData(List<Txn> list) {
        data.clear();
        if (list != null) data.addAll(list);
        notifyDataSetChanged();
    }

    public List<Txn> getData() {
        return data;
    }

    public Txn getItemObj(int i) {
        return data.get(i);
    }

    @Override public int getCount() { return data.size(); }

    @Override public Object getItem(int i) { return data.get(i); }

    @Override public long getItemId(int i) { return data.get(i).id; }

    @Override
    public View getView(int pos, View convert, ViewGroup parent) {
        View v = convert;
        if (v == null) {
            v = LayoutInflater.from(ctx).inflate(R.layout.item_txn, parent, false);
        }
        bind(ctx, v, data.get(pos));
        return v;
    }

    /** 渲染一条流水到已 inflate 的 item 视图上（首页也复用这套渲染） */
    public static void bind(Context ctx, View v, Txn t) {
        TextView merchant = (TextView) v.findViewById(R.id.txnMerchant);
        TextView meta = (TextView) v.findViewById(R.id.txnMeta);
        TextView amount = (TextView) v.findViewById(R.id.txnAmount);
        TextView time = (TextView) v.findViewById(R.id.txnTime);
        TextView badge = (TextView) v.findViewById(R.id.txnBadge);
        CategoryIconView icon = (CategoryIconView) v.findViewById(R.id.txnIcon);
        TextView source = (TextView) v.findViewById(R.id.txnSource);

        String name = t.transferTo == null ? t.merchant : t.account + " → " + t.transferTo;
        if (t.autoCreated && t.isOut() && !t.isTransfer && (name == null || name.trim().isEmpty())) {
            name = "收款方未提供";
        }
        if (name == null || name.trim().length() == 0) {
            name = (t.category == null || t.category.length() == 0) ? "未分类" : t.category;
        }
        merchant.setText(name);

        // 分类图标：圆形底 + pictogram
        String cat = (t.category == null || t.category.length() == 0) ? "其他" : t.category;
        icon.setCategory(cat, t.direction);

        // 来源标签：自动 / 手动
        source.setText(t.autoCreated ? "自动" : "手动");

        // 副标题：分类 · 账户
        StringBuilder sb = new StringBuilder();
        sb.append(cat);
        if (t.viaWechat() && !"微信".equals(t.account)) sb.append(" · 微信");
        if (t.viaAlipay() && !"支付宝".equals(t.account)) sb.append(" · 支付宝");
        if (t.account != null && t.account.length() > 0) {
            sb.append(" · ").append(t.account);
        }
        meta.setText(sb.toString());

        // 金额：转账不带正负号（它不是收入也不是支出）
        long showCents = t.direction == Txn.DIR_OUT ? t.remainingCents() : t.amountCents;
        if (t.isTransfer) {
            amount.setText(Fmt.money(showCents));
            amount.setTextColor(0xFF78756F);
        } else {
            amount.setText(Fmt.signed(t.direction, showCents));
            amount.setTextColor(t.direction == Txn.DIR_IN ? 0xFF6FA08E : 0xFFC2847A);
        }

        time.setText(Fmt.time(t.occurredAt));

        // 角标
        if (t.isTransfer) {
            showBadge(badge, t.pairTxnId != 0 ? "转账·已配对" : "转账",
                    R.drawable.bg_pill_gray, 0xFF78756F);
        } else if (t.originalTxnId != 0) {
            showBadge(badge, "退款冲抵", R.drawable.bg_pill_red, 0xFFC97B7B);
        } else if (t.status == Txn.STATUS_VOIDED) {
            showBadge(badge, "已撤销", R.drawable.bg_pill_gray, 0xFF78756F);
        } else if (t.status == Txn.STATUS_PENDING) {
            showBadge(badge, "待确认退款", R.drawable.bg_pill_red, 0xFFC97B7B);
        } else if (t.refundedCents > 0) {
            showBadge(badge, "已退" + Fmt.money(t.refundedCents),
                    R.drawable.bg_pill_red, 0xFFC97B7B);
        } else if (t.autoCreated && t.isOut() && !t.categoryEdited && "其他".equals(t.category)) {
            showBadge(badge, "待分类", R.drawable.bg_pill_gray, 0xFFD4A857);
        } else if (t.confidence > 0 && t.confidence < 60 && t.autoCreated) {
            showBadge(badge, "待核对", R.drawable.bg_pill_gray, 0xFFD4A857);
        } else {
            badge.setVisibility(View.GONE);
        }

        // 已撤销的支出加删除线
        if (t.status == Txn.STATUS_VOIDED) {
            merchant.setPaintFlags(merchant.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
            amount.setPaintFlags(amount.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
            merchant.setTextColor(0xFFA8A59E);
            amount.setTextColor(0xFFA8A59E);
        } else {
            merchant.setPaintFlags(merchant.getPaintFlags() & (~Paint.STRIKE_THRU_TEXT_FLAG));
            amount.setPaintFlags(amount.getPaintFlags() & (~Paint.STRIKE_THRU_TEXT_FLAG));
            merchant.setTextColor(0xFF37352F);
        }
    }

    private static void showBadge(TextView badge, String text, int bg, int color) {
        badge.setVisibility(View.VISIBLE);
        badge.setText(text);
        badge.setTextColor(color);
        badge.setBackgroundResource(bg);
    }
}
