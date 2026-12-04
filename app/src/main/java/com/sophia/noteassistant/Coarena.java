package com.sophia.noteassistant;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Coarena Model API (OpenAI-compatible). Base https://coarena.ai/api/v1,
 * models at /models (e.g. gpt-6-luna, deepseek-v4-1-flash-1017).
 * The key is supplied by the user in Settings and stored encrypted on
 * device; it is never hardcoded, logged, or shipped in the APK.
 * Request building / response parsing are pure static helpers so they
 * can be unit tested on the JVM without a real key or network.
 */
public class Coarena {
    public static final String BASE = "https://coarena.ai/api/v1";
    public static final String DEFAULT_MODEL = "gpt-6-luna";

    private final String model, key;
    public Coarena(String model, String key) {
        this.model = (model == null || model.trim().isEmpty()) ? DEFAULT_MODEL : model.trim();
        this.key = key == null ? "" : key.trim();
    }
    public boolean hasKey() { return !key.isEmpty(); }
    public String model() { return model; }

    // ---------- pure request/response helpers (unit tested) ----------

    static String escapeJson(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.toString();
    }

    /** OpenAI-compatible chat completions request body. */
    public static String buildChatRequest(String model, String system, String user) {
        return "{\"model\":\"" + escapeJson(model) + "\",\"temperature\":0.2,\"messages\":["
                + "{\"role\":\"system\",\"content\":\"" + escapeJson(system) + "\"},"
                + "{\"role\":\"user\",\"content\":\"" + escapeJson(user) + "\"}]}";
    }

    /** Parse a JSON string starting at the opening quote; returns null if malformed. */
    static String parseJsonString(String s, int quoteStart, int[] endOut) {
        if (quoteStart < 0 || quoteStart >= s.length() || s.charAt(quoteStart) != '"') return null;
        StringBuilder sb = new StringBuilder();
        for (int i = quoteStart + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') { if (endOut != null) endOut[0] = i + 1; return sb.toString(); }
            if (c == '\\' && i + 1 < s.length()) {
                char e = s.charAt(++i);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u':
                        if (i + 4 < s.length()) {
                            try { sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; }
                            catch (NumberFormatException ex) { return null; }
                        } else return null;
                        break;
                    default: sb.append(e);
                }
            } else sb.append(c);
        }
        return null;
    }

    /** Extract choices[0].message.content from a chat completions response. */
    public static String parseChatContent(String respJson) {
        if (respJson == null) return null;
        int msg = respJson.indexOf("\"message\"");
        int from = msg >= 0 ? msg : 0;
        int keyIdx = respJson.indexOf("\"content\"", from);
        if (keyIdx < 0) return null;
        int colon = respJson.indexOf(':', keyIdx + 9);
        if (colon < 0) return null;
        int q = colon + 1;
        while (q < respJson.length() && Character.isWhitespace(respJson.charAt(q))) q++;
        if (q >= respJson.length() || respJson.charAt(q) != '"') return null;
        return parseJsonString(respJson, q, null);
    }

    private static String jsonField(String json, String field) {
        int k = json.indexOf("\"" + field + "\"");
        if (k < 0) return null;
        int colon = json.indexOf(':', k + field.length() + 2);
        if (colon < 0) return null;
        int q = colon + 1;
        while (q < json.length() && Character.isWhitespace(json.charAt(q))) q++;
        if (q >= json.length() || json.charAt(q) != '"') return null;
        return parseJsonString(json, q, null);
    }

    private static double jsonNumber(String json, String field, double def) {
        int k = json.indexOf("\"" + field + "\"");
        if (k < 0) return def;
        int colon = json.indexOf(':', k + field.length() + 2);
        if (colon < 0) return def;
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        int j = i;
        while (j < json.length() && "-+0123456789.eE".indexOf(json.charAt(j)) >= 0) j++;
        if (j == i) return def;
        try { return Double.parseDouble(json.substring(i, j)); } catch (Exception e) { return def; }
    }

    /** Parse the classifier JSON the model was asked to output. Null if unusable. */
    public static Router.Result parseClassify(String content, String text, String lang, long nowMs) {
        if (content == null) return null;
        int a = content.indexOf('{'), b = content.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        String j = content.substring(a, b + 1);
        String type = jsonField(j, "type");
        if (type == null || !type.matches("note|task|reminder|research|query")) return null;
        Router.Result r = new Router.Result();
        r.type = type;
        String title = jsonField(j, "title");
        r.title = (title == null || title.trim().isEmpty())
                ? ("en".equals(lang) ? Router.makeTitleEn(text) : Router.makeTitle(text)) : title;
        String body = jsonField(j, "body");
        r.body = (body == null || body.trim().isEmpty()) ? text : body;
        String tags = jsonField(j, "tags");
        r.tags = tags == null ? "" : tags;
        r.confidence = Math.max(0, Math.min(1, jsonNumber(j, "confidence", 0.8)));
        String due = jsonField(j, "due");
        if (due != null && !due.trim().isEmpty()) {
            try { r.dueAt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).parse(due.trim()).getTime(); }
            catch (Exception ignored) {}
        }
        if (r.dueAt == 0)
            r.dueAt = "en".equals(lang) ? Router.parseTimeEn(text, nowMs) : Router.parseTime(text, nowMs);
        return r;
    }

    static String classifySystemPrompt(String lang, String now) {
        return "en".equals(lang)
            ? "You are an intent router for a personal assistant. Current time " + now + ". Classify the input, output JSON only: "
            + "{\"type\":\"note|task|reminder|research|query\",\"title\":\"short title\",\"body\":\"organized points\",\"tags\":\"space separated\",\"due\":\"yyyy-MM-dd HH:mm or empty\",\"confidence\":0to1}"
            + " Rules: note=idea/fact; task=to do; reminder=remind at time; research=investigate; query=ask own notes."
            : "你是个人助理的意图路由器。当前时间 " + now + "。把用户一句话分类，只输出JSON，不要解释："
            + "{\"type\":\"note|task|reminder|research|query\",\"title\":\"简短标题\",\"body\":\"整理后的要点\",\"tags\":\"空格分隔标签\",\"due\":\"yyyy-MM-dd HH:mm 或空\",\"confidence\":0到1}"
            + "规则：记想法/信息=note；要做的事=task；到点提醒=reminder；要深入研究调研=research；问自己记过什么/查知识=query。";
    }

    // ---------- network ----------

    public String chat(String system, String user) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) java.net.URI.create(BASE + "/chat/completions").toURL().openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000); conn.setReadTimeout(60000);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + key);
        conn.setDoOutput(true);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(buildChatRequest(model, system, user).getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        java.io.InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line; while ((line = br.readLine()) != null) sb.append(line);
        }
        if (code < 200 || code >= 300) throw new Exception("Coarena HTTP " + code);
        String content = parseChatContent(sb.toString());
        if (content == null) throw new Exception("Coarena empty response");
        return content;
    }

    /** Classify + extract. Returns Router.Result or null on failure. */
    public Router.Result classify(String text, String lang) {
        if (!hasKey()) return null;
        try {
            String now = new SimpleDateFormat("yyyy-MM-dd HH:mm EEEE", Locale.CHINA).format(new Date());
            String out = chat(classifySystemPrompt(lang, now), text);
            return parseClassify(out, text, lang, System.currentTimeMillis());
        } catch (Exception e) {
            return null;
        }
    }

    /** Connectivity check with the user's own key. No key material in output. */
    public String test(String lang) {
        if (!hasKey()) return "en".equals(lang) ? "No Coarena key saved" : "未填 Coarena key";
        Router.Result r = classify("en".equals(lang) ? "Remind me tomorrow at 3pm to call" : "明天下午3点提醒我打电话", lang);
        if (r == null) return "en".equals(lang) ? "Coarena call failed (check key/network)" : "Coarena 调用失败（检查 key/网络）";
        return "Coarena OK · " + model + " · " + r.type + " " + Math.round(r.confidence * 100) + "%";
    }
}
