package com.jizhang.assistant.ui.widget;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.TextView;

/**
 * 分类图标：直接用系统 emoji，不自绘。
 * 列表里就是一枚表情；记一笔的宫格里，选中项加一个浅色圆底。
 */
public class CategoryIconView extends TextView {

    private static final String E_REFUND = "🔄";
    private static final String E_TRANSFER = "🔁";
    private static final String E_INCOME = "💰";
    private static final String E_INVEST = "📈";
    private static final String E_FOOD = "🍜";
    private static final String E_BAG = "🛍️";
    private static final String E_TRANSIT = "🚇";
    private static final String E_HOUSE = "🏠";
    private static final String E_PHONE = "📱";
    private static final String E_GAME = "🎮";
    private static final String E_PILL = "💊";
    private static final String E_BOOK = "📚";
    private static final String E_GIFT = "🎁";
    private static final String E_PLANE = "✈️";
    private static final String E_BANK = "🏦";
    private static final String E_OTHER = "🧾";

    public CategoryIconView(Context c, AttributeSet a) {
        super(c, a);
        setGravity(Gravity.CENTER);
        setIncludeFontPadding(false);
    }

    /** 列表 / 明细 / 排行：只显示 emoji，不加底色 */
    public void setCategory(String cat, int direction) {
        setText(emojiOf(cat, direction));
        setBackground(null);
        setAlpha(1f);
    }

    /** 记一笔宫格：选中 = 模式色浅底圆 + emoji；未选中 = 透明底 + 变淡 */
    public void setPicker(String cat, int direction, boolean selected) {
        setText(emojiOf(cat, direction));
        if (selected) {
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(direction == 1 ? 0xFFE7F0EB : 0xFFF7EBE8);
            setBackground(d);
            setAlpha(1f);
        } else {
            setBackground(null);
            setAlpha(0.45f);
        }
    }

    private static String emojiOf(String cat, int direction) {
        if (cat == null || cat.length() == 0) {
            return direction == 1 ? E_INCOME : E_OTHER;
        }
        if (cat.contains("退款")) return E_REFUND;
        if (cat.contains("转账") || cat.contains("信用借还")
                || cat.contains("提现充值")) return E_TRANSFER;
        if (cat.contains("收入") || cat.contains("工资")) return E_INCOME;
        if (cat.contains("理财")) return E_INVEST;
        if (cat.contains("餐") || cat.contains("外卖")) return E_FOOD;
        if (cat.contains("购物") || cat.contains("服饰") || cat.contains("美容")) return E_BAG;
        if (cat.contains("交通") || cat.contains("出行")) return E_TRANSIT;
        if (cat.contains("居住") || cat.contains("住房") || cat.contains("房租")) return E_HOUSE;
        if (cat.contains("通讯") || cat.contains("话费")) return E_PHONE;
        if (cat.contains("娱乐") || cat.contains("运动") || cat.contains("亲子")) return E_GAME;
        if (cat.contains("医疗") || cat.contains("健康")) return E_PILL;
        if (cat.contains("教育") || cat.contains("书本")) return E_BOOK;
        if (cat.contains("人情") || cat.contains("红包") || cat.contains("礼物")) return E_GIFT;
        if (cat.contains("旅行") || cat.contains("旅游")) return E_PLANE;
        if (cat.contains("金融") || cat.contains("银行")) return E_BANK;
        return direction == 1 ? E_INCOME : E_OTHER;
    }
}
