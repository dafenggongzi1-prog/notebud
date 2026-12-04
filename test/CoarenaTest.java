import com.sophia.noteassistant.Coarena;
import com.sophia.noteassistant.Router;

/**
 * JVM unit tests for Coarena request building / response parsing.
 * No real key, no network: fabricated payloads only.
 */
public class CoarenaTest {
    static int pass = 0, fail = 0;

    static void ok(String name, boolean cond, String detail) {
        System.out.println((cond ? "PASS" : "FAIL") + " " + name + " " + detail);
        if (cond) pass++; else fail++;
    }

    public static void main(String[] a) {
        // 1. Request body: model + messages, quotes/newlines escaped.
        String req = Coarena.buildChatRequest("gpt-6-luna", "sys \"quoted\"", "line1\nline2 明天");
        ok("req-model", req.contains("\"model\":\"gpt-6-luna\""), req);
        ok("req-system-escaped", req.contains("sys \\\"quoted\\\""), "");
        ok("req-newline-escaped", req.contains("line1\\nline2"), "");
        ok("req-roles", req.contains("\"role\":\"system\"") && req.contains("\"role\":\"user\""), "");
        ok("req-no-key-material", !req.toLowerCase().contains("bearer") && !req.contains("api_key"), "");

        // 2. Default model / empty key handling (no key ever hardcoded).
        ok("default-model", new Coarena("", "").model().equals("gpt-6-luna"), "");
        ok("custom-model", new Coarena("deepseek-v4-1-flash-1017", "").model().equals("deepseek-v4-1-flash-1017"), "");
        ok("no-key", !new Coarena("gpt-6-luna", "").hasKey(), "");
        ok("base-url", Coarena.BASE.equals("https://coarena.ai/api/v1"), "");

        // 3. Parse chat content, incl. escaped quotes and unicode escapes.
        String resp = "{\"id\":\"x\",\"choices\":[{\"message\":{\"role\":\"assistant\","
                + "\"content\":\"{\\\"type\\\":\\\"reminder\\\"}\"},\"finish_reason\":\"stop\"}]}";
        ok("parse-content", "{\\\"type\\\":\\\"reminder\\\"}".replace("\\\"", "\"")
                .equals(Coarena.parseChatContent(resp)), String.valueOf(Coarena.parseChatContent(resp)));
        String respUni = "{\"choices\":[{\"message\":{\"content\":\"\\u63d0\\u9192\"}}]}";
        ok("parse-content-unicode", "提醒".equals(Coarena.parseChatContent(respUni)), "");
        ok("parse-content-missing", Coarena.parseChatContent("{\"error\":{\"message\":\"bad\"}}") == null, "");
        ok("parse-content-null", Coarena.parseChatContent(null) == null, "");

        // 4. Parse classifier JSON (zh reminder with due).
        long now = System.currentTimeMillis();
        String cls = "{\"type\":\"reminder\",\"title\":\"打电话\",\"body\":\"明天下午3点打电话\","
                + "\"tags\":\"电话\",\"due\":\"2026-12-05 15:00\",\"confidence\":0.92}";
        Router.Result r = Coarena.parseClassify(cls, "明天下午3点提醒我打电话", "zh", now);
        ok("classify-type", r != null && r.type.equals("reminder"), "");
        ok("classify-title", r != null && r.title.equals("打电话"), "");
        ok("classify-confidence", r != null && Math.abs(r.confidence - 0.92) < 1e-9, "");
        ok("classify-due", r != null && r.dueAt > 0, "");

        // 5. English note, missing fields fall back to local title/time parse.
        Router.Result r2 = Coarena.parseClassify(
                "{\"type\":\"note\",\"confidence\":0.7}", "Idea: build a treehouse", "en", now);
        ok("classify-en-note", r2 != null && r2.type.equals("note") && !r2.title.isEmpty()
                && r2.body.equals("Idea: build a treehouse"), "");

        // 6. Wrapped in prose / code fences still parses; garbage does not.
        Router.Result r3 = Coarena.parseClassify(
                "Here you go: {\"type\":\"task\",\"title\":\"Buy milk\",\"confidence\":1} done",
                "buy milk", "en", now);
        ok("classify-wrapped", r3 != null && r3.type.equals("task") && r3.confidence == 1.0, "");
        ok("classify-garbage-null", Coarena.parseClassify("no json here", "x", "zh", now) == null, "");
        ok("classify-bad-type-null",
                Coarena.parseClassify("{\"type\":\"banana\"}", "x", "zh", now) == null, "");
        ok("classify-null-null", Coarena.parseClassify(null, "x", "zh", now) == null, "");

        // 7. Confidence clamped.
        Router.Result r4 = Coarena.parseClassify(
                "{\"type\":\"research\",\"title\":\"t\",\"confidence\":7}", "research x", "en", now);
        ok("confidence-clamped", r4 != null && r4.confidence == 1.0, "");

        System.out.println("CoarenaTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
