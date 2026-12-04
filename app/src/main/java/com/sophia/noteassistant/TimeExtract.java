package com.sophia.noteassistant;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure time-expression extraction (no Android deps, unit tested with a
 * fixed injected clock). Extracts every time mention in a message with
 * its original text span, so compound sentences keep each time attached
 * to its own segment.
 *
 * Semantics:
 * - Date/weekday without a clock defaults to 09:00, marked inferred.
 * - Deadline date without a clock defaults to 23:59, marked inferred.
 * - Period words (afternoon/evening/tonight/weekend) get a default
 *   clock, marked inferred.
 * - A bare clock / today / bare weekday already past rolls forward
 *   (next day / next week) and is marked rolled: "下午3点提醒" said in
 *   the evening means tomorrow 15:00, not a silent past alarm.
 * - An explicit absolute date in the past is kept and marked past so
 *   the caller can ask instead of silently rescheduling history.
 * Not supported: lunar calendar dates, public holidays, fuzzy ranges
 * like "月底" / "过几天" (no mention is returned, never fabricated).
 */
public class TimeExtract {
    public static final int FLAG_INFERRED = 1;
    public static final int FLAG_ROLLED = 2;
    public static final int FLAG_DEADLINE = 4;
    public static final int FLAG_PAST = 8;

    public static class Mention {
        public String text = "";   // original fragment, incl. deadline marker
        public int start = 0, end = 0;
        public long at = 0;
        public String kind = "";   // absolute/relative/weekday/clock/duration/period
        public int flags = 0;
        public boolean inferred() { return (flags & FLAG_INFERRED) != 0; }
        public boolean rolled() { return (flags & FLAG_ROLLED) != 0; }
        public boolean deadline() { return (flags & FLAG_DEADLINE) != 0; }
        public boolean past() { return (flags & FLAG_PAST) != 0; }
    }

    private static class Cand {
        int start, end, prio;
        long at; String kind; int flags;
        boolean dateOnly; // deadline may move default to 23:59
        Cand(int s, int e, long at, String kind, int flags, int prio) {
            start = s; end = e; this.at = at; this.kind = kind; this.flags = flags; this.prio = prio;
        }
    }

    private static final String NUM = "(?:\\d{1,2}|[一二两三四五六七八九十]{1,3})";
    private static final String PERIOD_ZH = "(凌晨|清晨|早上|上午|中午|下午|傍晚|晚上|夜里)";
    private static final String CLOCK_ZH = "(?:" + PERIOD_ZH + "\\s*)?(" + NUM + ")点(半|一刻|(" + NUM + ")分)?";
    private static final String CLOCK_COLON = "(\\d{1,2})[:：](\\d{2})";
    private static final String CLOCK_EN = "(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)";
    private static final String PERIOD_EN = "(morning|afternoon|evening|night|noon)";

    public static List<Mention> extract(String text, long now) {
        return extract(text, now, TimeZone.getDefault());
    }

    public static List<Mention> extract(String text, long now, TimeZone zone) {
        List<Mention> out = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) return out;
        String s = text;
        String low = s.toLowerCase(Locale.US);
        List<Cand> cands = new ArrayList<>();
        collectDurations(s, low, now, cands);
        collectZh(s, now, zone, cands);
        collectEn(s, low, now, zone, cands);
        // Longest / most specific wins overlaps (composite date+clock
        // beats its inner day and clock fragments).
        cands.sort((a, b) -> {
            int la = a.end - a.start, lb = b.end - b.start;
            if (la != lb) return lb - la;
            return b.prio - a.prio;
        });
        List<Cand> picked = new ArrayList<>();
        for (Cand c : cands) {
            boolean overlap = false;
            for (Cand p : picked) if (c.start < p.end && p.start < c.end) { overlap = true; break; }
            if (!overlap) picked.add(c);
        }
        picked.sort((a, b) -> a.start - b.start);
        for (Cand c : picked) {
            Mention m = new Mention();
            m.start = c.start; m.end = c.end; m.at = c.at; m.kind = c.kind; m.flags = c.flags;
            applyDeadline(s, low, c, m, zone);
            m.text = s.substring(m.start, m.end);
            out.add(m);
        }
        return out;
    }

    public static Mention first(String text, long now) {
        List<Mention> ms = extract(text, now);
        return ms.isEmpty() ? null : ms.get(0);
    }
    public static Mention first(String text, long now, TimeZone zone) {
        List<Mention> ms = extract(text, now, zone);
        return ms.isEmpty() ? null : ms.get(0);
    }

    /** Deadline markers extend the fragment and move a date-only
     *  default from 09:00 to 23:59 (by that day, not at 9am). */
    private static void applyDeadline(String s, String low, Cand c, Mention m, TimeZone zone) {
        String after = s.substring(Math.min(m.end, s.length()));
        String before = s.substring(0, m.start);
        boolean dl = false;
        Matcher am = Pattern.compile("^(之前|以前|前)").matcher(after);
        if (am.find() && !after.startsWith("前天")) { dl = true; m.end += am.group(1).length(); }
        if (before.endsWith("截止") || before.endsWith("最迟") || before.endsWith("不晚于")) dl = true;
        String bl = before.toLowerCase(Locale.US);
        if (bl.endsWith("by ") || bl.endsWith("before ") || bl.endsWith("no later than ")) dl = true;
        if (!dl) return;
        m.flags |= FLAG_DEADLINE;
        if (c.dateOnly && m.inferred()) {
            Calendar cal = Calendar.getInstance(zone);
            cal.setTimeInMillis(m.at);
            cal.set(Calendar.HOUR_OF_DAY, 23);
            cal.set(Calendar.MINUTE, 59);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            m.at = cal.getTimeInMillis();
        }
    }

    // ---------- helpers ----------
    private static Calendar calAt(long now, TimeZone zone) {
        Calendar c = Calendar.getInstance(zone);
        c.setTimeInMillis(now);
        return c;
    }
    private static long atClock(Calendar day, int hour, int minute) {
        Calendar c = (Calendar) day.clone();
        c.set(Calendar.HOUR_OF_DAY, hour);
        c.set(Calendar.MINUTE, minute);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
    /** Date-only mention for today whose inferred 09:00 already passed:
     *  infer this evening 20:00 instead of rolling a whole day/week.
     *  Returns adjusted at, or -1 when not applicable. */
    private static long sameDayEvening(Calendar day, long now, TimeZone zone) {
        Calendar n = calAt(now, zone);
        if (day.get(Calendar.YEAR) != n.get(Calendar.YEAR)
                || day.get(Calendar.DAY_OF_YEAR) != n.get(Calendar.DAY_OF_YEAR)) return -1;
        long eve = atClock(day, 20, 0);
        return eve > now ? eve : -1;
    }
    private static int cnNum(String t) {
        if (t == null) return -1;
        if (t.matches("\\d+")) return Integer.parseInt(t);
        String digits = "零一二三四五六七八九";
        if (t.equals("两")) return 2;
        if (t.equals("十")) return 10;
        int i = t.indexOf('十');
        if (i >= 0) {
            int tens = i == 0 ? 1 : digits.indexOf(t.charAt(0));
            int ones = i == t.length() - 1 ? 0 : digits.indexOf(t.charAt(i + 1));
            if (tens < 0 || ones < 0) return -1;
            return tens * 10 + ones;
        }
        if (t.length() == 1) return digits.indexOf(t.charAt(0));
        return -1;
    }
    /** Default clock for a period word; -1 if unknown. */
    private static int periodHour(String p) {
        if (p == null) return -1;
        switch (p) {
            case "凌晨": return 2;
            case "清晨": case "早上": case "上午": case "morning": return 9;
            case "中午": case "noon": return 12;
            case "下午": case "afternoon": return 15;
            case "傍晚": case "evening": return 18;
            case "晚上": case "夜里": case "night": return 20;
            default: return -1;
        }
    }
    /** Apply a period word to a 1-12 clock hour. */
    private static int applyPeriod(String p, int hour) {
        if (p == null) return hour;
        switch (p) {
            case "下午": case "傍晚": case "晚上": case "夜里":
                return hour < 12 ? hour + 12 : hour;
            case "中午":
                return hour == 12 ? 12 : (hour < 12 ? hour + 12 : hour);
            case "凌晨":
                return hour == 12 ? 0 : hour;
            default:
                return hour == 12 && (p.equals("上午") || p.equals("早上")) ? 0 : hour;
        }
    }
    /** Parse a zh clock fragment starting at matcher groups:
     *  g1 period, g2 hour, g3 half/quarter, g4 minutes. Returns {h,m} or null. */
    private static int[] zhClock(Matcher m, int base) {
        int hour = cnNum(m.group(base + 2));
        if (hour < 0 || hour > 23) return null;
        int minute = 0;
        String frac = m.group(base + 3);
        if ("半".equals(frac)) minute = 30;
        else if ("一刻".equals(frac)) minute = 15;
        else if (m.group(base + 4) != null) minute = cnNum(m.group(base + 4));
        if (minute < 0 || minute > 59) return null;
        hour = applyPeriod(m.group(base + 1), hour);
        if (hour > 23) return null;
        return new int[]{hour, minute};
    }

    // ---------- durations ----------
    private static void collectDurations(String s, String low, long now, List<Cand> out) {
        Matcher m = Pattern.compile("(半小时|一刻钟|半个小时)后").matcher(s);
        while (m.find()) out.add(new Cand(m.start(), m.end(),
                now + (m.group(1).contains("一刻") ? 900000L : 1800000L), "duration", 0, 5));
        m = Pattern.compile("(" + NUM + ")\\s*(分钟|小时|天|周|星期)后").matcher(s);
        while (m.find()) {
            int n = cnNum(m.group(1));
            if (n <= 0) continue;
            long unit = m.group(2).equals("分钟") ? 60000L
                    : m.group(2).equals("小时") ? 3600000L
                    : m.group(2).equals("天") ? 86400000L : 604800000L;
            out.add(new Cand(m.start(), m.end(), now + n * unit, "duration", 0, 5));
        }
        m = Pattern.compile("\\bin\\s+(\\d+)\\s*(minutes?|mins?|hours?|hrs?|days?|weeks?)\\b").matcher(low);
        while (m.find()) {
            long n = Long.parseLong(m.group(1));
            String u = m.group(2);
            long unit = u.startsWith("min") ? 60000L : u.startsWith("h") ? 3600000L
                    : u.startsWith("day") ? 86400000L : 604800000L;
            out.add(new Cand(m.start(), m.end(), now + n * unit, "duration", 0, 5));
        }
        m = Pattern.compile("\\bhalf an hour\\b").matcher(low);
        while (m.find()) out.add(new Cand(m.start(), m.end(), now + 1800000L, "duration", 0, 5));
        m = Pattern.compile("\\b(a|an|one)\\s+(hour|day|week)\\s+later\\b").matcher(low);
        while (m.find()) {
            long unit = m.group(2).equals("hour") ? 3600000L
                    : m.group(2).equals("day") ? 86400000L : 604800000L;
            out.add(new Cand(m.start(), m.end(), now + unit, "duration", 0, 5));
        }
    }

    // ---------- Chinese ----------
    private static void collectZh(String s, long now, TimeZone zone, List<Cand> out) {
        // Absolute date, optional period/clock: 2026年1月3日 / 12月5日下午3点
        Matcher m = Pattern.compile("(?:(\\d{4})年)?(\\d{1,2})月(\\d{1,2})[日号](?:\\s*" + PERIOD_ZH + ")?(?:\\s*" + CLOCK_ZH + "|\\s*" + CLOCK_COLON + ")?").matcher(s);
        while (m.find()) {
            int month = Integer.parseInt(m.group(2)), day = Integer.parseInt(m.group(3));
            if (month < 1 || month > 12 || day < 1 || day > 31) continue;
            Calendar c = calAt(now, zone);
            boolean explicitYear = m.group(1) != null;
            if (explicitYear) c.set(Calendar.YEAR, Integer.parseInt(m.group(1)));
            c.set(Calendar.MONTH, month - 1);
            c.set(Calendar.DAY_OF_MONTH, day);
            int flags = 0; boolean dateOnly = true;
            int[] hm = clockAfterZh(m, 4, 4);
            if (hm != null) { dateOnly = false; }
            else if (m.group(4) != null) { hm = new int[]{periodHour(m.group(4)), 0}; flags |= FLAG_INFERRED; }
            else { hm = new int[]{9, 0}; flags |= FLAG_INFERRED; }
            long at = atClock(c, hm[0], hm[1]);
            if (at <= now) {
                long eve = dateOnly ? sameDayEvening(c, now, zone) : -1;
                if (eve > 0) at = eve;
                else if (explicitYear) flags |= FLAG_PAST;
                else { c.add(Calendar.YEAR, 1); at = atClock(c, hm[0], hm[1]); flags |= FLAG_ROLLED; }
            }
            Cand cand = new Cand(m.start(), m.end(), at, "absolute", flags, 6);
            cand.dateOnly = dateOnly;
            out.add(cand);
        }
        // Relative day, optional period/clock: 明天下午3点 / 今晚 / 大后天
        m = Pattern.compile("(大后天|后天|明天|明晚|明早|今天|今晚|今早)(?:\\s*" + PERIOD_ZH + ")?(?:\\s*" + CLOCK_ZH + "|\\s*" + CLOCK_COLON + ")?").matcher(s);
        while (m.find()) {
            String d = m.group(1);
            int add = d.equals("大后天") ? 3 : d.equals("后天") ? 2
                    : (d.equals("明天") || d.equals("明晚") || d.equals("明早")) ? 1 : 0;
            Calendar c = calAt(now, zone);
            c.add(Calendar.DAY_OF_YEAR, add);
            int flags = 0; boolean dateOnly = true;
            int[] hm = clockAfterZh(m, 2, 2);
            String period = m.group(2);
            if (hm != null) dateOnly = false;
            else {
                if (period == null) {
                    if (d.equals("今晚") || d.equals("明晚")) period = "晚上";
                    else if (d.equals("今早") || d.equals("明早")) period = "早上";
                }
                hm = new int[]{period != null ? periodHour(period) : 9, 0};
                flags |= FLAG_INFERRED;
            }
            long at = atClock(c, hm[0], hm[1]);
            if (at <= now && add == 0) {
                long eve = dateOnly ? sameDayEvening(c, now, zone) : -1;
                if (eve > 0) at = eve;
                else { at += 86400000L; flags |= FLAG_ROLLED; }
            }
            Cand cand = new Cand(m.start(), m.end(), at, "relative", flags, 6);
            cand.dateOnly = dateOnly;
            out.add(cand);
        }
        // Weekday, optional period/clock: 下周一 / 周五下午3点 / 下下周三
        m = Pattern.compile("(下下周|下周|本周|这周|下下星期|下星期|本星期|星期|周)([一二三四五六日天])(?:\\s*" + PERIOD_ZH + ")?(?:\\s*" + CLOCK_ZH + "|\\s*" + CLOCK_COLON + ")?").matcher(s);
        while (m.find()) {
            String pre = m.group(1);
            int target = "一二三四五六".indexOf(m.group(2)) + 2;
            if (m.group(2).equals("日") || m.group(2).equals("天")) target = Calendar.SUNDAY;
            Calendar c = calAt(now, zone);
            int today = c.get(Calendar.DAY_OF_WEEK);
            int diff;
            boolean explicitThis = pre.startsWith("本") || pre.startsWith("这");
            if (pre.startsWith("下下")) {
                int toMon = (Calendar.MONDAY - today + 7) % 7; if (toMon == 0) toMon = 7;
                diff = toMon + 7 + (target - Calendar.MONDAY + 7) % 7;
            } else if (pre.startsWith("下")) {
                int toMon = (Calendar.MONDAY - today + 7) % 7; if (toMon == 0) toMon = 7;
                diff = toMon + (target - Calendar.MONDAY + 7) % 7;
            } else if (explicitThis) {
                int toMon = (today - Calendar.MONDAY + 7) % 7;
                diff = (target - Calendar.MONDAY + 7) % 7 - toMon;
            } else {
                diff = (target - today + 7) % 7;
            }
            c.add(Calendar.DAY_OF_YEAR, diff);
            int flags = 0; boolean dateOnly = true;
            int[] hm = clockAfterZh(m, 3, 3);
            if (hm != null) dateOnly = false;
            else if (m.group(3) != null) { hm = new int[]{periodHour(m.group(3)), 0}; flags |= FLAG_INFERRED; }
            else { hm = new int[]{9, 0}; flags |= FLAG_INFERRED; }
            long at = atClock(c, hm[0], hm[1]);
            if (at <= now) {
                long eve = dateOnly ? sameDayEvening(c, now, zone) : -1;
                if (eve > 0) at = eve;
                else if (explicitThis || pre.startsWith("下")) flags |= FLAG_PAST;
                else { at += 7 * 86400000L; flags |= FLAG_ROLLED; }
            }
            Cand cand = new Cand(m.start(), m.end(), at, "weekday", flags, 6);
            cand.dateOnly = dateOnly;
            out.add(cand);
        }
        // Weekend: 周末 / 这周末 / 下周末 (Saturday 09:00 inferred)
        m = Pattern.compile("(下周末|这周末|本周末|周末)(?:\\s*" + CLOCK_ZH + ")?").matcher(s);
        while (m.find()) {
            Calendar c = calAt(now, zone);
            int today = c.get(Calendar.DAY_OF_WEEK);
            int diff = (Calendar.SATURDAY - today + 7) % 7;
            if (m.group(1).startsWith("下")) diff += 7;
            c.add(Calendar.DAY_OF_YEAR, diff);
            int flags = FLAG_INFERRED;
            int[] hm = null;
            if (m.group(2) != null || m.group(3) != null) hm = zhClock(m, 1);
            if (hm != null) flags = 0; else hm = new int[]{9, 0};
            long at = atClock(c, hm[0], hm[1]);
            if (at <= now && !m.group(1).startsWith("下")) { at += 7 * 86400000L; flags |= FLAG_ROLLED; }
            Cand cand = new Cand(m.start(), m.end(), at, "period", flags, 5);
            cand.dateOnly = hm[0] == 9 && (flags & FLAG_INFERRED) != 0;
            out.add(cand);
        }
        // Bare period with day implied today: 今晚 handled above; 下午 alone is too vague, skip.
        // Bare clock: 下午3点 / 晚上8点半 / 15:30 / 凌晨2点
        m = Pattern.compile(CLOCK_ZH).matcher(s);
        while (m.find()) {
            // Require a period word or 点 with explicit hour; plain "3点" ok.
            int[] hm = zhClock(m, 0);
            if (hm == null) continue;
            Calendar c = calAt(now, zone);
            long at = atClock(c, hm[0], hm[1]);
            int flags = 0;
            if (at <= now) { at += 86400000L; flags |= FLAG_ROLLED; }
            out.add(new Cand(m.start(), m.end(), at, "clock", flags, 4));
        }
        m = Pattern.compile(CLOCK_COLON).matcher(s);
        while (m.find()) {
            int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
            if (h > 23 || min > 59) continue;
            Calendar c = calAt(now, zone);
            long at = atClock(c, h, min);
            int flags = 0;
            if (at <= now) { at += 86400000L; flags |= FLAG_ROLLED; }
            out.add(new Cand(m.start(), m.end(), at, "clock", flags, 4));
        }
    }

    /** Clock groups after a day fragment. periodGroup = the standalone
     *  period group index; clockBase = group index before CLOCK_ZH's
     *  period group. Colon clock groups follow CLOCK_ZH's 4 groups. */
    private static int[] clockAfterZh(Matcher m, int periodGroup, int clockBase) {
        // CLOCK_ZH groups: period, hour, frac, minutes (base+1..base+4)
        if (m.group(clockBase + 2) != null) {
            int[] hm = zhClock(m, clockBase);
            if (hm != null) {
                if (m.group(clockBase + 1) == null && m.group(periodGroup) != null)
                    hm[0] = applyPeriod(m.group(periodGroup), hm[0]);
                return hm;
            }
        }
        int colonBase = clockBase + 4;
        if (m.group(colonBase + 1) != null) {
            int h = Integer.parseInt(m.group(colonBase + 1));
            int min = Integer.parseInt(m.group(colonBase + 2));
            if (h <= 23 && min <= 59) return new int[]{h, min};
        }
        return null;
    }

    // ---------- English ----------
    private static final String[] MONTHS = {"january","february","march","april","may","june",
            "july","august","september","october","november","december"};
    private static final String[] DAYS = {"sunday","monday","tuesday","wednesday","thursday","friday","saturday"};

    private static int[] enClock(Matcher m, int base) {
        // CLOCK_EN groups: hour, minute, ampm
        if (m.group(base + 1) == null) return null;
        int h = Integer.parseInt(m.group(base + 1)) % 12;
        int min = m.group(base + 2) != null ? Integer.parseInt(m.group(base + 2)) : 0;
        if ("pm".equals(m.group(base + 3))) h += 12;
        if (min > 59) return null;
        return new int[]{h, min};
    }

    private static void collectEn(String s, String low, long now, TimeZone zone, List<Cand> out) {
        String monthAlt = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)";
        // Dec 5 / December 5, 2026, optional at 3pm
        Matcher m = Pattern.compile("\\b" + monthAlt + "\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?(?:\\s+at\\s+" + CLOCK_EN + ")?").matcher(low);
        while (m.find()) {
            int month = monthIndex(m.group(1));
            int day = Integer.parseInt(m.group(2));
            if (month < 0 || day < 1 || day > 31) continue;
            Calendar c = calAt(now, zone);
            boolean explicitYear = m.group(3) != null;
            if (explicitYear) c.set(Calendar.YEAR, Integer.parseInt(m.group(3)));
            c.set(Calendar.MONTH, month);
            c.set(Calendar.DAY_OF_MONTH, day);
            int flags = 0; boolean dateOnly = true;
            int[] hm = enClock(m, 3);
            if (hm != null) dateOnly = false;
            else { hm = new int[]{9, 0}; flags |= FLAG_INFERRED; }
            long at = atClock(c, hm[0], hm[1]);
            if (at <= now) {
                long eve = dateOnly ? sameDayEvening(c, now, zone) : -1;
                if (eve > 0) at = eve;
                else if (explicitYear) flags |= FLAG_PAST;
                else { c.add(Calendar.YEAR, 1); at = atClock(c, hm[0], hm[1]); flags |= FLAG_ROLLED; }
            }
            Cand cand = new Cand(m.start(), m.end(), at, "absolute", flags, 6);
            cand.dateOnly = dateOnly;
            out.add(cand);
        }
        // 5 Dec
        m = Pattern.compile("\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+" + monthAlt + "(?:\\s+(\\d{4}))?(?:\\s+at\\s+" + CLOCK_EN + ")?").matcher(low);
        while (m.find()) {
            int day = Integer.parseInt(m.group(1));
            int month = monthIndex(m.group(2));
            if (month < 0 || day < 1 || day > 31) continue;
            Calendar c = calAt(now, zone);
            boolean explicitYear = m.group(3) != null;
            if (explicitYear) c.set(Calendar.YEAR, Integer.parseInt(m.group(3)));
            c.set(Calendar.MONTH, month);
            c.set(Calendar.DAY_OF_MONTH, day);
            int flags = 0; boolean dateOnly = true;
            int[] hm = enClock(m, 3);
            if (hm != null) dateOnly = false;
            else { hm = new int[]{9, 0}; flags |= FLAG_INFERRED; }
            long at = atClock(c, hm[0], hm[1]);
            if (at <= now) {
                long eve = dateOnly ? sameDayEvening(c, now, zone) : -1;
                if (eve > 0) at = eve;
                else if (explicitYear) flags |= FLAG_PAST;
                else { c.add(Calendar.YEAR, 1); at = atClock(c, hm[0], hm[1]); flags |= FLAG_ROLLED; }
            }
            Cand cand = new Cand(m.start(), m.end(), at, "absolute", flags, 6);
            cand.dateOnly = dateOnly;
            out.add(cand);
        }
        // Relative day / tonight / weekend, optional period or clock
        m = Pattern.compile("\\b(day after tomorrow|tomorrow|today|tonight|this weekend|next weekend|weekend)(?:\\s+" + PERIOD_EN + ")?(?:\\s+at\\s+" + CLOCK_EN + "|\\s+" + CLOCK_EN + ")?").matcher(low);
        while (m.find()) {
            String d = m.group(1);
            Calendar c = calAt(now, zone);
            boolean weekend = d.contains("weekend");
            int add;
            if (weekend) {
                int today = c.get(Calendar.DAY_OF_WEEK);
                add = (Calendar.SATURDAY - today + 7) % 7;
                if (d.startsWith("next")) add += 7;
            } else {
                add = d.equals("day after tomorrow") ? 2 : d.equals("tomorrow") ? 1 : 0;
            }
            c.add(Calendar.DAY_OF_YEAR, add);
            int flags = 0; boolean dateOnly = true;
            int[] hm = enClock(m, 2);
            if (hm == null) hm = enClock(m, 5);
            String period = m.group(2);
            if (hm != null) dateOnly = false;
            else {
                if (period == null && d.equals("tonight")) period = "evening";
                hm = new int[]{period != null ? periodHour(period) : 9, 0};
                flags |= FLAG_INFERRED;
            }
            long at = atClock(c, hm[0], hm[1]);
            if (at <= now) {
                long eve = dateOnly ? sameDayEvening(c, now, zone) : -1;
                if (eve > 0) at = eve;
                else if (weekend && !d.startsWith("next")) { at += 7 * 86400000L; flags |= FLAG_ROLLED; }
                else if (add == 0) { at += 86400000L; flags |= FLAG_ROLLED; }
            }
            Cand cand = new Cand(m.start(), m.end(), at, weekend ? "period" : "relative", flags, 6);
            cand.dateOnly = dateOnly;
            out.add(cand);
        }
        // Weekday, optional clock: next Monday / Friday at 3pm / on Friday
        m = Pattern.compile("\\b(next\\s+|this\\s+)?(sunday|monday|tuesday|wednesday|thursday|friday|saturday)(?:\\s+at\\s+" + CLOCK_EN + "|\\s+" + CLOCK_EN + ")?").matcher(low);
        while (m.find()) {
            int target = 1;
            for (int i = 0; i < 7; i++) if (DAYS[i].equals(m.group(2))) target = i + 1;
            Calendar c = calAt(now, zone);
            int today = c.get(Calendar.DAY_OF_WEEK);
            String pre = m.group(1) == null ? "" : m.group(1).trim();
            int diff;
            if (pre.equals("next")) {
                int toMon = (Calendar.MONDAY - today + 7) % 7; if (toMon == 0) toMon = 7;
                diff = toMon + (target - Calendar.MONDAY + 7) % 7;
            } else if (pre.equals("this")) {
                int toMon = (today - Calendar.MONDAY + 7) % 7;
                diff = (target - Calendar.MONDAY + 7) % 7 - toMon;
            } else {
                diff = (target - today + 7) % 7;
            }
            c.add(Calendar.DAY_OF_YEAR, diff);
            int flags = 0; boolean dateOnly = true;
            int[] hm = enClock(m, 2);
            if (hm == null) hm = enClock(m, 5);
            if (hm != null) dateOnly = false;
            else { hm = new int[]{9, 0}; flags |= FLAG_INFERRED; }
            long at = atClock(c, hm[0], hm[1]);
            if (at <= now) {
                long eve = dateOnly ? sameDayEvening(c, now, zone) : -1;
                if (eve > 0) at = eve;
                else if (pre.isEmpty()) { at += 7 * 86400000L; flags |= FLAG_ROLLED; }
                else flags |= FLAG_PAST;
            }
            Cand cand = new Cand(m.start(), m.end(), at, "weekday", flags, 6);
            cand.dateOnly = dateOnly;
            out.add(cand);
        }
        // Bare clock: 3pm / at 15:30 / at 8
        m = Pattern.compile("\\b" + CLOCK_EN).matcher(low);
        while (m.find()) {
            int[] hm = enClock(m, 0);
            if (hm == null) continue;
            Calendar c = calAt(now, zone);
            long at = atClock(c, hm[0], hm[1]);
            int flags = 0;
            if (at <= now) { at += 86400000L; flags |= FLAG_ROLLED; }
            out.add(new Cand(m.start(), m.end(), at, "clock", flags, 4));
        }
        m = Pattern.compile("\\bat\\s+(\\d{1,2})(?::(\\d{2}))?\\b").matcher(low);
        while (m.find()) {
            int h = Integer.parseInt(m.group(1));
            int min = m.group(2) != null ? Integer.parseInt(m.group(2)) : 0;
            if (h > 23 || min > 59) continue;
            Calendar c = calAt(now, zone);
            long at = atClock(c, h, min);
            int flags = 0;
            if (at <= now) { at += 86400000L; flags |= FLAG_ROLLED; }
            out.add(new Cand(m.start(), m.end(), at, "clock", flags, 4));
        }
    }

    private static int monthIndex(String t) {
        for (int i = 0; i < 12; i++)
            if (MONTHS[i].startsWith(t) || t.startsWith(MONTHS[i].substring(0, 3))) return i;
        return -1;
    }

    /** Human label for a mention kind, bilingual. */
    public static String kindLabel(String kind, boolean en) {
        if (kind == null) return "";
        switch (kind) {
            case "absolute": return en ? "date" : "日期";
            case "relative": return en ? "relative day" : "相对日期";
            case "weekday": return en ? "weekday" : "星期";
            case "clock": return en ? "time" : "时刻";
            case "duration": return en ? "in …" : "相对时长";
            case "period": return en ? "period" : "时段";
            default: return kind;
        }
    }
}
