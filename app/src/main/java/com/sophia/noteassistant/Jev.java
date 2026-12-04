package com.sophia.noteassistant;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;

/** Jev typed-decision API (jevmodel.org by default, TypeSafe official
 *  selectable; see JevPolicy). Key passed in, never logged.
 *  One Choice (note/task/reminder/research/query/confirm) + parallel Noul
 *  (has_time / negation / compound). Response parsing is tolerant:
 *  unrecognized shapes return null so caller falls back to local rules. */
public class Jev {
    private final String endpoint, model, key;
    public Jev(String endpoint, String model, String key) {
        this.endpoint = JevPolicy.endpointUrl(endpoint);
        this.model = JevPolicy.normalizeModel(model, endpoint);
        this.key = key == null ? "" : key.trim();
    }
    public boolean hasKey() { return !key.isEmpty(); }

    public static class Decision {
        public String type = "";
        public double confidence = 0;
        public double hasTime = -1, negation = -1, compound = -1;
    }

    private JSONObject post(JSONObject body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10000); conn.setReadTimeout(20000);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + key);
        conn.setDoOutput(true);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        java.io.InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line; while ((line = br.readLine()) != null) sb.append(line);
        }
        if (code < 200 || code >= 300) throw new Exception("Jev HTTP " + code);
        return new JSONObject(sb.toString());
    }

    private JSONObject choiceQ(String lang) throws Exception {
        JSONObject crit = new JSONObject();
        if ("en".equals(lang)) {
            crit.put("note", "A note, idea or fact to remember");
            crit.put("task", "Something the user needs to do");
            crit.put("reminder", "Remind the user at a specific time");
            crit.put("research", "Research or investigate a topic in depth");
            crit.put("query", "Asking what they noted before / searching their own notes");
            crit.put("confirm", "Too vague or ambiguous to classify safely");
        } else {
            crit.put("note", "记一条笔记、想法或信息");
            crit.put("task", "一件需要去做的事/待办");
            crit.put("reminder", "到某个时间提醒用户");
            crit.put("research", "要深入研究或调研一个主题");
            crit.put("query", "问自己记过什么/查自己的笔记知识库");
            crit.put("confirm", "表达太模糊，无法安全归类");
        }
        JSONObject q = new JSONObject();
        q.put("type", "choice");
        q.put("instructions", "en".equals(lang)
                ? "Classify this personal-assistant input into exactly one type."
                : "把这句个人助理录入归为恰好一类。");
        q.put("criteria", crit);
        return q;
    }

    private JSONObject noulQ(String instruction) throws Exception {
        JSONObject crit = new JSONObject();
        crit.put("true", "yes"); crit.put("false", "no");
        JSONObject q = new JSONObject();
        q.put("type", "noul");
        q.put("instructions", instruction);
        q.put("criteria", crit);
        return q;
    }

    /** Returns Decision or null on any failure / unrecognized response. */
    public Decision classify(String text, String lang) {
        if (!hasKey()) return null;
        try {
            JSONObject questions = new JSONObject();
            questions.put("input_type", choiceQ(lang));
            questions.put("has_time", noulQ("Does the input mention a specific time or deadline?"));
            questions.put("negation", noulQ("Does the input cancel, negate or delete something instead of creating it?"));
            questions.put("compound", noulQ("Does the input contain two or more separate intents?"));
            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("state", text);
            body.put("questions", questions);
            JSONObject resp = post(body);
            Decision d = new Decision();
            JSONObject ans = findAnswers(resp);
            if (ans == null) return null;
            JSONObject t = ans.optJSONObject("input_type");
            if (t == null) return null;
            d.type = t.optString("choice", t.optString("answer", t.optString("value", "")));
            d.confidence = t.optDouble("confidence", -1);
            if (d.confidence < 0) {
                JSONObject probs = t.optJSONObject("probabilities");
                if (probs != null) d.confidence = probs.optDouble(d.type, 0.7);
                else d.confidence = 0.7;
            }
            d.hasTime = noulValue(ans.optJSONObject("has_time"));
            d.negation = noulValue(ans.optJSONObject("negation"));
            d.compound = noulValue(ans.optJSONObject("compound"));
            if (!d.type.matches("note|task|reminder|research|query|confirm")) return null;
            return d;
        } catch (Exception e) {
            return null;
        }
    }

    private double noulValue(JSONObject o) {
        if (o == null) return -1;
        if (o.has("noul")) return o.optDouble("noul", -1);
        if (o.has("probability")) return o.optDouble("probability", -1);
        JSONObject probs = o.optJSONObject("probabilities");
        if (probs != null && probs.has("true")) return probs.optDouble("true", -1);
        return -1;
    }

    /** Answers may live under answers/results/data or at top level. */
    private JSONObject findAnswers(JSONObject resp) {
        String[] keys = {"answers", "results", "data", "decisions"};
        for (String k : keys) {
            JSONObject o = resp.optJSONObject(k);
            if (o != null && o.has("input_type")) return o;
        }
        if (resp.has("input_type")) return resp;
        Iterator<String> it = resp.keys();
        while (it.hasNext()) {
            JSONObject o = resp.optJSONObject(it.next());
            if (o != null && o.has("input_type")) return o;
        }
        return null;
    }

    /** Cheap connectivity check with the user's own key. Returns status text, no key material. */
    public String test(String lang) {
        if (!hasKey()) return "en".equals(lang) ? "No Jev key saved" : "未填 Jev key";
        Decision d = classify("en".equals(lang) ? "Remind me tomorrow at 3pm to call" : "明天下午3点提醒我打电话", lang);
        if (d == null) return "en".equals(lang) ? "Jev call failed (check key/network)" : "Jev 调用失败（检查 key/网络）";
        return "Jev OK · " + d.type + " " + Math.round(d.confidence * 100) + "%";
    }
}
