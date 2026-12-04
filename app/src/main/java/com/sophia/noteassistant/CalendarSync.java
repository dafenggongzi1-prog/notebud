package com.sophia.noteassistant;

import android.Manifest;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;

import java.util.TimeZone;

/**
 * Writes task/schedule items into the phone calendar via Calendar
 * Provider. One event per item, bound by eventId stored in Db:
 * update on reschedule, delete on done/cancel/delete, never duplicate
 * (existing eventId is updated in place). Event carries an at-time
 * reminder (0 minutes before).
 */
public class CalendarSync {
    public static final long NO_PERMISSION = -1;
    public static final long NO_CALENDAR = -2;
    public static final long FAILED = -3;

    public static boolean hasPermission(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.WRITE_CALENDAR)
                == PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR)
                == PackageManager.PERMISSION_GRANTED;
    }

    private static long writableCalendarId(Context ctx) {
        String[] proj = {CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                CalendarContract.Calendars.VISIBLE,
                CalendarContract.Calendars.IS_PRIMARY};
        long best = -1;
        int bestScore = -1;
        try (Cursor c = ctx.getContentResolver().query(
                CalendarContract.Calendars.CONTENT_URI, proj, null, null, null)) {
            if (c == null) return -1;
            while (c.moveToNext()) {
                int access = c.getInt(1);
                int visible = c.getInt(2);
                int primary = c.getInt(3);
                // CONTRIBUTOR(500) and above can insert events.
                if (access < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) continue;
                int score = access + (visible == 1 ? 1000 : 0) + (primary == 1 ? 2000 : 0);
                if (score > bestScore) { bestScore = score; best = c.getLong(0); }
            }
        } catch (Exception e) {
            return -1;
        }
        return best;
    }

    /**
     * Insert or update the bound event. Returns eventId (>0) or a
     * negative NO_PERMISSION / NO_CALENDAR / FAILED code. Callers must
     * surface negatives honestly, never claim the calendar was synced.
     */
    public static long upsert(Context ctx, long existingEventId, long itemId,
                              String title, String body, long at) {
        if (!hasPermission(ctx)) return NO_PERMISSION;
        try {
            ContentValues v = new ContentValues();
            v.put(CalendarContract.Events.DTSTART, at);
            v.put(CalendarContract.Events.DTEND, at + 30 * 60000L);
            v.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().getID());
            v.put(CalendarContract.Events.TITLE, title == null ? "" : title);
            v.put(CalendarContract.Events.DESCRIPTION,
                    (body == null ? "" : body) + "\n[note-assistant item " + itemId + "]");
            v.put(CalendarContract.Events.HAS_ALARM, 1);
            if (existingEventId > 0) {
                Uri uri = ContentUris.withAppendedId(
                        CalendarContract.Events.CONTENT_URI, existingEventId);
                int n = ctx.getContentResolver().update(uri, v, null, null);
                if (n > 0) return existingEventId;
                // Event was deleted outside the app: fall through to insert.
            }
            long calId = writableCalendarId(ctx);
            if (calId < 0) return NO_CALENDAR;
            v.put(CalendarContract.Events.CALENDAR_ID, calId);
            Uri uri = ctx.getContentResolver().insert(
                    CalendarContract.Events.CONTENT_URI, v);
            if (uri == null) return FAILED;
            long eventId = ContentUris.parseId(uri);
            ContentValues rv = new ContentValues();
            rv.put(CalendarContract.Reminders.EVENT_ID, eventId);
            rv.put(CalendarContract.Reminders.MINUTES, 0);
            rv.put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT);
            try {
                ctx.getContentResolver().insert(CalendarContract.Reminders.CONTENT_URI, rv);
            } catch (Exception ignored) {
                // Event exists even if the reminder row failed.
            }
            return eventId;
        } catch (SecurityException e) {
            return NO_PERMISSION;
        } catch (Exception e) {
            return FAILED;
        }
    }

    public static void delete(Context ctx, long eventId) {
        if (eventId <= 0 || !hasPermission(ctx)) return;
        try {
            Uri uri = ContentUris.withAppendedId(
                    CalendarContract.Events.CONTENT_URI, eventId);
            ctx.getContentResolver().delete(uri, null, null);
        } catch (Exception ignored) {
        }
    }
}
