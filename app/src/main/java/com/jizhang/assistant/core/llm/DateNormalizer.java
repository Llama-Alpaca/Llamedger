package com.jizhang.assistant.core.llm;

import java.util.Calendar;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 在本地把「昨天 20:57」「12月27日 09:31」「2026年12月28日20:57:16」换算成时间戳，绝不让大模型算日期。 */
public final class DateNormalizer {
    private static final Pattern CLOCK = Pattern.compile(
            "(\\d{1,2})\\s*[:：]\\s*(\\d{2})(?:\\s*[:：]\\s*(\\d{2}))?");
    private static final Pattern PREFIX_DAY = Pattern.compile(
            "(今天|昨天|前天)|(?:(\\d{4})\\s*年\\s*)?(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日");

    private DateNormalizer() {}

    /** 提取气泡或详情行里的时间片段（兼容前面混入图标误读字符，如「E 20:57」）。 */
    public static String extractStamp(String line) {
        if (line == null) return null;
        Matcher m = CLOCK.matcher(line);
        while (m.find()) {
            int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
            int s = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
            if (h > 23 || min > 59 || s > 59) continue;
            int start = m.start();
            String prefix = "";
            String before = line.substring(Math.max(0, start - 24), start);
            Matcher pm = PREFIX_DAY.matcher(before);
            while (pm.find()) prefix = pm.group();
            return (prefix + " " + line.substring(m.start(), m.end())).trim();
        }
        return null;
    }

    /** 解析时间文本；无法解析返回 -1。裸时间（无今天/昨天等前缀）若晚于当前时刻超过5分钟则视为前一天。 */
    public static long resolve(String raw, long now) {
        String stamp = extractStamp(raw);
        if (stamp == null) return -1;
        Matcher cm = CLOCK.matcher(stamp);
        if (!cm.find()) return -1;
        int hour = Integer.parseInt(cm.group(1));
        int minute = Integer.parseInt(cm.group(2));
        int second = cm.group(3) == null ? 0 : Integer.parseInt(cm.group(3));

        Calendar c = Calendar.getInstance(Locale.CHINA);
        c.setTimeInMillis(now);
        c.setLenient(false);
        int year = c.get(Calendar.YEAR), month = c.get(Calendar.MONTH), day = c.get(Calendar.DAY_OF_MONTH);
        boolean hasExplicitDay = false, implicitYear = false;

        String beforeClock = stamp.substring(0, cm.start());
        Matcher dm = Pattern.compile("(?:(\\d{4})\\s*年\\s*)?(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日").matcher(beforeClock);
        if (dm.find()) {
            hasExplicitDay = true;
            if (dm.group(1) != null) year = Integer.parseInt(dm.group(1));
            else implicitYear = true;
            month = Integer.parseInt(dm.group(2)) - 1;
            day = Integer.parseInt(dm.group(3));
            if (implicitYear && month == Calendar.DECEMBER && year > 0) {
                Calendar nowCal = Calendar.getInstance(Locale.CHINA);
                nowCal.setTimeInMillis(now);
                if (nowCal.get(Calendar.MONTH) == Calendar.JANUARY) year--;
            }
        } else if (beforeClock.contains("昨天")) {
            hasExplicitDay = true;
            c.add(Calendar.DATE, -1);
            year = c.get(Calendar.YEAR); month = c.get(Calendar.MONTH); day = c.get(Calendar.DAY_OF_MONTH);
        } else if (beforeClock.contains("前天")) {
            hasExplicitDay = true;
            c.add(Calendar.DATE, -2);
            year = c.get(Calendar.YEAR); month = c.get(Calendar.MONTH); day = c.get(Calendar.DAY_OF_MONTH);
        } else if (beforeClock.contains("今天")) {
            hasExplicitDay = true;
        }
        c.clear();
        c.setLenient(false);
        c.set(year, month, day, hour, minute, second);
        c.set(Calendar.MILLISECOND, 0);
        long value;
        try { value = c.getTimeInMillis(); }
        catch (IllegalArgumentException bad) { return -1; }
        if (!hasExplicitDay && value > now + 5 * 60000L) {
            c.add(Calendar.DATE, -1);
            value = c.getTimeInMillis();
        }
        if (implicitYear && value > now + 86400000L) {
            c.add(Calendar.YEAR, -1);
            value = c.getTimeInMillis();
        }
        return value;
    }
}
