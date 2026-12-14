package com.jizhang.assistant.ui;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.widget.TextView;

import com.jizhang.assistant.R;

/**
 * 底部导航：账单 / 报表 / 设置 三个主页面共用。
 *
 * 用 CLEAR_TOP + SINGLE_TOP 复用已有页面，避免在多个 tab 之间反复点按后
 * 返回栈里堆出一长串 Activity。
 */
public final class Nav {

    private Nav() {}

    public static final int BILL = 0;
    public static final int STATS = 1;
    public static final int SETTINGS = 2;

    private static final int ON = 0xFF4C5A56;      // brand
    private static final int OFF = 0xFFA8A59E;     // text_mute

    public static void bind(final Activity a, int current) {
        tab(a, R.id.navBill, R.id.navBillIcon, R.id.navBillText,
                current == BILL, MainActivity.class);
        tab(a, R.id.navStats, R.id.navStatsIcon, R.id.navStatsText,
                current == STATS, StatsActivity.class);
        tab(a, R.id.navSettings, R.id.navSettingsIcon, R.id.navSettingsText,
                current == SETTINGS, SettingsActivity.class);
    }

    private static void tab(final Activity a, int boxId, int iconId, int textId,
                            boolean active, final Class<?> target) {
        TextView icon = (TextView) a.findViewById(iconId);
        TextView text = (TextView) a.findViewById(textId);
        if (icon != null) icon.setAlpha(active ? 1f : 0.42f);
        if (text != null) text.setTextColor(active ? ON : OFF);

        View box = a.findViewById(boxId);
        if (box == null) return;
        box.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Intent i = new Intent(a, target);
                i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                a.startActivity(i);
                a.overridePendingTransition(0, 0);
            }
        });
    }
}
