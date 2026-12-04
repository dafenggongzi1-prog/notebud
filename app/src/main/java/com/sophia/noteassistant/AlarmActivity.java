package com.sophia.noteassistant;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Full-screen ringing alarm: shows over the lock screen, turns the screen
 * on, loops the system alarm tone (TYPE_ALARM) and vibrates until the
 * user taps Dismiss or Snooze 5 minutes.
 */
public class AlarmActivity extends Activity {
    private long itemId = -1;
    private String title = "";
    private boolean test = false;
    private boolean en = false;
    private MediaPlayer player;
    private Vibrator vibrator;
    private PowerManager.WakeLock wakeLock;
    private TextView titleView, timeView;

    private String L(String zh, String enText) { return en ? enText : zh; }
    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        en = "en".equals(new SecurePrefs(this).lang());
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        try {
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && Build.VERSION.SDK_INT >= 26) km.requestDismissKeyguard(this, null);
        } catch (Exception ignored) {
        }
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "noteassistant:alarm");
            wakeLock.setReferenceCounted(false);
            try { wakeLock.acquire(15 * 60 * 1000L); } catch (Exception ignored) {}
        }
        buildUi();
        handleIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        long newId = intent.getLongExtra("id", -1);
        String newTitle = intent.getStringExtra("title");
        boolean newTest = intent.getBooleanExtra("test", false);
        boolean same = newId == itemId && newTest == test && player != null;
        itemId = newId;
        test = newTest;
        title = newTitle == null || newTitle.trim().isEmpty()
                ? L("提醒", "Reminder") : newTitle;
        if (titleView != null) titleView.setText(title);
        if (timeView != null) {
            timeView.setText(new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date()));
        }
        if (!same) startRinging();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(32), dp(48), dp(32), dp(48));
        root.setBackgroundColor(Color.rgb(10, 18, 20));

        ImageView bell = new ImageView(this);
        bell.setImageResource(R.drawable.ic_bell);
        bell.setColorFilter(Color.rgb(94, 234, 212));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(72), dp(72));
        blp.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(bell, blp);

        timeView = text(new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date()),
                56, true, Color.WHITE);
        timeView.setGravity(Gravity.CENTER);
        timeView.setPadding(0, dp(20), 0, dp(4));
        root.addView(timeView);

        TextView sub = text(test ? L("试响闹钟", "Test alarm") : L("提醒闹钟", "Reminder alarm"),
                16, true, Color.rgb(94, 234, 212));
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);

        titleView = text(title, 26, true, Color.WHITE);
        titleView.setGravity(Gravity.CENTER);
        titleView.setPadding(0, dp(16), 0, dp(36));
        root.addView(titleView);

        TextView snooze = button(L("稍后提醒 5 分钟", "Snooze 5 minutes"),
                Color.rgb(31, 41, 51), Color.WHITE);
        snooze.setOnClickListener(v -> snooze());
        root.addView(snooze);

        TextView dismiss = button(L("关闭", "Dismiss"),
                Color.rgb(15, 118, 110), Color.WHITE);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
        dlp.setMargins(0, dp(16), 0, 0);
        dismiss.setLayoutParams(dlp);
        dismiss.setOnClickListener(v -> dismiss());
        root.addView(dismiss);

        setContentView(root);
    }

    private TextView text(String s, int sp, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private TextView button(String label, int bg, int fg) {
        TextView b = text(label, 18, true, fg);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(24), dp(18), dp(24), dp(18));
        GradientDrawable g = new GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(dp(28));
        b.setBackground(g);
        b.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return b;
    }

    private void startRinging() {
        stopRinging();
        Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        if (uri != null) {
            try {
                player = new MediaPlayer();
                player.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
                player.setDataSource(this, uri);
                player.setLooping(true);
                player.prepare();
                player.start();
            } catch (Exception e) {
                if (player != null) { try { player.release(); } catch (Exception ignored) {} }
                player = null;
            }
        }
        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vibrator != null && vibrator.hasVibrator()) {
            long[] pattern = {0, 600, 400, 600, 400};
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
                } else {
                    vibrator.vibrate(pattern, 0);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void stopRinging() {
        if (player != null) {
            try { if (player.isPlaying()) player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
        }
    }

    private void dismiss() {
        stopRinging();
        AlarmReceiver.cancelNotification(this, itemId);
        if (!test && itemId > 0) {
            new Db(this).setDone(itemId, true);
            Scheduler.cancel(this, itemId);
        }
        finish();
    }

    private void snooze() {
        stopRinging();
        AlarmReceiver.cancelNotification(this, itemId);
        long at = System.currentTimeMillis() + 5 * 60 * 1000L;
        if (!test && itemId > 0) {
            Db db = new Db(this);
            db.updateDue(itemId, at);
            db.setDone(itemId, false);
        }
        Scheduler.schedule(this, itemId, title, at);
        finish();
    }

    @Override public void onBackPressed() {
        // Ring until the user explicitly dismisses or snoozes.
    }

    @Override protected void onDestroy() {
        stopRinging();
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
