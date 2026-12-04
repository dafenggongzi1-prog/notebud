import com.sophia.noteassistant.ArrangePolicy;
import com.sophia.noteassistant.Router;
import com.sophia.noteassistant.TimeBench;
import com.sophia.noteassistant.TimeExtract;
import java.util.List;
import java.util.TimeZone;

/** Time extraction + arrange decision tests, fixed Shanghai clock. */
public class TimeTest {
    static int pass = 0, fail = 0;
    static void ok(String name, boolean cond, String detail) {
        System.out.println((cond ? "PASS" : "FAIL") + " " + name + " " + detail);
        if (cond) pass++; else fail++;
    }
    public static void main(String[] a) {
        long now = TimeBench.baseNow(); // Fri 2026-12-04 10:00 Shanghai
        TimeZone tz = TimeBench.ZONE;

        // Bench set: every case exact
        for (TimeBench.Case c : TimeBench.cases())
            ok("bench[" + c.text + "]", TimeBench.correct(c, now),
               "actual=" + TimeBench.actual(c, now));

        // Original fragment + flags
        TimeExtract.Mention m1 = TimeExtract.first("明天下午去医院", now, tz);
        ok("period-inferred", m1 != null && m1.inferred() && m1.text.equals("明天下午"),
           m1 == null ? "null" : m1.text + " flags=" + m1.flags);
        TimeExtract.Mention m2 = TimeExtract.first("明天之前把报告写完", now, tz);
        ok("deadline-fragment", m2 != null && m2.deadline() && m2.text.equals("明天之前"),
           m2 == null ? "null" : m2.text);
        TimeExtract.Mention m3 = TimeExtract.first("凌晨2点叫我", now, tz);
        ok("past-clock-rolled", m3 != null && m3.rolled()
           && TimeBench.fmt(m3.at).equals("2026-12-05 02:00"),
           m3 == null ? "null" : TimeBench.fmt(m3.at));
        TimeExtract.Mention m4 = TimeExtract.first("2020年1月3日交房租", now, tz);
        ok("explicit-past-kept", m4 != null && m4.past(), m4 == null ? "null" : "flags=" + m4.flags);
        ok("no-time-none", TimeExtract.extract("那个事情处理一下", now, tz).isEmpty(), "");
        ok("lunar-unsupported", TimeExtract.extract("农历八月十五提醒我", now, tz).isEmpty()
           || TimeExtract.first("农历八月十五提醒我", now, tz) == null, "no fabricated lunar date");

        // Compound: two times keep their own segments via Router split
        List<Router.Result> comp = Router.classifyAll("明天之前写完报告，周五提醒我交", "zh", now);
        ok("compound-two-times", comp.size() == 2
           && comp.get(0).type.equals("task") && comp.get(0).timeText.equals("明天之前")
           && comp.get(1).type.equals("reminder") && comp.get(1).dueAt > now,
           "n=" + comp.size() + (comp.size() > 1
               ? " " + comp.get(0).type + "/" + comp.get(0).timeText
                 + " " + comp.get(1).type + "/" + comp.get(1).timeText : ""));
        List<Router.Result> comp2 = Router.classifyAll("研究一下丹麦签证，周五提醒我看结果", "zh", now);
        ok("compound-research-reminder", comp2.size() == 2
           && comp2.get(0).type.equals("research")
           && comp2.get(1).type.equals("reminder") && comp2.get(1).dueAt > now,
           "n=" + comp2.size());
        List<Router.Result> comp3 = Router.classifyAll(
            "Draft the budget and remind me tomorrow to send it", "en", now);
        ok("compound-en-and-remind", comp3.size() == 2
           && comp3.get(1).type.equals("reminder") && comp3.get(1).dueAt > now,
           "n=" + comp3.size() + (comp3.size() > 1 ? " " + comp3.get(0).type + "+" + comp3.get(1).type : ""));

        // Reminder without time -> low confidence (confirm), never silent
        Router.Result noTime = Router.classify("提醒我交报告", "zh", now);
        ok("reminder-no-time-confirm", noTime.type.equals("reminder")
           && noTime.dueAt == 0 && noTime.confidence < 0.5,
           "conf=" + noTime.confidence + " reason=" + noTime.reason);

        // Arrange decision matrix
        long future = now + 3600000L;
        ArrangePolicy.Decision d1 = ArrangePolicy.decide("reminder", future, now, false, true, true);
        ok("arrange-reminder-alarm", d1.scheduleAlarm && !d1.writeCalendar, d1.reason);
        ArrangePolicy.Decision d2 = ArrangePolicy.decide("reminder", 0, now, false, true, true);
        ok("arrange-reminder-notime-confirm", d2.confirmNoTime && !d2.scheduleAlarm, d2.reason);
        ArrangePolicy.Decision d3 = ArrangePolicy.decide("task", future, now, false, true, true);
        ok("arrange-task-calendar", d3.writeCalendar && !d3.scheduleAlarm, d3.reason);
        ArrangePolicy.Decision d4 = ArrangePolicy.decide("task", future, now, false, true, false);
        ok("arrange-task-permission-degraded", d4.calendarDegraded && !d4.writeCalendar, d4.reason);
        ArrangePolicy.Decision d5 = ArrangePolicy.decide("task", future, now, false, false, true);
        ok("arrange-task-sync-off-degraded", d5.calendarDegraded && !d5.writeCalendar, d5.reason);
        ArrangePolicy.Decision d6 = ArrangePolicy.decide("task", 0, now, false, true, true);
        ok("arrange-task-notime-none", !d6.writeCalendar && !d6.scheduleAlarm && d6.deleteCalendar, d6.reason);
        ArrangePolicy.Decision d7 = ArrangePolicy.decide("reminder", future, now, true, true, true);
        ok("arrange-done-cancel", d7.cancelAlarm && d7.deleteCalendar && !d7.scheduleAlarm, d7.reason);
        ArrangePolicy.Decision d8 = ArrangePolicy.decide("note", future, now, false, true, true);
        ok("arrange-note-none", !d8.scheduleAlarm && !d8.writeCalendar, d8.reason);
        ArrangePolicy.Decision d9 = ArrangePolicy.decide("reminder", now - 1000, now, false, true, true);
        ok("arrange-reminder-past-confirm", d9.confirmNoTime && !d9.scheduleAlarm, d9.reason);

        // Jev has_time cross-check
        ok("xcheck-jeonly", ArrangePolicy.crossCheck(0.9, false) == ArrangePolicy.TimeCheck.JEV_ONLY, "");
        ok("xcheck-localonly", ArrangePolicy.crossCheck(0.1, true) == ArrangePolicy.TimeCheck.LOCAL_ONLY, "");
        ok("xcheck-agree", ArrangePolicy.crossCheck(0.9, true) == ArrangePolicy.TimeCheck.AGREE_TIME, "");
        ok("xcheck-nojev", ArrangePolicy.crossCheck(-1, true) == ArrangePolicy.TimeCheck.NO_JEV, "");

        System.out.println(pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
