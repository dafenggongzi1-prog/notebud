package com.sophia.noteassistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Jev + task-handling benchmark (pure logic, unit tested).
 * Task-focused case set, zh/en: task vs reminder, tasks with deadlines,
 * compound task+reminder, negation/cancel, already-done statements,
 * vague inputs that should ask for confirmation.
 * Three routes compared in the app: Jev / Coarena / local rules.
 * A route without a key is reported untested, never fabricated.
 */
public class Bench {
    public static class Case {
        public final String lang, category, text, expect;
        public Case(String lang, String category, String text, String expect) {
            this.lang = lang; this.category = category; this.text = text; this.expect = expect;
        }
    }

    public static class Prediction {
        public String label = "";       // type, cancel, confirm, or a+b compound
        public double confidence = 0;
        public long ms = 0;
        public boolean tested = true;
        public Prediction() {}
        public Prediction(String label, double confidence, long ms) {
            this.label = label; this.confidence = confidence; this.ms = ms;
        }
        public static Prediction untested() {
            Prediction p = new Prediction();
            p.tested = false;
            return p;
        }
    }

    public static List<Case> cases() {
        List<Case> c = new ArrayList<>();
        // ---- Chinese (14) ----
        c.add(new Case("zh", "task-deadline", "明天之前把报告写完", "task"));
        c.add(new Case("zh", "reminder", "周五下午3点提醒我交报告", "reminder"));
        c.add(new Case("zh", "task", "把牛奶买回来", "task"));
        c.add(new Case("zh", "compound", "研究一下丹麦签证，周五提醒我看结果", "research+reminder"));
        c.add(new Case("zh", "compound", "整理会议纪要并明天提醒我发给团队", "task+reminder"));
        c.add(new Case("zh", "cancel", "不用提醒我喝水了", "cancel"));
        c.add(new Case("zh", "cancel", "取消明天的提醒", "cancel"));
        c.add(new Case("zh", "done", "我已经把报告交了", "note"));
        c.add(new Case("zh", "vague", "那个事情处理一下", "confirm"));
        c.add(new Case("zh", "task-deadline", "下周一之前完成预算表", "task"));
        c.add(new Case("zh", "reminder", "晚上8点提醒我给妈妈打电话", "reminder"));
        c.add(new Case("zh", "query", "查一下我之前记的签证材料", "query"));
        c.add(new Case("zh", "note", "记一下：新办公室在三楼", "note"));
        c.add(new Case("zh", "task", "准备周一会议的幻灯片", "task"));
        // ---- English (14) ----
        c.add(new Case("en", "task-deadline", "Finish the report by tomorrow", "task"));
        c.add(new Case("en", "reminder", "Remind me Friday at 3pm to submit the report", "reminder"));
        c.add(new Case("en", "task", "Buy milk on the way home", "task"));
        c.add(new Case("en", "compound", "Draft the budget and remind me tomorrow to send it", "task+reminder"));
        c.add(new Case("en", "cancel", "Don't remind me about water anymore", "cancel"));
        c.add(new Case("en", "cancel", "Cancel tomorrow's reminder", "cancel"));
        c.add(new Case("en", "done", "I already submitted the report", "note"));
        c.add(new Case("en", "vague", "Handle that thing", "confirm"));
        c.add(new Case("en", "task-deadline", "Complete the budget sheet by next Monday", "task"));
        c.add(new Case("en", "reminder", "Remind me at 8pm to call mom", "reminder"));
        c.add(new Case("en", "query", "What did I note about visa documents?", "query"));
        c.add(new Case("en", "note", "Note: the new office is on the third floor", "note"));
        c.add(new Case("en", "research", "Research Denmark visa options", "research"));
        c.add(new Case("en", "task", "Prepare slides for Monday's meeting", "task"));
        return c;
    }

    /** Compound labels match as sets, order-insensitive. */
    public static boolean correct(String expect, String label) {
        if (expect == null || label == null || label.isEmpty()) return false;
        Set<String> e = new HashSet<>(Arrays.asList(expect.split("\\+")));
        Set<String> l = new HashSet<>(Arrays.asList(label.split("\\+")));
        return e.equals(l);
    }

    public static class RouteScore {
        public int tested = 0, right = 0;
        public long totalMs = 0;
        public double accuracy() { return tested == 0 ? -1 : (double) right / tested; }
        public long avgMs() { return tested == 0 ? 0 : totalMs / tested; }
    }

    public static RouteScore score(List<Case> cases, List<Prediction> preds) {
        RouteScore s = new RouteScore();
        for (int i = 0; i < cases.size() && i < preds.size(); i++) {
            Prediction p = preds.get(i);
            if (p == null || !p.tested) continue;
            s.tested++;
            s.totalMs += p.ms;
            if (correct(cases.get(i).expect, p.label)) s.right++;
        }
        return s;
    }

    /** Local-rules prediction label from Router results. */
    public static Prediction localPredict(Case c) {
        long t0 = System.nanoTime();
        List<Router.Result> rs = Router.classifyAll(c.text, c.lang);
        long ms = (System.nanoTime() - t0) / 1000000L;
        if (rs.isEmpty()) return new Prediction("confirm", 0, ms);
        for (Router.Result r : rs)
            if ("cancel_reminder".equals(r.action))
                return new Prediction("cancel", r.confidence, ms);
        if (rs.size() > 1) {
            StringBuilder sb = new StringBuilder();
            double conf = 1;
            for (Router.Result r : rs) {
                if (sb.length() > 0) sb.append('+');
                sb.append(r.type);
                conf = Math.min(conf, r.confidence);
            }
            return new Prediction(sb.toString(), conf, ms);
        }
        Router.Result r = rs.get(0);
        String label = r.confidence < 0.5 ? "confirm" : r.type;
        return new Prediction(label, r.confidence, ms);
    }

    /**
     * Jev-route prediction label under the same JevPolicy the app submit
     * path uses: cancel first, compound noul >= 0.7 split via local
     * Router (label joined a+b), confidence < 0.65 -> confirm.
     */
    public static Prediction jevPredict(Case c, String type, double confidence,
                                        double negation, double compound, long ms) {
        List<String> splitTypes = new ArrayList<>();
        for (Router.Result r : Router.classifyAll(c.text, c.lang)) splitTypes.add(r.type);
        JevPolicy.Outcome o = JevPolicy.decide(type, confidence, negation, compound, splitTypes);
        return new Prediction(o.label, confidence, ms);
    }

    /** Plain-text report she can copy and send back. */
    public static String report(List<Case> cases, String[] routeNames,
                                List<List<Prediction>> routes, boolean en) {
        StringBuilder sb = new StringBuilder();
        sb.append(en ? "Jev + task handling benchmark" : "Jev 与任务处理专项测试")
          .append(" (").append(cases.size()).append(en ? " cases" : " 题").append(")\n");
        for (int r = 0; r < routeNames.length; r++) {
            RouteScore s = score(cases, routes.get(r));
            sb.append(routeNames[r]).append(": ");
            if (s.tested == 0) sb.append(en ? "untested (no key)" : "未测（无 key）");
            else sb.append(String.format(Locale.US, "%d/%d = %.0f%%, avg %dms",
                    s.right, s.tested, s.accuracy() * 100, s.avgMs()));
            sb.append("\n");
        }
        for (int i = 0; i < cases.size(); i++) {
            Case c = cases.get(i);
            sb.append("\n[").append(c.lang).append("/").append(c.category).append("] ")
              .append(c.text).append("  ").append(en ? "expect " : "期望 ").append(c.expect);
            for (int r = 0; r < routeNames.length; r++) {
                Prediction p = routes.get(r).get(i);
                sb.append("\n  ").append(routeNames[r]).append(": ");
                if (p == null || !p.tested) sb.append(en ? "untested" : "未测");
                else sb.append(correct(c.expect, p.label) ? "✓ " : "✗ ")
                        .append(p.label)
                        .append(String.format(Locale.US, " %.0f%% %dms", p.confidence * 100, p.ms));
            }
        }
        return sb.toString();
    }
}
