package com.sophia.noteassistant;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** DeepSeek OpenAI-compatible chat completions. Key passed in, never logged. */
public class DeepSeek {
    private final String base, model, key;
    public DeepSeek(String base, String model, String key) {
        this.base = base.replaceAll("/+$", ""); this.model = model; this.key = key;
    }
    public boolean hasKey() { return key != null && !key.trim().isEmpty(); }

    public String chat(String system, String user) throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", model);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", system));
        msgs.put(new JSONObject().put("role", "user").put("content", user));
        body.put("messages", msgs);
        body.put("temperature", 0.2);
        HttpURLConnection conn = (HttpURLConnection) new URL(base + "/chat/completions").openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000); conn.setReadTimeout(60000);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + key.trim());
        conn.setDoOutput(true);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        BufferedReader br = new BufferedReader(new InputStreamReader(
                code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream(), StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(); String line;
        while ((line = br.readLine()) != null) sb.append(line);
        if (code < 200 || code >= 300) throw new Exception("API HTTP " + code);
        JSONObject resp = new JSONObject(sb.toString());
        return resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
    }

    /** Classify + extract. Returns Router.Result or null on failure. */
    public Router.Result classify(String text) { return classify(text, Router.isEnglish(text) ? "en" : "zh"); }
    public Router.Result classify(String text, String lang) {
        try {
            String now = new SimpleDateFormat("yyyy-MM-dd HH:mm EEEE", Locale.CHINA).format(new Date());
            String sys = "en".equals(lang)
                ? "You are an intent router for a personal assistant. Current time " + now + ". Classify the input, output JSON only: "
                + "{\"type\":\"note|task|reminder|research|query\",\"title\":\"short title\",\"body\":\"organized points\",\"tags\":\"space separated\",\"due\":\"yyyy-MM-dd HH:mm or empty\",\"confidence\":0to1}"
                + " Rules: note=idea/fact; task=to do; reminder=remind at time; research=investigate; query=ask own notes."
                : "你是个人助理的意图路由器。当前时间 " + now + "。把用户一句话分类，只输出JSON，不要解释："
                + "{\"type\":\"note|task|reminder|research|query\",\"title\":\"简短标题\",\"body\":\"整理后的要点\",\"tags\":\"空格分隔标签\",\"due\":\"yyyy-MM-dd HH:mm 或空\",\"confidence\":0到1}"
                + "规则：记想法/信息=note；要做的事=task；到点提醒=reminder；要深入研究调研=research；问自己记过什么/查知识=query。";
            String out = chat(sys, text);
            int a = out.indexOf('{'), b = out.lastIndexOf('}');
            if (a < 0 || b <= a) return null;
            JSONObject j = new JSONObject(out.substring(a, b + 1));
            Router.Result r = new Router.Result();
            r.type = j.optString("type", "note");
            if (!r.type.matches("note|task|reminder|research|query")) r.type = "note";
            r.title = j.optString("title", "en".equals(lang) ? Router.makeTitleEn(text) : Router.makeTitle(text));
            r.body = j.optString("body", text);
            if (r.body.isEmpty()) r.body = text;
            r.tags = j.optString("tags", "");
            r.confidence = j.optDouble("confidence", 0.8);
            String due = j.optString("due", "");
            if (!due.isEmpty()) {
                try { r.dueAt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).parse(due).getTime(); }
                catch (Exception ignored) {}
            }
            if (r.dueAt == 0) r.dueAt = "en".equals(lang) ? Router.parseTimeEn(text, System.currentTimeMillis()) : Router.parseTime(text, System.currentTimeMillis());
            return r;
        } catch (Exception e) { return null; }
    }
}
