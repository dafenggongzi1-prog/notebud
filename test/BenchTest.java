import com.sophia.noteassistant.Bench;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** JVM unit tests for the Jev + task benchmark case set and scoring. */
public class BenchTest {
    static int pass = 0, fail = 0;

    static void ok(String name, boolean cond, String detail) {
        System.out.println((cond ? "PASS" : "FAIL") + " " + name + " " + detail);
        if (cond) pass++; else fail++;
    }

    public static void main(String[] a) {
        List<Bench.Case> cases = Bench.cases();
        long zh = cases.stream().filter(c -> c.lang.equals("zh")).count();
        long en = cases.stream().filter(c -> c.lang.equals("en")).count();
        ok("zh-at-least-10", zh >= 10, "" + zh);
        ok("en-at-least-10", en >= 10, "" + en);

        Set<String> cats = new HashSet<>();
        for (Bench.Case c : cases) cats.add(c.category);
        for (String need : new String[]{"task", "task-deadline", "reminder", "compound",
                "cancel", "done", "vague", "query", "note"})
            ok("category-" + need, cats.contains(need), "");

        // every expectation is a known label (or compound of known labels)
        boolean labelsOk = true;
        for (Bench.Case c : cases)
            for (String part : c.expect.split("\\+"))
                if (!part.matches("note|task|reminder|research|query|cancel|confirm")) labelsOk = false;
        ok("expect-labels-valid", labelsOk, "");

        // scoring: compound order-insensitive, strict otherwise
        ok("correct-single", Bench.correct("task", "task"), "");
        ok("correct-compound-order", Bench.correct("task+reminder", "reminder+task"), "");
        ok("wrong-partial-compound", !Bench.correct("task+reminder", "reminder"), "");
        ok("wrong-type", !Bench.correct("task", "reminder"), "");
        ok("wrong-empty", !Bench.correct("task", ""), "");

        // route score with an untested route excluded, not zeroed
        List<Bench.Prediction> preds = new ArrayList<>();
        for (Bench.Case c : cases) preds.add(new Bench.Prediction(c.expect, 0.9, 10));
        Bench.RouteScore perfect = Bench.score(cases, preds);
        ok("score-perfect", perfect.tested == cases.size() && perfect.accuracy() == 1.0
                && perfect.avgMs() == 10, "");
        List<Bench.Prediction> untested = new ArrayList<>();
        for (int i = 0; i < cases.size(); i++) untested.add(Bench.Prediction.untested());
        Bench.RouteScore none = Bench.score(cases, untested);
        ok("score-untested", none.tested == 0 && none.accuracy() == -1, "");

        // local route actually runs and gets the clear task/reminder split right
        List<Bench.Prediction> local = new ArrayList<>();
        for (Bench.Case c : cases) local.add(Bench.localPredict(c));
        Bench.RouteScore localScore = Bench.score(cases, local);
        ok("local-tested-all", localScore.tested == cases.size(), "");
        ok("local-better-than-half", localScore.accuracy() > 0.5,
                localScore.right + "/" + localScore.tested);
        for (int i = 0; i < cases.size(); i++) {
            Bench.Case c = cases.get(i);
            if (c.category.equals("reminder"))
                ok("local-reminder-" + c.lang + "-" + i,
                        Bench.correct(c.expect, local.get(i).label), local.get(i).label);
            if (c.category.equals("vague"))
                ok("local-vague-confirm-" + c.lang,
                        local.get(i).label.equals("confirm"), local.get(i).label);
        }

        // report contains routes, untested marking and per-case lines
        List<List<Bench.Prediction>> routes = new ArrayList<>();
        routes.add(untested); routes.add(untested); routes.add(local);
        String rep = Bench.report(cases, new String[]{"Jev", "Coarena", "本地规则"}, routes, false);
        ok("report-untested-marked", rep.contains("未测（无 key）"), "");
        ok("report-has-accuracy", rep.contains("本地规则:") && rep.contains("%"), "");
        ok("report-has-cases", rep.contains("明天之前把报告写完")
                && rep.contains("Finish the report by tomorrow"), "");

        System.out.println("BenchTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
