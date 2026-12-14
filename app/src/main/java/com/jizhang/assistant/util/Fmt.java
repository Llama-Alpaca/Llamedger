package com.jizhang.assistant.util;

import com.jizhang.assistant.core.parse.AmountParser;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** 格式化工具 */
public final class Fmt {

    private Fmt() {}

    private static final SimpleDateFormat DATE = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm", Locale.CHINA);
    private static final SimpleDateFormat DATETIME =
            new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
    private static final SimpleDateFormat MD = new SimpleDateFormat("MM-dd", Locale.CHINA);
    private static final SimpleDateFormat MONTH = new SimpleDateFormat("yyyy年MM月", Locale.CHINA);

    public static String money(long cents) {
        return "¥" + AmountParser.yuan(cents);
    }

    /** 带符号金额：支出显示 -，收入显示 + */
    public static String signed(int direction, long cents) {
        return (direction == 0 ? "-" : "+") + "¥" + AmountParser.yuan(cents);
    }

    public static String date(long t) {
        return DATE.format(new Date(t));
    }

    public static String time(long t) {
        return TIME.format(new Date(t));
    }

    public static String dateTime(long t) {
        return DATETIME.format(new Date(t));
    }

    public static String monthDay(long t) {
        return MD.format(new Date(t));
    }

    public static String month(long t) {
        return MONTH.format(new Date(t));
    }

    /** 日期分组头：12.07 星期一 */
    private static final SimpleDateFormat DAY_GROUP =
            new SimpleDateFormat("MM.dd EEEE", Locale.CHINA);

    public static String dayGroup(long t) {
        return DAY_GROUP.format(new Date(t));
    }

    public static String hm(long t) {
        return TIME.format(new Date(t));
    }

    /** 一年中的第几月，用于年度趋势图的横轴 */
    private static final SimpleDateFormat MONTH_NUM = new SimpleDateFormat("M月", Locale.CHINA);

    public static String monthNum(long t) {
        return MONTH_NUM.format(new Date(t));
    }

    public static long startOfWeek(long t) {
        Calendar c = Calendar.getInstance(Locale.CHINA);
        c.setFirstDayOfWeek(Calendar.MONDAY);
        c.setTimeInMillis(t);
        c.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static long addDays(long t, int days) {
        return t + days * 24L * 3600 * 1000;
    }

    public static long addYears(long t, int delta) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        c.add(Calendar.YEAR, delta);
        return c.getTimeInMillis();
    }

    public static long startOfYear(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(Calendar.MONTH, 0);
        c.set(Calendar.DAY_OF_MONTH, 1);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static long endOfYear(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(startOfYear(t));
        c.add(Calendar.YEAR, 1);
        return c.getTimeInMillis() - 1;
    }

    /** 区间标签：周 / 月 / 年 */
    public static String rangeLabel(long anchor, int period) {
        if (period == 0) {
            long s = startOfWeek(anchor);
            return MONTH_DAY.format(new Date(s)) + " - " + MONTH_DAY.format(new Date(s + 6 * DAY_MS));
        }
        if (period == 1) return month(anchor);
        return new SimpleDateFormat("yyyy年", Locale.CHINA).format(new Date(anchor));
    }

    private static final SimpleDateFormat MONTH_DAY = new SimpleDateFormat("MM.dd", Locale.CHINA);
    private static final long DAY_MS = 24L * 3600 * 1000;

    public static long startOfDay(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static long endOfDay(long t) {
        return startOfDay(t) + 24L * 3600 * 1000 - 1;
    }

    public static long startOfMonth(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(Calendar.DAY_OF_MONTH, 1);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static long endOfMonth(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(Calendar.DAY_OF_MONTH, c.getActualMaximum(Calendar.DAY_OF_MONTH));
        c.set(Calendar.HOUR_OF_DAY, 23);
        c.set(Calendar.MINUTE, 59);
        c.set(Calendar.SECOND, 59);
        c.set(Calendar.MILLISECOND, 999);
        return c.getTimeInMillis();
    }

    public static long addMonths(long t, int delta) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        c.add(Calendar.MONTH, delta);
        return c.getTimeInMillis();
    }

    /** 相对时间描述：刚刚 / 5分钟前 / 3小时前 / 2天前 */
    public static String relative(long t) {
        long d = System.currentTimeMillis() - t;
        if (d < 60_000L) return "刚刚";
        if (d < 3600_000L) return (d / 60_000L) + "分钟前";
        if (d < 24 * 3600_000L) return (d / 3600_000L) + "小时前";
        if (d < 30L * 24 * 3600_000L) return (d / (24 * 3600_000L)) + "天前";
        return date(t);
    }
}
