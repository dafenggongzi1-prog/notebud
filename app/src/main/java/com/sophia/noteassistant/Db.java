package com.sophia.noteassistant;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Db extends SQLiteOpenHelper {
    public static class Item {
        public long id; public String type, title, body, tags;
        public long dueAt, created; public boolean done; public boolean pinned;
        public String timeText = "", timeKind = "";
        public int timeFlags = 0;
        public long eventId = 0; // bound calendar event, 0 = none
    }

    public Db(Context ctx) { super(ctx, "notes.db", null, 3); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE items(id INTEGER PRIMARY KEY AUTOINCREMENT,type TEXT,title TEXT,body TEXT,tags TEXT,due_at INTEGER DEFAULT 0,done INTEGER DEFAULT 0,created INTEGER,pinned INTEGER DEFAULT 0,time_text TEXT,time_kind TEXT,time_flags INTEGER DEFAULT 0,event_id INTEGER DEFAULT 0)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int o, int n) {
        if (o < 2) db.execSQL("ALTER TABLE items ADD COLUMN pinned INTEGER DEFAULT 0");
        if (o < 3) {
            db.execSQL("ALTER TABLE items ADD COLUMN time_text TEXT");
            db.execSQL("ALTER TABLE items ADD COLUMN time_kind TEXT");
            db.execSQL("ALTER TABLE items ADD COLUMN time_flags INTEGER DEFAULT 0");
            db.execSQL("ALTER TABLE items ADD COLUMN event_id INTEGER DEFAULT 0");
        }
    }

    public long insert(String type, String title, String body, String tags, long dueAt) {
        return insert(type, title, body, tags, dueAt, "", "", 0);
    }
    public long insert(String type, String title, String body, String tags, long dueAt,
                       String timeText, String timeKind, int timeFlags) {
        ContentValues v = new ContentValues();
        v.put("type", type); v.put("title", title); v.put("body", body);
        v.put("tags", tags == null ? "" : tags); v.put("due_at", dueAt);
        v.put("time_text", timeText == null ? "" : timeText);
        v.put("time_kind", timeKind == null ? "" : timeKind);
        v.put("time_flags", timeFlags);
        v.put("created", System.currentTimeMillis());
        return getWritableDatabase().insert("items", null, v);
    }
    public void setEventId(long id, long eventId) {
        ContentValues v = new ContentValues(); v.put("event_id", eventId);
        getWritableDatabase().update("items", v, "id=?", new String[]{String.valueOf(id)});
    }

    public void setDone(long id, boolean done) {
        ContentValues v = new ContentValues(); v.put("done", done ? 1 : 0);
        getWritableDatabase().update("items", v, "id=?", new String[]{String.valueOf(id)});
    }

    public void setPinned(long id, boolean pinned) {
        ContentValues v = new ContentValues(); v.put("pinned", pinned ? 1 : 0);
        getWritableDatabase().update("items", v, "id=?", new String[]{String.valueOf(id)});
    }

    public void setType(long id, String type) {
        ContentValues v = new ContentValues(); v.put("type", type);
        getWritableDatabase().update("items", v, "id=?", new String[]{String.valueOf(id)});
    }

    public void delete(long id) {
        getWritableDatabase().delete("items", "id=?", new String[]{String.valueOf(id)});
    }

    public List<Item> list(String type) {
        List<Item> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("items", null, "type=?",
                new String[]{type}, null, null, "pinned DESC, done ASC, due_at ASC, created DESC");
        while (c.moveToNext()) out.add(read(c));
        c.close(); return out;
    }

    public int count(String type) {
        Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM items WHERE type=? AND done=0", new String[]{type});
        int n = c.moveToFirst() ? c.getInt(0) : 0; c.close(); return n;
    }

    public List<Item> futureReminders() {
        List<Item> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("items", null, "type='reminder' AND done=0 AND due_at>?",
                new String[]{String.valueOf(System.currentTimeMillis())}, null, null, "due_at ASC");
        while (c.moveToNext()) out.add(read(c));
        c.close(); return out;
    }

    private Item read(Cursor c) {
        Item i = new Item();
        i.id = c.getLong(c.getColumnIndexOrThrow("id"));
        i.type = c.getString(c.getColumnIndexOrThrow("type"));
        i.title = c.getString(c.getColumnIndexOrThrow("title"));
        i.body = c.getString(c.getColumnIndexOrThrow("body"));
        i.tags = c.getString(c.getColumnIndexOrThrow("tags"));
        i.dueAt = c.getLong(c.getColumnIndexOrThrow("due_at"));
        i.done = c.getInt(c.getColumnIndexOrThrow("done")) == 1;
        int pinCol = c.getColumnIndex("pinned");
        i.pinned = pinCol >= 0 && c.getInt(pinCol) == 1;
        int ttCol = c.getColumnIndex("time_text");
        if (ttCol >= 0 && c.getString(ttCol) != null) i.timeText = c.getString(ttCol);
        int tkCol = c.getColumnIndex("time_kind");
        if (tkCol >= 0 && c.getString(tkCol) != null) i.timeKind = c.getString(tkCol);
        int tfCol = c.getColumnIndex("time_flags");
        if (tfCol >= 0) i.timeFlags = c.getInt(tfCol);
        int evCol = c.getColumnIndex("event_id");
        if (evCol >= 0) i.eventId = c.getLong(evCol);
        i.created = c.getLong(c.getColumnIndexOrThrow("created"));
        return i;
    }

    /** Keyword relevance search over notes using Chinese bigrams + latin words (TF overlap). */
    public List<Item> searchNotes(String query, int limit) {
        List<String> q = tokenize(query);
        List<Item> notes = list("note");
        Map<Item, Double> score = new HashMap<>();
        for (Item n : notes) {
            String text = n.title + " " + n.body + " " + n.tags;
            List<String> toks = tokenize(text);
            Map<String, Integer> tf = new HashMap<>();
            for (String t : toks) tf.put(t, tf.getOrDefault(t, 0) + 1);
            double sc = 0;
            for (String t : q) if (tf.containsKey(t)) sc += 1.0 + Math.log(1 + tf.get(t));
            if (text.contains(query.trim()) && query.trim().length() >= 2) sc += 5;
            if (sc > 0) score.put(n, sc);
        }
        List<Item> out = new ArrayList<>(score.keySet());
        out.sort((a, b) -> Double.compare(score.get(b), score.get(a)));
        return out.size() > limit ? out.subList(0, limit) : out;
    }

    public List<Item> listAll() {
        List<Item> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("items", null, null, null, null, null, "pinned DESC, created DESC, id DESC");
        while (c.moveToNext()) out.add(read(c));
        c.close(); return out;
    }
    public Item get(long id) {
        Cursor c = getReadableDatabase().query("items", null, "id=?", new String[]{String.valueOf(id)}, null, null, null);
        Item i = c.moveToFirst() ? read(c) : null; c.close(); return i;
    }
    public void update(long id, String type, String title, String body, String tags, long dueAt) {
        ContentValues v = new ContentValues();
        v.put("type", type); v.put("title", title); v.put("body", body);
        v.put("tags", tags == null ? "" : tags); v.put("due_at", dueAt);
        getWritableDatabase().update("items", v, "id=?", new String[]{String.valueOf(id)});
    }
    /** Restore a deleted item (undo); returns new id. */
    public long restore(Item it) {
        ContentValues v = new ContentValues();
        v.put("type", it.type); v.put("title", it.title); v.put("body", it.body);
        v.put("tags", it.tags); v.put("due_at", it.dueAt); v.put("done", it.done ? 1 : 0);
        v.put("created", it.created); v.put("pinned", it.pinned ? 1 : 0);
        v.put("time_text", it.timeText == null ? "" : it.timeText);
        v.put("time_kind", it.timeKind == null ? "" : it.timeKind);
        v.put("time_flags", it.timeFlags);
        return getWritableDatabase().insert("items", null, v);
    }
    /** Plain substring filter across all items for the list search box. */
    public List<Item> filterAll(String q) {
        List<Item> all = listAll();
        if (q == null || q.trim().isEmpty()) return all;
        String needle = q.trim().toLowerCase();
        List<Item> out = new ArrayList<>();
        for (Item i : all) {
            String hay = (i.title + " " + i.body + " " + i.tags).toLowerCase();
            if (hay.contains(needle)) out.add(i);
        }
        return out;
    }

    public Item latest() {
        Cursor c = getReadableDatabase().query("items", null, null, null, null, null, "created DESC, id DESC", "1");
        Item i = c.moveToFirst() ? read(c) : null; c.close(); return i;
    }
    public void updateDue(long id, long dueAt) {
        ContentValues v = new ContentValues(); v.put("due_at", dueAt);
        getWritableDatabase().update("items", v, "id=?", new String[]{String.valueOf(id)});
    }
    /** Cancel open reminders matching keyword; returns their ids so alarms can be cancelled. */
    public List<Long> cancelRemindersReturningIds(String keyword) {
        List<Long> ids = new ArrayList<>();
        String where = "type='reminder' AND done=0";
        String[] args = null;
        if (keyword != null && !keyword.trim().isEmpty()) {
            where += " AND (title LIKE ? OR body LIKE ?)";
            args = new String[]{"%" + keyword.trim() + "%", "%" + keyword.trim() + "%"};
        }
        Cursor c = getReadableDatabase().query("items", new String[]{"id"}, where, args, null, null, null);
        while (c.moveToNext()) ids.add(c.getLong(0));
        c.close();
        ContentValues v = new ContentValues(); v.put("done", 1);
        getWritableDatabase().update("items", v, where, args);
        return ids;
    }
    /** Cancel open reminders whose text contains keyword; returns count. */
    public int cancelReminders(String keyword) {
        ContentValues v = new ContentValues(); v.put("done", 1);
        if (keyword == null || keyword.trim().isEmpty())
            return getWritableDatabase().update("items", v, "type='reminder' AND done=0", null);
        return getWritableDatabase().update("items", v,
            "type='reminder' AND done=0 AND (title LIKE ? OR body LIKE ?)",
            new String[]{"%" + keyword.trim() + "%", "%" + keyword.trim() + "%"});
    }
    static List<String> tokenize(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        StringBuilder latin = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 0x4E00 && ch <= 0x9FFF) {
                if (latin.length() > 0) { out.add(latin.toString().toLowerCase()); latin.setLength(0); }
                out.add(String.valueOf(ch));
                if (i + 1 < s.length()) {
                    char nx = s.charAt(i + 1);
                    if (nx >= 0x4E00 && nx <= 0x9FFF) out.add("" + ch + nx);
                }
            } else if (Character.isLetterOrDigit(ch)) latin.append(ch);
            else if (latin.length() > 0) { out.add(latin.toString().toLowerCase()); latin.setLength(0); }
        }
        if (latin.length() > 0) out.add(latin.toString().toLowerCase());
        return out;
    }
}
