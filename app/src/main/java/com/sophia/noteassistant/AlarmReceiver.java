package com.sophia.noteassistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * Reminder alarm fired: post a high-importance notification with a
 * full-screen intent to AlarmActivity (rings + vibrates until dismissed),
 * and also try to launch the alarm screen directly as a fallback for
 * OEMs where full-screen intents are unreliable. The notification stays
 * as the fallback if neither launch path is allowed.
 */
public class AlarmReceiver extends BroadcastReceiver {
    public static int notificationId(long id) {
        return 20000 + (int) Math.abs(id % 10000);
    }

    public static void cancelNotification(Context ctx, long id) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(notificationId(id));
    }

    @Override public void onReceive(Context ctx, Intent intent) {
        long id = intent.getLongExtra("id", -1);
        String title = intent.getStringExtra("title");
        if (id > 0) {
            Db.Item it = new Db(ctx).get(id);
            if (it == null || it.done || !"reminder".equals(it.type)) return; // deleted/completed
            title = it.title;
        }
        if (title == null || title.trim().isEmpty()) title = "提醒";
        boolean en = "en".equals(new SecurePrefs(ctx).lang());

        Intent alarm = new Intent(ctx, AlarmActivity.class);
        alarm.putExtra("id", id);
        alarm.putExtra("title", title);
        alarm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent fullScreen = PendingIntent.getActivity(ctx, notificationId(id), alarm,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(
                        "alarm_clock", en ? "Reminder alarms" : "提醒闹钟",
                        NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription(en ? "Full-screen ringing reminder alarms" : "到点全屏响铃的提醒闹钟");
                ch.setSound(null, null); // AlarmActivity plays the alarm tone
                ch.enableVibration(true);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(ctx, "alarm_clock")
                    : new Notification.Builder(ctx);
            Notification n = b
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle(title)
                    .setContentText(en ? "Reminder alarm — tap to open" : "提醒闹钟 · 点开关闭或稍后提醒")
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setContentIntent(fullScreen)
                    .setFullScreenIntent(fullScreen, true)
                    .setOngoing(true)
                    .setAutoCancel(false)
                    .build();
            try {
                nm.notify(notificationId(id), n);
            } catch (Exception ignored) {
            }
        }
        // Direct launch fallback (may be blocked by background-launch rules;
        // the full-screen intent above is the primary path).
        try {
            ctx.startActivity(alarm);
        } catch (Exception ignored) {
        }
    }
}
