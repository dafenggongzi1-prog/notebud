package com.sophia.noteassistant;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Time-recognition benchmark (pure logic, unit tested). Fixed baseline
 * clock: Friday 2026-12-04 10:00 Asia/Shanghai, injected into the
 * extractor so results are reproducible on any device/timezone.
 * Each case expects a list of "yyyy-MM-dd HH:mm" instants (empty = no
 * time should be recognized, never fabricated).
 */
public class TimeBench {
    public static final TimeZone ZONE = TimeZone.getTimeZone("Asia/Shanghai");

    public static long baseNow() {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
            f.setTimeZone(ZONE);
            return f.parse("2026-12-04 10:00").getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    public static class Case {
        public final String lang, category, text;
        public final String[] expect;
        public Case(String lang, String category, String text, String... expect) {
            this.lang = lang; this.category = category; this.text = text; this.expect = expect;
        }
    }

    public static List<Case> cases() {
        List<Case> c = new ArrayList<>();
        // ---- Chinese (14) ----
        c.add(new Case("zh", "absolute", "12月5日下午3点开会", "2026-12-05 15:00"));
        c.add(new Case("zh", "absolute", "2027年1月3日交房租", "2027-01-03 09:00"));
        c.add(new Case("zh", "relative", "明天下午3点提醒我给张总打电话", "2026-12-05 15:00"));
        c.add(new Case("zh", "relative", "大后天上午9点交表", "2026-12-07 09:00"));
        c.add(new Case("zh", "weekday", "下周一提醒我开会", "2026-12-07 09:00"));
        c.add(new Case("zh", "weekday", "下下周三交预算表", "2026-12-16 09:00"));
        c.add(new Case("zh", "clock", "晚上8点半提醒我给妈妈打电话", "2026-12-04 20:30"));
        c.add(new Case("zh", "clock", "凌晨2点叫我看比赛", "2026-12-05 02:00"));
        c.add(new Case("zh", "clock", "中午12点提醒我吃饭", "2026-12-04 12:00"));
        c.add(new Case("zh", "duration", "2小时后提醒我喝水", "2026-12-04 12:00"));
        c.add(new Case("zh", "duration", "三天后交报告", "2026-12-07 10:00"));
        c.add(new Case("zh", "deadline", "明天之前把报告写完", "2026-12-05 23:59"));
        c.add(new Case("zh", "period", "明天下午去医院复查", "2026-12-05 15:00"));
        c.add(new Case("zh", "compound", "明天之前写完报告，周五提醒我交",
                "2026-12-05 23:59", "2026-12-04 20:00"));
        // ---- English (14) ----
        c.add(new Case("en", "absolute", "Meeting on Dec 5 at 3pm", "2026-12-05 15:00"));
        c.add(new Case("en", "relative", "Remind me tomorrow at 3pm to call", "2026-12-05 15:00"));
        c.add(new Case("en", "relative", "Day after tomorrow at 9am submit", "2026-12-06 09:00"));
        c.add(new Case("en", "weekday", "Remind me next Monday about the meeting", "2026-12-07 09:00"));
        c.add(new Case("en", "weekday", "Prepare slides for Monday's meeting", "2026-12-07 09:00"));
        c.add(new Case("en", "clock", "Remind me at 8pm to call mom", "2026-12-04 20:00"));
        c.add(new Case("en", "clock", "Alarm at 15:30 please", "2026-12-04 15:30"));
        c.add(new Case("en", "duration", "Remind me in 2 hours to drink water", "2026-12-04 12:00"));
        c.add(new Case("en", "duration", "Submit in 3 days", "2026-12-07 10:00"));
        c.add(new Case("en", "deadline", "Finish the report by Friday", "2026-12-04 23:59"));
        c.add(new Case("en", "deadline", "Submit before 3pm", "2026-12-04 15:00"));
        c.add(new Case("en", "period", "Call the doctor tomorrow afternoon", "2026-12-05 15:00"));
        c.add(new Case("en", "period", "Trip this weekend", "2026-12-05 09:00"));
        c.add(new Case("en", "none", "Handle that thing"));
        return c;
    }

    public static String fmt(long at) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        f.setTimeZone(ZONE);
        return f.format(new Date(at));
    }

    public static List<String> actual(Case c, long now) {
        List<String> out = new ArrayList<>();
        for (TimeExtract.Mention m : TimeExtract.extract(c.text, now, ZONE))
            out.add(fmt(m.at));
        return out;
    }

    public static boolean correct(Case c, long now) {
        List<String> a = actual(c, now);
        if (a.size() != c.expect.length) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).equals(c.expect[i])) return false;
        return true;
    }

    /** Plain-text report for the in-app bench card. */
    public static String report(boolean en) {
        long now = baseNow();
        List<Case> cases = cases();
        int right = 0;
        StringBuilder sb = new StringBuilder();
        for (Case c : cases) {
            boolean ok = correct(c, now);
            if (ok) right++;
            List<String> a = actual(c, now);
            sb.append("\n").append(ok ? "✓ " : "✗ ")
              .append("[").append(c.lang).append("/").append(c.category).append("] ")
              .append(c.text)
              .append(en ? "\n  expect " : "\n  期望 ")
              .append(c.expect.length == 0 ? (en ? "(none)" : "（无时间）")
                      : String.join(", ", c.expect))
              .append(en ? "\n  actual " : "\n  实际 ")
              .append(a.isEmpty() ? (en ? "(none)" : "（未识别）") : String.join(", ", a));
        }
        String head = (en ? "Time recognition benchmark" : "时间识别专项测试")
                + " (" + cases.size() + (en ? " cases, baseline Fri 2026-12-04 10:00 Shanghai)"
                        : " 题，基准 2026-12-04 周五 10:00 上海）")
                + "\n" + (en ? "Local extractor: " : "本地抽取：")
                + right + "/" + cases.size()
                + " = " + Math.round(100.0 * right / cases.size()) + "%";
        return head + sb.toString();
    }
}
