package com.sophia.noteassistant;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Locale;

/** Local rule-based intent routing fallback (no Android deps, unit-testable). */
public class Router {
    public static class Result {
        public String type = "note"; // note/task/reminder/research/query
        public String title = "";
        public String body = "";
        public String tags = "";
        public long dueAt = 0;
        public double confidence = 0.5;
        public String reason = "";
        public String action = "none"; // none/cancel_reminder/delete_last
        // Recognized time mention (original fragment + parse), if any.
        public String timeText = "";
        public String timeKind = "";
        public int timeFlags = 0;
        public long timeAt = 0; // mention instant even when dueAt zeroed (note/research)
    }

    public static boolean isEnglish(String s) {
        if (s == null) return false;
        int latin = 0, cjk = 0;
        for (char c : s.toCharArray()) {
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) latin++;
            else if (c >= 0x4e00 && c <= 0x9fff) cjk++;
        }
        return latin > 0 && latin >= cjk * 2;
    }
    public static List<Result> classifyAll(String raw, String lang) {
        return classifyAll(raw, lang, System.currentTimeMillis());
    }
    public static List<Result> classifyAll(String raw, String lang, long now) {
        boolean en = "en".equals(lang) || isEnglish(raw);
        if (!en) return classifyAll(raw, now);
        List<Result> out = new ArrayList<>();
        String t = raw == null ? "" : raw.trim();
        String low = t.toLowerCase(Locale.US);
        if (containsAny(low, "don't remind", "do not remind", "cancel the reminder", "no need to remind", "delete the last", "delete that last")) {
            out.add(classifyEn(t, now)); return out;
        }
        String[] segs = t.split("[,;.]| and then | then | and (?=remind)");
        List<Result> parts = new ArrayList<>();
        for (String seg : segs) {
            String x = seg.trim();
            if (x.length() < 4) continue;
            Result r = classifyEn(x, now);
            if (r.confidence >= 0.7 || r.type.equals("reminder")) parts.add(r);
        }
        boolean diff = false;
        for (int i = 1; i < parts.size(); i++) if (!parts.get(i).type.equals(parts.get(0).type)) diff = true;
        if (parts.size() >= 2 && diff) { inheritTime(parts, now); return parts; }
        out.add(classifyEn(t, now));
        return out;
    }
    public static Result classify(String raw, String lang) {
        return classify(raw, lang, System.currentTimeMillis());
    }
    public static Result classify(String raw, String lang, long now) {
        return ("en".equals(lang) || isEnglish(raw)) ? classifyEn(raw, now) : classify(raw, now);
    }

    /** Split compound sentences into multiple intents; never silently drop half. */
    public static List<Result> classifyAll(String raw) {
        return classifyAll(raw, System.currentTimeMillis());
    }
    public static List<Result> classifyAll(String raw, long now) {
        List<Result> out = new ArrayList<>();
        String s = raw == null ? "" : raw.trim();
        // Negation / cancellation / delete are single-action, never split or create.
        if (containsAny(s, "不用提醒", "不要提醒", "取消提醒", "别提醒", "不用叫我", "不要叫我")
                || containsAny(s, "删掉", "删除刚才", "刚才那条") && containsAny(s, "删")) {
            out.add(classify(s, now)); return out;
        }
        String[] segs = s.split("[，,；;。]|然后|另外|并(?=[^，,；;。]*提醒)");
        List<Result> parts = new ArrayList<>();
        for (String seg : segs) {
            String t = seg.trim();
            if (t.length() < 3) continue;
            Result r = classify(t, now);
            if (r.confidence >= 0.7 || r.type.equals("reminder")) parts.add(r);
        }
        // Only split when segments are genuinely different strong intents.
        boolean diff = false;
        for (int i = 1; i < parts.size(); i++) if (!parts.get(i).type.equals(parts.get(0).type)) diff = true;
        if (parts.size() >= 2 && diff) { inheritTime(parts, now); return parts; }
        out.add(classify(s, now));
        return out;
    }

    /** Compound: a reminder segment without its own time inherits the
     *  event time mentioned in a sibling segment (e.g. note 21:30 +
     *  "remind me to check"). */
    static void inheritTime(List<Result> parts, long now) {
        long donor = 0; String donorText = "", donorKind = ""; int donorFlags = 0;
        for (Result r : parts) if (r.timeAt > now) {
            donor = r.timeAt; donorText = r.timeText; donorKind = r.timeKind; donorFlags = r.timeFlags;
            break;
        }
        if (donor == 0) return;
        for (Result r : parts) {
            if (r.type.equals("reminder") && r.dueAt <= now) {
                r.dueAt = donor; r.timeAt = donor; r.timeText = donorText;
                r.timeKind = donorKind; r.timeFlags = donorFlags;
                r.confidence = Math.max(r.confidence, 0.85);
                r.reason = "提醒时间取自同句事件时间";
            }
        }
    }

    public static Result classify(String raw) {
        return classify(raw, System.currentTimeMillis());
    }
    public static Result classify(String raw, long now) {
        Result r = new Result();
        String s = raw == null ? "" : raw.trim();
        r.body = s;
        r.title = makeTitle(s);
        attachTime(r, s, now);

        // --- Negation / cancellation first: never create a new reminder ---
        if (containsAny(s, "不用提醒", "不要提醒", "取消提醒", "别提醒我", "不用叫我", "不要叫我")) {
            r.type = "reminder"; r.action = "cancel_reminder"; r.confidence = 0.95; r.dueAt = 0;
            r.reason = "否定了提醒，应关闭已有提醒而不是新建";
            r.title = s.replaceAll(".*提醒我?", "").replaceAll("[了。！! ]", "");
            if (r.title.isEmpty()) r.title = s;
            r.tags = guessTags(s); return r;
        }
        if (containsAny(s, "删掉", "删除") && containsAny(s, "刚才", "上一条", "那条")) {
            r.type = "note"; r.action = "delete_last"; r.confidence = 0.95; r.dueAt = 0;
            r.reason = "要求删除最近一条，不当新笔记存入";
            r.tags = guessTags(s); return r;
        }
        if (containsAny(s, "不是任务", "不是提醒", "就是随口记", "随口记一下", "只是记一下")) {
            r.type = "note"; r.confidence = 0.92; r.dueAt = 0;
            r.reason = "明确说了只是记录，不是任务/提醒";
            r.tags = guessTags(s); return r;
        }
        // --- Vague: low confidence so UI asks instead of guessing ---
        if (containsAny(s, "那个事", "上次说的", "嗯那个", "就是那个") && s.length() < 20) {
            r.type = "note"; r.confidence = 0.35; r.dueAt = 0;
            r.reason = "表达太模糊，需要你确认归哪类";
            r.tags = guessTags(s); return r;
        }
        if (containsAny(s, "回头有空", "有空再", "以后再说") && containsAny(s, "研究", "看看", "了解")) {
            r.type = "research"; r.confidence = 0.55; r.dueAt = 0;
            r.reason = "像是以后想研究，但时间不明确，请确认";
            r.tags = guessTags(s); return r;
        }

        boolean queryMark = s.endsWith("?") || s.endsWith("？");
        if (containsAny(s, "我记过", "我之前记", "查我的笔记", "笔记里", "我记了什么", "找一下我记", "知识库里")) {
            r.type = "query"; r.confidence = 0.9; r.reason = "在问自己记过什么";
        } else if (containsAny(s, "提醒我", "别忘了", "记得提醒", "到时候叫我", "闹钟", "叫我", "喊我")) {
            r.type = "reminder"; r.confidence = 0.92; r.reason = "明确说了提醒";
        } else if (containsAny(s, "研究一下", "调研", "深入研究", "帮我研究", "分析一下", "查一下为什么", "了解一下")) {
            r.type = "research"; r.confidence = 0.88; r.reason = "明确要研究/调研";
        } else if (queryMark && containsAny(s, "什么", "为什么", "怎么", "哪", "多少", "是不是")) {
            // A bare question: could be knowledge query; medium confidence so user can re-route.
            r.type = "query"; r.confidence = 0.6; r.reason = "像在提问，可能要查知识";
        } else if (containsAny(s, "要做", "需要完成", "待办", "任务", "提交", "交作业", "买", "打电话给", "回复", "处理", "准备", "写完", "做完", "整理", "起草", "截止", "要交", "交报告", "把季度", "叫我")) {
            r.type = "task"; r.confidence = r.dueAt > 0 ? 0.85 : 0.7; r.reason = "像一件要做的事";
            if (s.matches(".*把.+交.*")) { r.confidence = 0.85; }
        } else if (r.dueAt > 0 && containsAny(s, "记得", "别忘")) {
            r.type = "reminder"; r.confidence = 0.8; r.reason = "有时间且说了记得";
        } else {
            r.type = "note"; r.confidence = containsAny(s, "记一下", "记下", "记录") ? 0.85 : 0.65; r.reason = "像一条记录/想法";
        }
        if (r.type.equals("note") || r.type.equals("research") || r.type.equals("query")) r.dueAt = 0;
        if (r.type.equals("reminder") && r.dueAt <= now) {
            // Reminder with no usable time must ask, never silently
            // store as a reminder with no alarm.
            r.confidence = Math.min(r.confidence, 0.45);
            r.reason = r.dueAt > 0 ? "提醒时间已过去，请确认时间" : "识别为提醒但没识别到时间，请补时间";
        }
        r.tags = guessTags(s);
        return r;
    }

    /** Attach first recognized time mention; dueAt = its instant. */
    static void attachTime(Result r, String s, long now) {
        TimeExtract.Mention m = TimeExtract.first(s, now);
        if (m == null) { r.dueAt = 0; return; }
        r.dueAt = m.at;
        r.timeAt = m.at;
        r.timeText = m.text;
        r.timeKind = m.kind;
        r.timeFlags = m.flags;
    }

    static boolean containsAny(String s, String... keys) {
        for (String k : keys) if (s.contains(k)) return true;
        return false;
    }

    static String makeTitle(String s) {
        String t = s.replaceAll("^(提醒我|别忘了|记得|帮我|请|记一下|记下)[:：,， ]*", "");
        int cut = t.length();
        for (String sep : new String[]{"。", "，", ",", "；", ";", "\n"}) {
            int i = t.indexOf(sep);
            if (i > 3 && i < cut) cut = i;
        }
        t = t.substring(0, Math.min(cut, 24)).trim();
        return t.isEmpty() ? "未命名" : t;
    }

    static String guessTags(String s) {
        StringBuilder sb = new StringBuilder();
        String[][] map = {
            {"工作", "工作 会议 项目 客户 报告"}, {"健康", "健康 医院 药 运动 喝水 睡眠"},
            {"学习", "学习 读书 课程 英语"}, {"财务", "钱 投资 股票 预算 账"},
            {"生活", "买菜 做饭 家里 孩子"}, {"想法", "想法 灵感 觉得 想到"}
        };
        for (String[] e : map) {
            for (String k : e[1].split(" ")) if (s.contains(k)) { sb.append(e[0]).append(" "); break; }
        }
        return sb.toString().trim();
    }

    /** Parse common Chinese time expressions; returns epoch millis or 0. */
    public static long parseTime(String s, long now) {
        TimeExtract.Mention m = TimeExtract.first(s, now);
        return m == null ? 0 : m.at;
    }

    public static Result classifyEn(String raw) {
        return classifyEn(raw, System.currentTimeMillis());
    }
    public static Result classifyEn(String raw, long now) {
        Result r = new Result();
        String s = raw == null ? "" : raw.trim();
        String low = s.toLowerCase(Locale.US);
        r.body = s;
        r.title = makeTitleEn(s);
        attachTime(r, s, now);
        if (containsAny(low, "don't remind", "do not remind", "cancel the reminder", "no need to remind", "stop reminding")) {
            r.type = "reminder"; r.action = "cancel_reminder"; r.confidence = 0.95; r.dueAt = 0;
            r.reason = "Cancels a reminder instead of creating one";
            r.title = s.replaceAll("(?i).*remind me( about| to)?", "").replaceAll("[. ]+$", "").trim();
            if (r.title.isEmpty()) r.title = s;
            r.tags = guessTagsEn(s); return r;
        }
        if (containsAny(low, "delete the last", "delete that last", "remove the last note")) {
            r.type = "note"; r.action = "delete_last"; r.confidence = 0.95; r.dueAt = 0;
            r.reason = "Asks to delete the latest item";
            r.tags = guessTagsEn(s); return r;
        }
        if (containsAny(low, "not a task", "not a reminder", "just a note", "just noting")) {
            r.type = "note"; r.confidence = 0.92; r.dueAt = 0;
            r.reason = "Explicitly just a note";
            r.tags = guessTagsEn(s); return r;
        }
        if (containsAny(low, "that thing", "the thing from before", "um that") && s.length() < 30) {
            r.type = "note"; r.confidence = 0.35; r.dueAt = 0;
            r.reason = "Too vague, needs confirmation";
            r.tags = guessTagsEn(s); return r;
        }
        boolean q = s.endsWith("?");
        if (containsAny(low, "what did i note", "what did i write", "search my notes", "in my notes", "did i note", "find in my notes")) {
            r.type = "query"; r.confidence = 0.9; r.reason = "Asking what was noted before";
        } else if (containsAny(low, "remind me", "don't forget", "do not forget", "wake me", "alarm")) {
            r.type = "reminder"; r.confidence = 0.92; r.reason = "Explicitly asks for a reminder";
        } else if (containsAny(low, "research", "look into", "investigate", "analyze", "analyse", "deep dive")) {
            r.type = "research"; r.confidence = 0.88; r.reason = "Asks to research";
        } else if (q && containsAny(low, "what", "why", "how", "when", "where", "which")) {
            r.type = "query"; r.confidence = 0.6; r.reason = "Looks like a knowledge question";
        } else if (containsAny(low, "need to", "have to", "todo", "to-do", "submit", "buy ", "call ", "reply", "finish", "prepare", "draft", "send the", "pay ")) {
            r.type = "task"; r.confidence = r.dueAt > 0 ? 0.85 : 0.72; r.reason = "Looks like something to do";
        } else if (r.dueAt > 0 && containsAny(low, "remember")) {
            r.type = "reminder"; r.confidence = 0.8; r.reason = "Has a time and says remember";
        } else {
            r.type = "note"; r.confidence = containsAny(low, "note that", "note:", "remember that") ? 0.85 : 0.65;
            r.reason = "Looks like a note or idea";
        }
        if (r.type.equals("note") || r.type.equals("research") || r.type.equals("query")) r.dueAt = 0;
        if (r.type.equals("reminder") && r.dueAt <= now) {
            r.confidence = Math.min(r.confidence, 0.45);
            r.reason = r.dueAt > 0 ? "Reminder time already past, please confirm"
                    : "Reminder but no time recognized, please add a time";
        }
        r.tags = guessTagsEn(s);
        return r;
    }

    static String makeTitleEn(String s) {
        String t = s.replaceAll("(?i)^(remind me to|remind me|don't forget to|please|note that|note:)\\s*", "");
        int cut = t.length();
        for (String sep : new String[]{".", ",", ";", "\n"}) {
            int i = t.indexOf(sep);
            if (i > 3 && i < cut) cut = i;
        }
        t = t.substring(0, Math.min(cut, 40)).trim();
        if (!t.isEmpty()) t = Character.toUpperCase(t.charAt(0)) + t.substring(1);
        return t.isEmpty() ? "Untitled" : t;
    }

    static String guessTagsEn(String s) {
        String low = s.toLowerCase(Locale.US);
        StringBuilder sb = new StringBuilder();
        String[][] map = {
            {"work", "work meeting project client report"}, {"health", "health doctor medicine exercise water sleep"},
            {"study", "study read course english"}, {"finance", "money invest stock budget bill"},
            {"life", "groceries cook home kid"}, {"idea", "idea think thought"}
        };
        for (String[] e : map) for (String k : e[1].split(" ")) if (low.contains(k)) { sb.append(e[0]).append(" "); break; }
        return sb.toString().trim();
    }

    /** Parse common English time expressions; returns epoch millis or 0. */
    public static long parseTimeEn(String s, long now) {
        TimeExtract.Mention m = TimeExtract.first(s, now);
        return m == null ? 0 : m.at;
    }
}
