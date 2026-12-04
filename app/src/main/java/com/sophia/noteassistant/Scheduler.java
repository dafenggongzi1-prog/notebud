package com.sophia.noteassistant;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

/**
 * Schedules reminder alarms with AlarmManager. Exact when the user has
 * granted SCHEDULE_EXACT_ALARM (or on Android < 12 where it is not gated);
 * otherwise falls back to an inexact alarm and reports INEXACT so the UI
 * can warn that it may be delayed and guide the user to system settings.
 */
public class Scheduler {
    public static final int FAILED = 0;
    public static final int INEXACT = 1;
    public static final int EXACT = 2;

    public static boolean canScheduleExact(Context ctx) {
        if (Build.VERSION.SDK_INT < 31) return true;
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        return am != null && am.canScheduleExactAlarms();
    }

    private static PendingIntent pendingIntent(Context ctx, long id, String title, long at) {
        Intent i = new Intent(ctx, AlarmReceiver.class);
        // Distinct data URI per item: PendingIntent equality ignores extras.
        i.setData(Uri.parse("noteassistant://alarm/" + id));
        i.putExtra("id", id);
        i.putExtra("title", title);
        i.putExtra("at", at);
        return PendingIntent.getBroadcast(ctx, (int) (id % 100000), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Returns EXACT, INEXACT (scheduled but may be delayed), or FAILED. */
    public static int schedule(Context ctx, long id, String title, long at) {
        if (at <= System.currentTimeMillis()) return FAILED;
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return FAILED;
        PendingIntent pi = pendingIntent(ctx, id, title, at);
        try {
            if (canScheduleExact(ctx)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                return EXACT;
            }
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            return INEXACT;
        } catch (Exception e) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                return INEXACT;
            } catch (Exception ignored) {
                return FAILED;
            }
        }
    }

    public static void cancel(Context ctx, long id) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            try {
                am.cancel(pendingIntent(ctx, id, "", 0));
            } catch (Exception ignored) {
            }
        }
        AlarmReceiver.cancelNotification(ctx, id);
    }

    public static int rescheduleAll(Context ctx) {
        Db db = new Db(ctx);
        int n = 0;
        for (Db.Item it : db.futureReminders()) {
            if (schedule(ctx, it.id, it.title, it.dueAt) != FAILED) n++;
        }
        return n;
    }
}
