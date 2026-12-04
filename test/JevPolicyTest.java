import com.sophia.noteassistant.Bench;
import com.sophia.noteassistant.JevPolicy;
import com.sophia.noteassistant.Router;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * JVM unit tests for Jev endpoint/model defaults and the compound /
 * low-confidence / cancel decision policy (pure logic, no network).
 * Cases mirror the 2026-12-04 measured bench misses.
 */
public class JevPolicyTest {
    static int pass = 0, fail = 0;

    static void ok(String name, boolean cond, String detail) {
        System.out.println((cond ? "PASS" : "FAIL") + " " + name + " " + detail);
        if (cond) pass++; else fail++;
    }

    static JevPolicy.Outcome decide(String type, double conf, double neg,
                                    double comp, List<String> split) {
        return JevPolicy.decide(type, conf, neg, comp, split);
    }

    public static void main(String[] a) {
        // ---- endpoint selection: default jevmodel, typesafe selectable,
        //      arbitrary URLs never accepted (key must not leak) ----
        ok("endpoint-default-null", JevPolicy.endpointUrl(null)
                .equals("https://jevmodel.org/v1/systemone"), JevPolicy.endpointUrl(null));
        ok("endpoint-default-empty", JevPolicy.endpointId("").equals("jevmodel"), "");
        ok("endpoint-jevmodel-id", JevPolicy.endpointUrl("jevmodel")
                .equals("https://jevmodel.org/v1/systemone"), "");
        ok("endpoint-jevmodel-url", JevPolicy.endpointId("https://jevmodel.org/v1/systemone")
                .equals("jevmodel"), "");
        ok("endpoint-typesafe-id", JevPolicy.endpointUrl("typesafe")
                .equals("https://api.typesafe.ai/v1/systemone"), "");
        ok("endpoint-typesafe-url", JevPolicy.endpointId("https://api.typesafe.ai/v1/systemone")
                .equals("typesafe"), "");
        ok("endpoint-unknown-falls-back", JevPolicy.endpointUrl("https://evil.example/v1/systemone")
                .equals("https://jevmodel.org/v1/systemone"), "");
        ok("endpoint-garbage-falls-back", JevPolicy.endpointId("whatever").equals("jevmodel"), "");

        // ---- model default / migration ----
        ok("model-default", JevPolicy.normalizeModel("", "jevmodel").equals("jev-latest"), "");
        ok("model-default-null", JevPolicy.normalizeModel(null, null).equals("jev-latest"), "");
        ok("model-pinned-migrates-on-jevmodel",
                JevPolicy.normalizeModel("jev-1.14.0", "jevmodel").equals("jev-latest"), "");
        ok("model-pinned-kept-on-typesafe",
                JevPolicy.normalizeModel("jev-1.14.0", "typesafe").equals("jev-1.14.0"), "");
        ok("model-custom-kept",
                JevPolicy.normalizeModel("jev-1.13.0", "jevmodel").equals("jev-1.13.0"), "");
        ok("model-latest-kept",
                JevPolicy.normalizeModel("jev-latest", "typesafe").equals("jev-latest"), "");

        List<String> split2 = Arrays.asList("research", "reminder");
        List<String> split1 = Collections.singletonList("reminder");

        // ---- cancel (negation) outranks compound and low confidence ----
        JevPolicy.Outcome c1 = decide("reminder", 0.4, 0.9, 0.9, split2);
        ok("cancel-priority", c1.kind == JevPolicy.Kind.CANCEL && c1.label.equals("cancel"),
                c1.kind + "/" + c1.label);
        ok("cancel-at-threshold", decide("note", 0.9, 0.7, 0, split1).kind
                == JevPolicy.Kind.CANCEL, "");
        ok("negation-below-threshold-not-cancel",
                decide("reminder", 0.9, 0.69, 0, split1).kind == JevPolicy.Kind.SINGLE, "");

        // ---- compound split ----
        JevPolicy.Outcome k1 = decide("research", 0.9, 0, 0.85, split2);
        ok("compound-split", k1.kind == JevPolicy.Kind.COMPOUND
                && k1.label.equals("research+reminder"), k1.kind + "/" + k1.label);
        ok("compound-at-threshold", decide("task", 0.9, 0, 0.7, split2).kind
                == JevPolicy.Kind.COMPOUND, "");
        ok("compound-below-threshold-single",
                decide("research", 0.9, 0, 0.69, split2).kind == JevPolicy.Kind.SINGLE, "");
        // compound flagged but local cannot split -> Jev single type
        JevPolicy.Outcome k2 = decide("reminder", 0.92, 0, 0.9, split1);
        ok("compound-unsplittable-single", k2.kind == JevPolicy.Kind.SINGLE
                && k2.label.equals("reminder"), k2.kind + "/" + k2.label);
        ok("compound-null-split-single",
                decide("task", 0.9, 0, 0.9, null).kind == JevPolicy.Kind.SINGLE, "");
        // compound split wins even if Jev single-type confidence is low
        ok("compound-split-low-conf",
                decide("research", 0.55, 0, 0.85, split2).kind == JevPolicy.Kind.COMPOUND, "");

        // ---- low-confidence confirm (measured vague misses 58% / 63%) ----
        ok("vague-zh-58-confirm", decide("task", 0.58, 0, 0, split1).kind
                == JevPolicy.Kind.CONFIRM, "");
        ok("vague-en-63-confirm", decide("task", 0.63, 0, 0, split1).kind
                == JevPolicy.Kind.CONFIRM, "");
        // Buy milk at 57% -> confirm by design (ask, don't mis-file)
        ok("buy-milk-57-confirm", decide("task", 0.57, 0, 0, split1).label.equals("confirm"), "");
        ok("conf-0649-confirm", decide("task", 0.649, 0, 0, split1).kind
                == JevPolicy.Kind.CONFIRM, "");
        ok("conf-065-single", decide("task", 0.65, 0, 0, split1).kind
                == JevPolicy.Kind.SINGLE, "");
        ok("type-confirm-high-conf", decide("confirm", 0.95, 0, 0, split1).kind
                == JevPolicy.Kind.CONFIRM, "");
        ok("single-task", decide("task", 0.9, 0, 0, split1).label.equals("task"), "");
        ok("single-reminder", decide("reminder", 0.92, 0, 0, split1).label.equals("reminder"), "");

        // ---- bench Jev route applies the same policy end to end ----
        Bench.Case compoundCase = null, vagueCase = null, cancelCase = null;
        for (Bench.Case c : Bench.cases()) {
            if (c.text.startsWith("研究一下丹麦签证")) compoundCase = c;
            if (c.text.equals("那个事情处理一下")) vagueCase = c;
            if (c.text.equals("不用提醒我喝水了")) cancelCase = c;
        }
        Bench.Prediction bp = Bench.jevPredict(compoundCase, "research", 0.9, 0, 0.85, 1600);
        ok("bench-jev-compound-label", bp.label.equals("research+reminder")
                && Bench.correct(compoundCase.expect, bp.label), bp.label);
        Bench.Prediction bv = Bench.jevPredict(vagueCase, "task", 0.58, 0, 0, 1600);
        ok("bench-jev-vague-confirm", bv.label.equals("confirm")
                && Bench.correct(vagueCase.expect, bv.label), bv.label);
        Bench.Prediction bc = Bench.jevPredict(cancelCase, "reminder", 0.4, 0.95, 0, 1600);
        ok("bench-jev-cancel-label", bc.label.equals("cancel")
                && Bench.correct(cancelCase.expect, bc.label), bc.label);
        // sanity: local split really has >1 type for the compound case used above
        ok("bench-compound-local-splits",
                Router.classifyAll(compoundCase.text, compoundCase.lang).size() > 1, "");

        System.out.println("JevPolicyTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
