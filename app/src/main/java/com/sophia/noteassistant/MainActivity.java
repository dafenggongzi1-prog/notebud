package com.sophia.noteassistant;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.net.Uri;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * List-first home (chips: all/recent/note/task/reminder/research), bottom-center voice FAB.
 * Long-press launcher icon shortcut or long-press FAB -> straight into recording.
 */
public class MainActivity extends Activity {
    // ---------- palette (light / dark) ----------
    private boolean dark;
    private int BG, SURFACE, INK, MUTED, LINE, PRIMARY, PRIMARY_DARK, CHIP_BG, DANGER;
    private void palette() {
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            BG = Color.rgb(15, 20, 23); SURFACE = Color.rgb(26, 34, 40);
            INK = Color.rgb(230, 237, 240); MUTED = Color.rgb(154, 168, 177);
            LINE = Color.rgb(42, 54, 62); PRIMARY = Color.rgb(45, 212, 191);
            PRIMARY_DARK = Color.rgb(13, 148, 136); CHIP_BG = Color.rgb(34, 45, 53);
            DANGER = Color.rgb(248, 113, 113);
        } else {
            BG = Color.rgb(246, 247, 249); SURFACE = Color.WHITE;
            INK = Color.rgb(23, 32, 42); MUTED = Color.rgb(107, 119, 133);
            LINE = Color.rgb(228, 232, 236); PRIMARY = Color.rgb(15, 118, 110);
            PRIMARY_DARK = Color.rgb(13, 92, 86); CHIP_BG = Color.rgb(238, 241, 243);
            DANGER = Color.rgb(220, 38, 38);
        }
    }
    private int catColor(String t) {
        switch (t) {
            case "task": return Color.rgb(79, 70, 229);
            case "reminder": return Color.rgb(217, 119, 6);
            case "research": return Color.rgb(124, 58, 237);
            case "query": return Color.rgb(2, 132, 199);
            default: return Color.rgb(15, 118, 110);
        }
    }
    private int catIcon(String t) {
        switch (t) {
            case "task": return R.drawable.ic_task;
            case "reminder": return R.drawable.ic_bell;
            case "research": return R.drawable.ic_research;
            case "query": return R.drawable.ic_book;
            default: return R.drawable.ic_note;
        }
    }
    private static final String[] TYPES = {"note", "task", "reminder", "research"};
    private boolean en() { return prefs != null && "en".equals(prefs.lang()); }
    private String L(String zh, String en) { return en() ? en : zh; }
    private String[] labels() {
        return en() ? new String[]{"Notes", "Tasks", "Reminders", "Research"}
                    : new String[]{"笔记", "任务", "提醒", "研究"};
    }
    private String labelOf(String t) {
        String[] lb = labels();
        for (int i = 0; i < TYPES.length; i++) if (TYPES[i].equals(t)) return lb[i];
        if ("query".equals(t)) return L("查知识", "Knowledge");
        return t;
    }

    private Db db; private SecurePrefs prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private LinearLayout content, listBox, chipRow, bannerBox, navBox;
    private EditText input, searchBox;
    private TextView statusText, transcriptText;
    private LinearLayout voiceBar;
    private WaveView wave;
    private ImageButton fab;
    private ObjectAnimator pulse;
    private String page = "list";       // list / today / knowledge / mine
    private String chip = "all";        // all / recent / note / task / reminder / research
    private String searchQ = "";

    // voice state
    private SpeechRecognizer recognizer;
    private OfflineAsr offlineAsr;
    private boolean offlineListening = false;
    private boolean listening = false, starting = false, readySeen = false;
    private boolean pendingAutoVoice = false, forceInlineOnce = false;
    private long lastVoiceTap = 0;
    private static final int REQ_MIC = 11, REQ_DIALOG = 42, REQ_CALENDAR = 43;
    private long pendingCalendarItemId = 0;
    // press-and-hold anywhere on screen to talk (v7): pure state machine
    // in HoldGesture (unit tested), fed from every page and the detail view.
    private FrameLayout holdOverlay;
    private TextView holdTimer, holdTranscript, holdHint;
    private WaveView holdWave;
    private boolean holdActive = false;
    private final HoldGesture holdGesture = new HoldGesture(300, 72);
    private float holdDownX, holdDownY;
    private long holdDownTime = 0;
    private long holdStartedAt = 0;
    private boolean holdFromDetail = false;
    // left-swipe card actions (v8): single-open coordination
    private final SwipeGesture.Coordinator swipeCoord = new SwipeGesture.Coordinator();
    private SwipeCardLayout openSwipe;
    private Window.Callback detailOrigCallback;
    private final Runnable holdTrigger = () -> {
        if (holdGesture.onTimer(System.currentTimeMillis()) != HoldGesture.Action.START) return;
        holdActive = true;
        // cancel the child's press/scroll state so no click can fire
        MotionEvent cancel = MotionEvent.obtain(holdDownTime, System.currentTimeMillis(),
                MotionEvent.ACTION_CANCEL, holdDownX, holdDownY, 0);
        if (holdFromDetail && detailOrigCallback != null) detailOrigCallback.dispatchTouchEvent(cancel);
        else super.dispatchTouchEvent(cancel);
        cancel.recycle();
        showHoldOverlay();
        startHoldVoice();
    };
    private final Runnable holdTick = new Runnable() {
        public void run() {
            if (!holdActive) return;
            long sec = (System.currentTimeMillis() - holdStartedAt) / 1000;
            if (holdTimer != null) holdTimer.setText(String.format(Locale.US, "%d:%02d", sec / 60, sec % 60));
            ui.postDelayed(this, 250);
        }
    };
    public static final String ACTION_VOICE = "com.sophia.noteassistant.VOICE_RECORD";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        OfflineAsr.installCrashLogger(this);
        palette();
        db = new Db(this); prefs = new SecurePrefs(this);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        holdGesture.setSlopPx(dp(24));
        Scheduler.rescheduleAll(this);
        buildUi();
        handleVoiceIntent(getIntent());
    }

    @Override protected void onResume() {
        super.onResume();
        // Returning from system settings may have granted exact-alarm /
        // full-screen permission: re-arm reminders and refresh status.
        Scheduler.rescheduleAll(this);
        boolean exact = Scheduler.canScheduleExact(this);
        boolean fs = canUseFullScreenIntent();
        if (root != null && "mine".equals(page) && (exact != lastExactOk || fs != lastFullScreenOk))
            renderPage();
        lastExactOk = exact; lastFullScreenOk = fs;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleVoiceIntent(intent);
    }

    private void handleVoiceIntent(Intent intent) {
        if (intent != null && ACTION_VOICE.equals(intent.getAction())) {
            pendingAutoVoice = true;
            ui.postDelayed(() -> { if (pendingAutoVoice) { pendingAutoVoice = false; startVoiceFlow(false); } }, 350);
        }
    }

    @Override protected void onDestroy() {
        stopPulse(); destroyRecognizer(); if (offlineAsr != null) offlineAsr.stop();
        super.onDestroy();
    }

    // ================= UI scaffold =================
    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // header
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(20), dp(18), dp(12), dp(4));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(tv(L("笔记助理", "Note Assistant"), 24, true, INK));
        titles.addView(tv(L("说一句话，自动归类 · 长按任意处说话", "Say it, auto-filed · Hold anywhere to talk"), 13, false, MUTED));
        head.addView(titles, weight());
        TextView langBtn = tv(en() ? "中文" : "EN", 14, true, PRIMARY);
        langBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        langBtn.setBackground(rounded(CHIP_BG, 18, LINE));
        langBtn.setOnClickListener(v -> { prefs.putLang(en() ? "zh" : "en"); buildUi(); });
        head.addView(langBtn);
        head.addView(iconBtn(R.drawable.ic_settings, MUTED, v -> { page = "mine"; renderPage(); }));
        col.addView(head);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(16));
        sv.addView(content);
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        // voice status bar (hidden until listening / message)
        voiceBar = new LinearLayout(this);
        voiceBar.setOrientation(LinearLayout.VERTICAL);
        voiceBar.setPadding(dp(16), dp(10), dp(16), dp(10));
        voiceBar.setBackground(rounded(SURFACE, 16, LINE));
        LinearLayout.LayoutParams vblp = new LinearLayout.LayoutParams(-1, -2);
        vblp.setMargins(dp(16), dp(4), dp(16), dp(8));
        voiceBar.setLayoutParams(vblp);
        voiceBar.setElevation(dp(3));
        LinearLayout vrow = new LinearLayout(this);
        vrow.setGravity(Gravity.CENTER_VERTICAL);
        wave = new WaveView();
        vrow.addView(wave, new LinearLayout.LayoutParams(dp(56), dp(28)));
        statusText = tv("", 15, true, INK);
        statusText.setSingleLine(true);
        statusText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(0, -2, 1f);
        stlp.setMargins(dp(10), 0, 0, 0);
        vrow.addView(statusText, stlp);
        voiceBar.addView(vrow);
        transcriptText = tv("", 16, false, PRIMARY);
        transcriptText.setPadding(0, dp(4), 0, 0);
        transcriptText.setMaxLines(2);
        transcriptText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        voiceBar.addView(transcriptText);
        voiceBar.setVisibility(View.GONE);
        col.addView(voiceBar);

        // typing capsule (secondary)
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(16), dp(2), dp(16), dp(16));
        LinearLayout capsule = new LinearLayout(this);
        capsule.setGravity(Gravity.CENTER_VERTICAL);
        capsule.setPadding(dp(16), dp(2), dp(6), dp(2));
        capsule.setBackground(rounded(SURFACE, 28, LINE));
        input = new EditText(this);
        input.setHint(L("或打字…也可以点键盘麦克风键", "Or type… keyboard mic works too"));
        input.setTextSize(15); input.setTextColor(INK); input.setHintTextColor(MUTED);
        input.setBackground(null); input.setSingleLine(true);
        capsule.addView(input, weight());
        ImageButton send = iconBtn(R.drawable.ic_send, PRIMARY, v -> submit(input.getText().toString()));
        capsule.addView(send);
        inputRow.addView(capsule, weight());
        col.addView(inputRow);

        // bottom nav with center FAB slot
        navBox = new LinearLayout(this);
        navBox.setBackgroundColor(SURFACE);
        navBox.setPadding(dp(8), dp(6), dp(8), dp(10));
        navBox.setElevation(dp(8));
        col.addView(navBox);
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        // FAB overlay centered above nav
        fab = new ImageButton(this);
        fab.setImageResource(R.drawable.ic_mic);
        fab.setColorFilter(Color.WHITE);
        fab.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        fab.setPadding(dp(18), dp(18), dp(18), dp(18));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{PRIMARY, PRIMARY_DARK});
        g.setShape(GradientDrawable.OVAL);
        fab.setBackground(g);
        fab.setElevation(dp(10));
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(dp(64), dp(64));
        flp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        flp.bottomMargin = dp(26);
        fab.setLayoutParams(flp);
        fab.setOnClickListener(v -> toggleVoice());
        fab.setOnLongClickListener(v -> { startVoiceFlow(false); return true; });
        root.addView(fab);

        setContentView(root);
        renderPage();
    }

    private void buildNav() {
        navBox.removeAllViews();
        navBox.addView(navItem(R.drawable.ic_list, L("列表", "List"), "list"), weight());
        navBox.addView(navItem(R.drawable.ic_calendar, L("今日", "Today"), "today"), weight());
        View spacer = new View(this);
        navBox.addView(spacer, new LinearLayout.LayoutParams(dp(84), dp(1)));
        navBox.addView(navItem(R.drawable.ic_book, L("知识库", "Knowledge"), "knowledge"), weight());
        navBox.addView(navItem(R.drawable.ic_user, L("我的", "Mine"), "mine"), weight());
    }

    private View navItem(int icon, String label, String p) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(0, dp(4), 0, dp(2));
        boolean sel = page.equals(p);
        ImageView iv = new ImageView(this);
        iv.setImageResource(icon);
        iv.setColorFilter(sel ? PRIMARY : MUTED);
        item.addView(iv, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView t = tv(label, 12, sel, sel ? PRIMARY : MUTED);
        t.setGravity(Gravity.CENTER);
        item.addView(t);
        item.setOnClickListener(v -> { page = p; renderPage(); });
        return item;
    }

    // ================= pages =================
    private void renderPage() {
        buildNav();
        content.removeAllViews();
        bannerBox = new LinearLayout(this);
        bannerBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(bannerBox);
        switch (page) {
            case "today": renderToday(); break;
            case "knowledge": renderKnowledge(); break;
            case "mine": renderMine(); break;
            default: renderListPage(); break;
        }
    }

    private void renderListPage() {
        // search
        LinearLayout searchCapsule = new LinearLayout(this);
        searchCapsule.setGravity(Gravity.CENTER_VERTICAL);
        searchCapsule.setPadding(dp(14), dp(2), dp(14), dp(2));
        searchCapsule.setBackground(rounded(SURFACE, 24, LINE));
        ImageView si = new ImageView(this);
        si.setImageResource(R.drawable.ic_search); si.setColorFilter(MUTED);
        searchCapsule.addView(si, new LinearLayout.LayoutParams(dp(20), dp(20)));
        searchBox = new EditText(this);
        searchBox.setHint(L("搜索标题、内容、标签", "Search title, content, tags"));
        searchBox.setTextSize(15); searchBox.setTextColor(INK); searchBox.setHintTextColor(MUTED);
        searchBox.setBackground(null); searchBox.setSingleLine(true);
        searchBox.setText(searchQ);
        searchBox.setSelection(searchQ.length());
        searchBox.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { searchQ = s.toString(); refreshList(); }
        });
        LinearLayout.LayoutParams sblp = weight(); sblp.setMargins(dp(8), 0, 0, 0);
        searchCapsule.addView(searchBox, sblp);
        content.addView(searchCapsule);

        chipRow = new LinearLayout(this);
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.addView(chipRow);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.setMargins(0, dp(12), 0, dp(4));
        hsv.setLayoutParams(hl);
        content.addView(hsv);
        buildChips();

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(listBox);
        refreshList();
    }

    private void buildChips() {
        if (chipRow == null) return;
        chipRow.removeAllViews();
        String[][] chips = {{"all", L("全部", "All")}, {"recent", L("最近", "Recent")}, {"note", L("笔记", "Notes")},
                {"task", L("任务", "Tasks")}, {"reminder", L("提醒", "Reminders")}, {"research", L("研究", "Research")}};
        for (String[] c : chips) {
            int n = c[0].equals("all") || c[0].equals("recent") ? db.listAll().size() : db.count(c[0]);
            chipRow.addView(chipView(c[1] + " " + n, chip.equals(c[0]), () -> { chip = c[0]; buildChips(); refreshList(); }));
        }
    }

    private List<Db.Item> currentItems() {
        List<Db.Item> base = db.filterAll(searchQ);
        List<Db.Item> out = new ArrayList<>();
        long weekAgo = System.currentTimeMillis() - 7L * 86400000L;
        for (Db.Item it : base) {
            if (chip.equals("all")) out.add(it);
            else if (chip.equals("recent")) { if (it.created >= weekAgo) out.add(it); }
            else if (it.type.equals(chip)) out.add(it);
        }
        return out;
    }

    private void refreshList() {
        if (listBox == null) return;
        listBox.removeAllViews();
        List<Db.Item> items = currentItems();
        if (items.isEmpty()) {
            listBox.addView(emptyState(
                    searchQ.trim().isEmpty() ? L("这里还没有内容", "Nothing here yet") : L("没搜到相关内容", "No matches"),
                    searchQ.trim().isEmpty() ? L("长按屏幕任意处说话，松开自动归类；也可以打字。", "Press and hold anywhere to talk, release to file it. Or type below.") : L("换个关键词试试。", "Try another keyword.")));
            return;
        }
        for (Db.Item it : items) listBox.addView(itemCard(it));
    }

    private void renderToday() {
        long now = System.currentTimeMillis();
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        long dayStart = c.getTimeInMillis(), dayEnd = dayStart + 86400000L;
        List<Db.Item> overdue = new ArrayList<>(), today = new ArrayList<>(), upcoming = new ArrayList<>(), recent = new ArrayList<>();
        for (Db.Item it : db.listAll()) {
            if (!it.done && it.dueAt > 0 && it.dueAt < now && (it.type.equals("task") || it.type.equals("reminder"))) overdue.add(it);
            else if (!it.done && it.dueAt >= dayStart && it.dueAt < dayEnd) today.add(it);
            else if (!it.done && it.dueAt >= dayEnd && (it.type.equals("task") || it.type.equals("reminder"))) upcoming.add(it);
            if (recent.size() < 5) recent.add(it);
        }
        addSection(L("逾期", "Overdue"), overdue, L("没有逾期的，很好。", "Nothing overdue. Nice."));
        addSection(L("今天", "Today"), today, L("今天没有到期事项。", "Nothing due today."));
        addSection(L("即将到来", "Upcoming"), upcoming, L("后面没有排期的任务/提醒。", "No scheduled tasks or reminders."));
        addSection(L("最近记录", "Recent"), recent, L("还没有记录，长按任意处说第一句。", "No records yet. Hold anywhere and say the first one."));
    }

    private void addSection(String title, List<Db.Item> items, String emptyHint) {
        TextView h = tv(title, 17, true, INK);
        h.setPadding(dp(2), dp(16), 0, dp(6));
        content.addView(h);
        if (items.isEmpty()) {
            TextView e = tv(emptyHint, 14, false, MUTED);
            e.setPadding(dp(2), 0, 0, dp(4));
            content.addView(e);
        } else for (Db.Item it : items) content.addView(itemCard(it));
    }

    private EditText askBox; private LinearLayout answerBox;
    private void renderKnowledge() {
        content.addView(sectionHint(L("问你的知识库", "Ask your knowledge"), L("只根据你记过的内容回答，带出处；没记过就直说没有。", "Answers only from your notes, with sources.")));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout capsule = new LinearLayout(this);
        capsule.setGravity(Gravity.CENTER_VERTICAL);
        capsule.setPadding(dp(16), dp(2), dp(6), dp(2));
        capsule.setBackground(rounded(SURFACE, 28, LINE));
        askBox = new EditText(this);
        askBox.setHint(L("我之前记过什么关于…", "What did I note about…"));
        askBox.setTextSize(15); askBox.setTextColor(INK); askBox.setHintTextColor(MUTED);
        askBox.setBackground(null); askBox.setSingleLine(true);
        capsule.addView(askBox, weight());
        capsule.addView(iconBtn(R.drawable.ic_send, PRIMARY, v -> answerQuery(askBox.getText().toString())));
        row.addView(capsule, weight());
        content.addView(row);
        answerBox = new LinearLayout(this);
        answerBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(answerBox);
        TextView h = tv(L("知识来源（笔记）", "Sources (notes)"), 17, true, INK);
        h.setPadding(dp(2), dp(18), 0, dp(6));
        content.addView(h);
        List<Db.Item> notes = db.list("note");
        if (notes.isEmpty()) content.addView(emptyState(L("还没有笔记", "No notes yet"), L("先说一句记下来，这里就会有可查的知识。", "Say something to note it down first.")));
        else for (Db.Item it : notes) content.addView(itemCard(it));
    }

    private void renderMine() {
        content.addView(sectionHint(L("我的", "Mine"), L("设置、语音方式与诊断都在这里。", "Settings, voice mode and diagnostics.")));
        // counts as tags
        LinearLayout tags = new LinearLayout(this);
        String[] lb = labels();
        for (int i = 0; i < TYPES.length; i++) tags.addView(tagPill(lb[i] + " " + db.count(TYPES[i]), catColor(TYPES[i])));
        content.addView(tags);

        LinearLayout langCard = panel();
        langCard.addView(tv(L("语言 / Language", "Language / 语言"), 16, true, INK));
        LinearLayout langRow = new LinearLayout(this);
        langRow.setPadding(0, dp(10), 0, dp(4));
        langRow.addView(chipView("中文", !en(), () -> { prefs.putLang("zh"); buildUi(); page = "mine"; renderPage(); }));
        langRow.addView(chipView("English", en(), () -> { prefs.putLang("en"); buildUi(); page = "mine"; renderPage(); }));
        langCard.addView(langRow);
        langCard.addView(tv(L("整页单语切换；已有笔记原文不翻译。中英文默认都用 Jev 判断录入类型。",
                "Whole UI switches language; existing notes stay as written. Both languages use Jev by default."),
                13, false, MUTED));
        content.addView(langCard);

        LinearLayout card = panel();
        card.addView(tv(L("语音方式", "Voice mode"), 16, true, INK));
        card.addView(tv(L("离线内置（默认）：不依赖系统语音引擎授权，首次启动稍慢。任何页面长按任意处说话，松开结束（打字/弹窗时不触发）。", "Built-in offline (default). Press and hold anywhere on any page to talk; release to finish. Not while typing or in dialogs."), 13, false, MUTED));
        LinearLayout modes = new LinearLayout(this);
        modes.setPadding(0, dp(10), 0, dp(4));
        String[][] ms = {{"offline", L("离线内置", "Offline")}, {"dialog", L("系统对话框", "System dialog")}, {"inline", L("内嵌识别", "Inline")}};
        for (String[] m : ms) {
            modes.addView(chipView(m[1], prefs.voiceMode().equals(m[0]),
                    () -> { prefs.putVoiceMode(m[0]); renderPage(); toast(L("语音方式：", "Voice mode: ") + m[1]); }));
        }
        card.addView(modes);
        card.addView(tv(L("识别模型：内置 X-ASR 中英混说+标点（约177MB，离线）。", "Model: built-in X-ASR zh-en with punctuation (~177MB, offline)."), 13, false, MUTED));
        EditText hwBox = field(L("热词（人名/项目名，空格分隔）", "Hotwords (names/projects, space separated)"), false);
        hwBox.setText(prefs.hotwords());
        card.addView(hwBox);
        card.addView(primaryBtn(L("保存热词", "Save hotwords"), v -> { prefs.putHotwords(hwBox.getText().toString().trim()); toast(L("热词已保存，下次说话生效", "Hotwords saved")); }));
        TextView diag = tv(voiceDiagnostics(), 13, false, MUTED);
        diag.setPadding(0, dp(8), 0, 0);
        card.addView(diag);
        content.addView(card);

        LinearLayout alarmCard = panel();
        alarmCard.addView(tv(L("提醒闹钟", "Reminder alarm"), 16, true, INK));
        boolean exactOk = Scheduler.canScheduleExact(this);
        alarmCard.addView(tv(exactOk
                ? L("精确闹钟已开启：提醒到点全屏响铃+震动，锁屏也会亮屏。", "Exact alarms on: reminders ring full-screen with vibration, even on the lock screen.")
                : L("精确闹钟未开启：提醒可能延迟。请开启后才会准点全屏响铃。", "Exact alarms off: reminders may be delayed. Turn it on for on-time full-screen ringing."),
                13, false, exactOk ? MUTED : DANGER));
        if (!exactOk) {
            TextView goExact = tv(L("去开启精确闹钟 ›", "Turn on exact alarms ›"), 15, true, PRIMARY);
            goExact.setPadding(dp(4), dp(12), dp(4), dp(4));
            goExact.setOnClickListener(v -> openExactAlarmSettings());
            alarmCard.addView(goExact);
        }
        if (Build.VERSION.SDK_INT >= 34 && !canUseFullScreenIntent()) {
            alarmCard.addView(tv(L("全屏闹钟权限未开启：到点可能只弹通知。", "Full-screen alarm permission off: may only show a notification."),
                    13, false, DANGER));
            TextView goFs = tv(L("去开启全屏闹钟 ›", "Turn on full-screen alarms ›"), 15, true, PRIMARY);
            goFs.setPadding(dp(4), dp(12), dp(4), dp(4));
            goFs.setOnClickListener(v -> openFullScreenSettings());
            alarmCard.addView(goFs);
        }
        alarmCard.addView(tv(L("小米手机另请在系统设置里允许本应用自启动、后台运行与锁屏通知，否则可能被系统拦下。",
                "On Xiaomi, also allow autostart, background running and lock-screen notifications in system settings."),
                13, false, MUTED));
        TextView testAlarm = primaryBtn(L("试响闹钟", "Test alarm"), v -> {
            Intent i = new Intent(this, AlarmActivity.class);
            i.putExtra("id", -1L);
            i.putExtra("title", L("试响闹钟", "Test alarm"));
            i.putExtra("test", true);
            startActivity(i);
        });
        LinearLayout.LayoutParams talp = new LinearLayout.LayoutParams(-1, -2);
        talp.setMargins(0, dp(12), 0, 0);
        testAlarm.setLayoutParams(talp);
        alarmCard.addView(testAlarm);
        content.addView(alarmCard);

        LinearLayout calCard = panel();
        calCard.addView(tv(L("自动同步日历", "Auto-sync calendar"), 16, true, INK));
        calCard.addView(tv(L("带明确时间的任务/日程自动写入手机日历（带到点提醒）；改期同步更新，删除/完成同步删除。提醒类走闹钟，不写日历。",
                "Timed tasks are written to the phone calendar with an at-time reminder; reschedule updates, delete/done removes. Reminders use the alarm, not the calendar."),
                13, false, MUTED));
        LinearLayout calRow = new LinearLayout(this);
        calRow.setPadding(0, dp(10), 0, dp(4));
        calRow.addView(chipView(L("开（默认）", "On (default)"), prefs.calendarSync(),
                () -> { prefs.putCalendarSync(true); renderPage(); }));
        calRow.addView(chipView(L("关", "Off"), !prefs.calendarSync(),
                () -> { prefs.putCalendarSync(false); renderPage(); }));
        calCard.addView(calRow);
        boolean calPerm = CalendarSync.hasPermission(this);
        calCard.addView(tv(calPerm
                ? L("日历权限已开启。", "Calendar permission granted.")
                : L("日历权限未开启：带时间的任务不会写入日历，会明示未同步。",
                        "Calendar permission off: timed tasks will not be written and will say so."),
                13, false, calPerm ? MUTED : DANGER));
        if (!calPerm) {
            TextView goCal = tv(L("去授权日历 ›", "Grant calendar permission ›"), 15, true, PRIMARY);
            goCal.setPadding(dp(4), dp(12), dp(4), dp(4));
            goCal.setOnClickListener(v -> requestPermissions(
                    new String[]{Manifest.permission.READ_CALENDAR,
                            Manifest.permission.WRITE_CALENDAR}, REQ_CALENDAR));
            calCard.addView(goCal);
        }
        content.addView(calCard);

        LinearLayout jevCard = panel();
        jevCard.addView(tv(L("Jev 判断（默认）", "Jev routing (default)"), 16, true, INK));
        jevCard.addView(tv(prefs.jevKey().isEmpty()
                ? L("未填 Jev key：自动回落本地规则。", "No Jev key: falls back to local rules.")
                : L("已填 Jev key，中英文都先用 Jev 判断，失败回落本地规则。", "Jev key saved. Both languages route via Jev first, local fallback on failure."),
                13, false, MUTED));
        EditText jevKey = field(L("Jev API key（只存手机本地加密）", "Jev API key (encrypted on device only)"), true);
        if (!prefs.jevKey().isEmpty()) jevKey.setText(prefs.jevKey());
        EditText jevModel = field(L("Jev 模型（默认 jev-latest）", "Jev model (default jev-latest)"), false); jevModel.setText(prefs.jevModel());
        jevCard.addView(jevKey); jevCard.addView(jevModel);
        jevCard.addView(tv(L("Jev 端点（key 是哪家发的就选哪家）", "Jev endpoint (match where your key was issued)"),
                13, false, MUTED));
        LinearLayout jevEndpointRow = new LinearLayout(this);
        jevEndpointRow.setPadding(0, dp(6), 0, dp(4));
        String[][] jevEndpoints = {
                {JevPolicy.ID_JEVMODEL, L("jevmodel.org（默认）", "jevmodel.org (default)")},
                {JevPolicy.ID_TYPESAFE, L("TypeSafe 官方", "TypeSafe official")}};
        for (String[] e : jevEndpoints) {
            jevEndpointRow.addView(chipView(e[1], prefs.jevEndpoint().equals(e[0]),
                    () -> { prefs.putJevEndpoint(e[0]); renderPage(); }));
        }
        jevCard.addView(jevEndpointRow);
        jevCard.addView(tv(L("模型默认 jev-latest；jevmodel 上钉版本（如 jev-1.14.0）可能返回付费错误。",
                "Model defaults to jev-latest; pinning a version (e.g. jev-1.14.0) may return a paid error on jevmodel."),
                12, false, MUTED));
        LinearLayout routerRow = new LinearLayout(this);
        routerRow.setPadding(0, dp(10), 0, dp(4));
        String[][] rms = {{"auto", L("自动", "Auto")}, {"jev", "Jev"}, {"local", L("本地规则", "Local")}, {"deepseek", "DeepSeek"}, {"coarena", "Coarena"}};
        for (String[] m : rms) {
            routerRow.addView(chipView(m[1], prefs.routerMode().equals(m[0]),
                    () -> { prefs.putRouterMode(m[0]); renderPage(); }));
        }
        HorizontalScrollView routerScroll = new HorizontalScrollView(this);
        routerScroll.setHorizontalScrollBarEnabled(false);
        routerScroll.addView(routerRow);
        jevCard.addView(routerScroll);
        jevCard.addView(primaryBtn(L("保存 Jev 设置", "Save Jev settings"), v -> {
            prefs.putJevKey(jevKey.getText().toString().trim());
            prefs.putJevModel(jevModel.getText().toString().trim());
            toast(L("已保存", "Saved")); renderPage();
        }));
        TextView jevTest = tv(L("测试 Jev 连接", "Test Jev connection"), 14, true, PRIMARY);
        jevTest.setPadding(dp(4), dp(12), dp(4), dp(4));
        jevTest.setOnClickListener(v -> {
            jevTest.setText(L("测试中…", "Testing…"));
            new Thread(() -> {
                String r = new Jev(prefs.jevEndpoint(), prefs.jevModel(), prefs.jevKey()).test(prefs.lang());
                runOnUiThread(() -> jevTest.setText(r));
            }).start();
        });
        jevCard.addView(jevTest);
        content.addView(jevCard);

        LinearLayout dsCard = panel();
        dsCard.addView(tv("DeepSeek", 16, true, INK));
        dsCard.addView(tv(prefs.apiKey().isEmpty()
                ? L("未填 key。研究提纲与带出处回答需要它。", "No key. Needed for research outlines and cited answers.")
                : L("已连接，可生成研究提纲、带出处回答。", "Connected for research outlines and cited answers."), 13, false, MUTED));
        EditText key = field(L("DeepSeek API key（只存手机本地加密）", "DeepSeek API key (encrypted on device only)"), true);
        if (!prefs.apiKey().isEmpty()) key.setText(prefs.apiKey());
        EditText base = field("Base URL", false); base.setText(prefs.baseUrl());
        EditText model = field(L("模型名", "Model"), false); model.setText(prefs.model());
        dsCard.addView(key); dsCard.addView(base); dsCard.addView(model);
        dsCard.addView(primaryBtn(L("保存", "Save"), v -> {
            prefs.putApiKey(key.getText().toString().trim());
            prefs.putBaseModel(base.getText().toString().trim(), model.getText().toString().trim());
            toast(L("已保存", "Saved")); renderPage();
        }));
        content.addView(dsCard);

        LinearLayout coCard = panel();
        coCard.addView(tv("Coarena", 16, true, INK));
        coCard.addView(tv(prefs.coarenaKey().isEmpty()
                ? L("未填 key。填后可在上方判断方式选 Coarena，研究/问答也能走它。key 只存手机本地加密。",
                    "No key. Add one to route via Coarena above; research and Q&A can use it too. Key stays encrypted on device.")
                : L("已填 key（掩码显示）。判断方式选 Coarena 时用它分类，失败回落本地规则。",
                    "Key saved (masked). Select Coarena above to classify with it; local fallback on failure."),
                13, false, MUTED));
        EditText coKey = field(L("Coarena API key（只存手机本地加密）", "Coarena API key (encrypted on device only)"), true);
        if (!prefs.coarenaKey().isEmpty()) coKey.setText(prefs.coarenaKey());
        EditText coModel = field(L("Coarena 模型（如 gpt-6-luna / deepseek-v4-1-flash-1017）",
                "Coarena model (e.g. gpt-6-luna / deepseek-v4-1-flash-1017)"), false);
        coModel.setText(prefs.coarenaModel());
        coCard.addView(coKey); coCard.addView(coModel);
        coCard.addView(primaryBtn(L("保存 Coarena 设置", "Save Coarena settings"), v -> {
            prefs.putCoarenaKey(coKey.getText().toString().trim());
            prefs.putCoarenaModel(coModel.getText().toString().trim());
            toast(L("已保存", "Saved")); renderPage();
        }));
        LinearLayout coActs = new LinearLayout(this);
        coActs.setGravity(Gravity.CENTER_VERTICAL);
        TextView coTest = tv(L("测试 Coarena 连接", "Test Coarena connection"), 14, true, PRIMARY);
        coTest.setPadding(dp(4), dp(12), dp(16), dp(4));
        coTest.setOnClickListener(v -> {
            coTest.setText(L("测试中…", "Testing…"));
            new Thread(() -> {
                String r = new Coarena(prefs.coarenaModel(), prefs.coarenaKey()).test(prefs.lang());
                runOnUiThread(() -> coTest.setText(r));
            }).start();
        });
        coActs.addView(coTest);
        if (!prefs.coarenaKey().isEmpty()) {
            TextView coDel = tv(L("清除 key", "Remove key"), 14, true, DANGER);
            coDel.setPadding(dp(4), dp(12), dp(4), dp(4));
            coDel.setOnClickListener(v -> {
                prefs.putCoarenaKey("");
                toast(L("Coarena key 已清除", "Coarena key removed")); renderPage();
            });
            coActs.addView(coDel);
        }
        coCard.addView(coActs);
        content.addView(coCard);

        LinearLayout benchCard = panel();
        benchCard.addView(tv(L("Jev 与任务处理专项测试", "Jev + task handling benchmark"), 16, true, INK));
        benchCard.addView(tv(L("28 题（中英各14，任务为重点）：一键对比 Jev / Coarena / 本地规则的准确率、逐题对错、置信度与耗时。无 key 的一路明示未测。",
                "28 cases (14 zh + 14 en, task-focused): compares Jev / Coarena / local rules on accuracy, per-case results, confidence and latency. Routes without a key show as untested."),
                13, false, MUTED));
        TextView benchOut = tv("", 12, false, INK);
        benchOut.setPadding(0, dp(10), 0, 0);
        benchOut.setVisibility(View.GONE);
        final String[] benchReport = {""};
        benchCard.addView(primaryBtn(L("运行专项测试", "Run benchmark"), v -> {
            benchOut.setVisibility(View.VISIBLE);
            benchOut.setText(L("测试中…（Jev/Coarena 逐题调用，请稍等）", "Running… (calling Jev/Coarena per case)"));
            new Thread(() -> {
                String rep = runBench();
                runOnUiThread(() -> { benchReport[0] = rep; benchOut.setText(rep); });
            }).start();
        }));
        TextView benchCopy = tv(L("复制结果", "Copy results"), 14, true, PRIMARY);
        benchCopy.setPadding(dp(4), dp(12), dp(4), dp(4));
        benchCopy.setOnClickListener(v -> {
            if (benchReport[0].isEmpty()) { toast(L("先运行测试", "Run the benchmark first")); return; }
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("bench", benchReport[0]));
            toast(L("结果已复制，可粘贴发回", "Results copied"));
        });
        benchCard.addView(benchCopy);
        benchCard.addView(benchOut);
        content.addView(benchCard);

        LinearLayout timeBenchCard = panel();
        timeBenchCard.addView(tv(L("时间识别专项测试", "Time recognition benchmark"), 16, true, INK));
        timeBenchCard.addView(tv(L("28 题（中英各14，固定基准 2026-12-04 周五 10:00 上海）：逐题核对识别到的时间，显示准确率与期望/实际。",
                "28 cases (14 zh + 14 en, baseline Fri 2026-12-04 10:00 Shanghai): checks each recognized time with expected vs actual."),
                13, false, MUTED));
        TextView timeBenchOut = tv("", 12, false, INK);
        timeBenchOut.setPadding(0, dp(10), 0, 0);
        timeBenchOut.setVisibility(View.GONE);
        timeBenchCard.addView(primaryBtn(L("运行时间测试", "Run time benchmark"), v -> {
            timeBenchOut.setVisibility(View.VISIBLE);
            timeBenchOut.setText(TimeBench.report(en()));
        }));
        timeBenchCard.addView(timeBenchOut);
        content.addView(timeBenchCard);

        LinearLayout about = panel();
        about.addView(tv(L("关于", "About"), 16, true, INK));
        about.addView(tv(L("笔记助理 v10.0 · 任何页面长按任意处说话、松开结束；识别消息中的时间，提醒自动排闹钟、带时间的任务自动写日历。",
                "Note Assistant v10.0 · Hold anywhere to talk. Times are recognized; reminders auto-set alarms, timed tasks auto-write to calendar."), 13, false, MUTED));
        content.addView(about);
    }

    // ================= cards / detail =================
    private View itemCard(Db.Item it) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setPadding(dp(14), dp(14), dp(10), dp(14));
        card.setBackground(rounded(SURFACE, 16, LINE));
        card.setElevation(dp(1));
        card.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));

        // category color bar
        View bar = new View(this);
        GradientDrawable bd = new GradientDrawable();
        bd.setColor(catColor(it.type)); bd.setCornerRadius(dp(2));
        bar.setBackground(bd);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(4), -1);
        blp.setMargins(0, dp(2), dp(12), dp(2));
        card.addView(bar, blp);

        // check toggle for task/reminder/research
        if (it.type.equals("task") || it.type.equals("reminder") || it.type.equals("research")) {
            ImageButton chk = new ImageButton(this);
            chk.setImageResource(R.drawable.ic_task);
            chk.setColorFilter(it.done ? PRIMARY : MUTED);
            chk.setBackground(null);
            chk.setPadding(dp(2), dp(2), dp(2), dp(2));
            chk.setOnClickListener(v -> toggleDone(it));
            card.addView(chk, new LinearLayout.LayoutParams(dp(36), dp(36)));
        } else {
            ImageView iv = new ImageView(this);
            iv.setImageResource(catIcon(it.type));
            iv.setColorFilter(catColor(it.type));
            iv.setPadding(dp(6), dp(6), dp(6), dp(6));
            card.addView(iv, new LinearLayout.LayoutParams(dp(36), dp(36)));
        }

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        TextView title = tv(it.title, 16, true, it.done ? MUTED : INK);
        if (it.done) title.setPaintFlags(title.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        mid.addView(title);
        if (it.body != null && !it.body.equals(it.title) && !it.body.trim().isEmpty()) {
            TextView sum = tv(it.body.trim(), 14, false, MUTED);
            sum.setMaxLines(2);
            sum.setEllipsize(android.text.TextUtils.TruncateAt.END);
            sum.setPadding(0, dp(3), 0, 0);
            mid.addView(sum);
        }
        LinearLayout meta = new LinearLayout(this);
        meta.setPadding(0, dp(8), 0, 0);
        meta.addView(tagPill(labelOf(it.type), catColor(it.type)));
        if (it.pinned) meta.addView(tagPill(L("置顶", "Pinned"), PRIMARY));
        if (it.tags != null && !it.tags.trim().isEmpty())
            for (String tg : it.tags.trim().split("\\s+")) meta.addView(tagPill(tg, MUTED));
        if (it.type.equals("reminder") && !it.done && it.dueAt > System.currentTimeMillis())
            meta.addView(tagPill(alarmPill(it.dueAt), catColor("reminder")));
        if (it.type.equals("task") && !it.done && it.eventId > 0)
            meta.addView(tagPill(L("日历 ", "Calendar ") + hm(it.dueAt), catColor("task")));
        TextView time = tv(it.dueAt > 0 ? dueLabel(it.dueAt, it.done) : relTime(it.created), 12, false,
                it.dueAt > 0 && !it.done && it.dueAt < System.currentTimeMillis() ? DANGER : MUTED);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.setMargins(dp(4), dp(3), 0, 0);
        meta.addView(time, tlp);
        mid.addView(meta);
        card.addView(mid, weight());

        if (it.type.equals("reminder") || it.type.equals("task")) {
            card.addView(iconBtn(R.drawable.ic_clock, MUTED, v -> rescheduleDialog(it)));
        }

        // left-swipe actions revealed on the right: mark / details / delete
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        String markLabel = it.type.equals("note")
                ? (it.pinned ? L("取消置顶", "Unpin") : L("置顶", "Pin"))
                : (it.done ? L("取消完成", "Undo") : L("完成", "Done"));
        actions.addView(swipeActionBtn(R.drawable.ic_check, markLabel, PRIMARY_DARK,
                v -> { closeOpenSwipe(); toggleMark(it); }));
        actions.addView(swipeActionBtn(R.drawable.ic_edit, L("详情", "Details"), Color.rgb(71, 85, 105),
                v -> { closeOpenSwipe(); showDetail(it.id); }));
        actions.addView(swipeActionBtn(R.drawable.ic_trash, L("删除", "Delete"), DANGER,
                v -> { closeOpenSwipe(); deleteWithUndo(it); }));

        SwipeCardLayout wrap = new SwipeCardLayout(it, card, actions, dp(192));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2);
        wlp.setMargins(0, dp(5), 0, dp(5));
        wrap.setLayoutParams(wlp);
        card.setOnClickListener(v -> {
            if (wrap.isOpen()) wrap.animateClose();
            else showDetail(it.id);
        });
        return wrap;
    }

    private void toggleDone(Db.Item it) {
        boolean nowDone = !it.done;
        db.setDone(it.id, nowDone);
        if (nowDone) unarrangeItem(it.id, it.eventId);
        else {
            String msg = arrangeItem(it.id, it.type, it.title, it.body, it.dueAt, it.eventId, false);
            if (!msg.isEmpty()) toast(msg);
        }
        refreshCurrent();
    }

    /** Swipe "mark": notes pin/unpin, task/reminder/research toggle done. */
    private void toggleMark(Db.Item it) {
        if (it.type.equals("note")) {
            db.setPinned(it.id, !it.pinned);
            toast(it.pinned ? L("已取消置顶", "Unpinned") : L("已置顶", "Pinned"));
            refreshCurrent();
        } else {
            toggleDone(it);
        }
    }

    private View swipeActionBtn(int icon, String label, int bg, View.OnClickListener l) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundColor(bg);
        ImageView iv = new ImageView(this);
        iv.setImageResource(icon);
        iv.setColorFilter(Color.WHITE);
        b.addView(iv, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView t = tv(label, 12, true, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(2), dp(3), dp(2), 0);
        b.addView(t);
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(64), -1));
        return b;
    }

    private void closeOpenSwipe() {
        if (openSwipe != null) openSwipe.animateClose();
    }

    /**
     * Card container with left-swipe actions behind the right edge.
     * Gesture decisions live in SwipeGesture (unit tested); this view
     * only wires touch events, translation and single-open behaviour.
     * Horizontal-dominant moves intercept (cancelling child press and
     * press-and-hold arming); vertical moves pass to the ScrollView;
     * taps pass to the card; while hold-recording, swipe never starts.
     */
    private class SwipeCardLayout extends FrameLayout {
        final Db.Item item;
        final View fg;
        final View actions;
        final int openWidth;
        final SwipeGesture gesture;
        boolean locked;

        SwipeCardLayout(Db.Item item, View fg, View actions, int openWidth) {
            super(MainActivity.this);
            this.item = item; this.fg = fg; this.actions = actions;
            this.openWidth = openWidth;
            this.gesture = new SwipeGesture(dp(10), openWidth);
            addView(actions);
            addView(fg);
        }

        boolean isOpen() { return gesture.isOpenState(); }

        void animateClose() {
            gesture.forceClose();
            swipeCoord.onClosed(item.id);
            if (openSwipe == this) openSwipe = null;
            fg.animate().translationX(0).setDuration(180).start();
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            fg.measure(wSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int w = fg.getMeasuredWidth(), h = fg.getMeasuredHeight();
            actions.measure(MeasureSpec.makeMeasureSpec(openWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            setMeasuredDimension(w, h);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l, h = b - t;
            actions.layout(w - openWidth, 0, w, h);
            fg.layout(0, 0, w, h);
            fg.setTranslationX(gesture.offset());
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
            return feed(ev);
        }

        @Override public boolean onTouchEvent(MotionEvent ev) {
            feed(ev);
            return true;
        }

        /** Returns true when the swipe owns this event. */
        private boolean feed(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    locked = false;
                    gesture.onDown(ev.getX(), ev.getY(), fg.getTranslationX(), holdActive);
                    return false; // taps/buttons/scroll proceed unless swipe locks
                case MotionEvent.ACTION_MOVE: {
                    SwipeGesture.Result r = gesture.onMove(ev.getX(), ev.getY());
                    if (r == SwipeGesture.Result.INTERCEPT) {
                        if (!locked) {
                            locked = true;
                            // swipe wins over press-and-hold arming
                            if (!holdActive) {
                                ui.removeCallbacks(holdTrigger);
                                holdGesture.reset();
                            }
                            // single-open: close whichever card was open
                            if (openSwipe != null && openSwipe != this) openSwipe.animateClose();
                            swipeCoord.onSwipeStart(item.id);
                            openSwipe = this;
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        fg.animate().cancel();
                        fg.setTranslationX(gesture.offset());
                        return true;
                    }
                    return locked;
                }
                case MotionEvent.ACTION_UP: {
                    boolean wasSwiping = gesture.isSwiping();
                    SwipeGesture.Result r = gesture.onUp();
                    if (wasSwiping) {
                        fg.animate().translationX(gesture.offset()).setDuration(180).start();
                        if (r == SwipeGesture.Result.OPEN) {
                            openSwipe = this;
                        } else {
                            swipeCoord.onClosed(item.id);
                            if (openSwipe == this) openSwipe = null;
                        }
                        locked = false;
                        return true;
                    }
                    return false;
                }
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN: {
                    boolean wasSwiping = gesture.isSwiping();
                    gesture.onCancel();
                    if (wasSwiping) {
                        fg.animate().translationX(gesture.offset()).setDuration(180).start();
                        if (!gesture.isOpenState()) {
                            swipeCoord.onClosed(item.id);
                            if (openSwipe == this) openSwipe = null;
                        }
                        locked = false;
                        return true;
                    }
                    return false;
                }
                default:
                    return locked;
            }
        }
    }

    private void refreshCurrent() {
        if (page.equals("list")) { buildChips(); refreshList(); }
        else renderPage();
    }

    private void showDetail(long id) {
        Db.Item it = db.get(id);
        if (it == null) return;
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(8));
        sv.addView(box);

        LinearLayout headRow = new LinearLayout(this);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        headRow.addView(tagPill(labelOf(it.type), catColor(it.type)));
        TextView meta = tv(relTime(it.created) + (it.dueAt > 0 ? " · " + dueLabel(it.dueAt, it.done) : ""), 13, false, MUTED);
        headRow.addView(meta);
        box.addView(headRow);

        box.addView(fieldLabel("标题"));
        EditText title = field("", false); title.setText(it.title); title.setSingleLine(false);
        box.addView(title);
        box.addView(fieldLabel("原文"));
        TextView orig = tv(it.body == null ? "" : it.body, 15, false, INK);
        orig.setPadding(dp(12), dp(10), dp(12), dp(10));
        orig.setBackground(rounded(CHIP_BG, 12, LINE));
        box.addView(orig);
        box.addView(fieldLabel("AI 整理 / 内容（可编辑）"));
        EditText body = field("", false);
        body.setText(it.body); body.setMinLines(3); body.setGravity(Gravity.TOP);
        box.addView(body);
        box.addView(fieldLabel("标签（空格分隔）"));
        EditText tags = field("", false); tags.setText(it.tags == null ? "" : it.tags);
        box.addView(tags);

        box.addView(fieldLabel("类别"));
        final String[] selType = {it.type};
        LinearLayout typeRow = new LinearLayout(this);
        Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            typeRow.removeAllViews();
            for (int i = 0; i < TYPES.length; i++) {
                final String t = TYPES[i];
                typeRow.addView(chipView(labels()[i], selType[0].equals(t), () -> { selType[0] = t; rebuild[0].run(); }));
            }
        };
        rebuild[0].run();
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.addView(typeRow);
        box.addView(hsv);

        String detailTime = timeLine(it.timeText, it.timeKind, it.timeFlags, it.dueAt, it.type);
        if (!detailTime.isEmpty()) {
            TextView dtv = tv(detailTime, 13, false, MUTED);
            dtv.setPadding(0, dp(12), 0, 0);
            box.addView(dtv);
        }
        String arrangeStatus = it.done ? ""
                : it.type.equals("reminder") && it.dueAt > System.currentTimeMillis()
                        ? alarmToast(it.dueAt, Scheduler.canScheduleExact(this)
                                ? Scheduler.EXACT : Scheduler.INEXACT)
                : it.type.equals("task") && it.eventId > 0
                        ? L("日程已写入日历 ", "Added to calendar ") + fmt(it.dueAt)
                : it.type.equals("task") && it.dueAt > System.currentTimeMillis()
                        ? L("日历未同步", "Calendar not synced") : "";
        if (!arrangeStatus.isEmpty()) {
            TextView asv = tv(arrangeStatus, 13, false, MUTED);
            asv.setPadding(0, dp(4), 0, 0);
            box.addView(asv);
        }
        final long[] due = {it.dueAt};
        TextView dueText = tv(due[0] > 0 ? "时间：" + fmt(due[0]) : "未设时间", 14, false, MUTED);
        dueText.setPadding(0, dp(12), 0, dp(4));
        box.addView(dueText);
        LinearLayout dueRow = new LinearLayout(this);
        dueRow.addView(chipView("1小时后", false, () -> { due[0] = System.currentTimeMillis() + 3600000L; dueText.setText("时间：" + fmt(due[0])); }));
        dueRow.addView(chipView("明天9点", false, () -> { due[0] = tomorrow9(); dueText.setText("时间：" + fmt(due[0])); }));
        dueRow.addView(chipView("下周一9点", false, () -> { due[0] = nextMonday9(); dueText.setText("时间：" + fmt(due[0])); }));
        dueRow.addView(chipView("清除", false, () -> { due[0] = 0; dueText.setText("未设时间"); }));
        HorizontalScrollView dhsv = new HorizontalScrollView(this);
        dhsv.setHorizontalScrollBarEnabled(false);
        dhsv.addView(dueRow);
        box.addView(dhsv);

        AlertDialog dlg = new AlertDialog.Builder(this).setView(sv).create();
        installHoldOnDialog(dlg);
        LinearLayout acts = new LinearLayout(this);
        acts.setPadding(0, dp(16), 0, dp(8));
        TextView del = tv("删除", 15, true, DANGER);
        del.setPadding(dp(8), dp(10), dp(16), dp(10));
        del.setOnClickListener(v -> { dlg.dismiss(); deleteWithUndo(it); });
        acts.addView(del);
        acts.addView(new View(this), weight());
        acts.addView(primaryBtn("保存", v -> {
            db.update(it.id, selType[0], title.getText().toString().trim(),
                    body.getText().toString(), tags.getText().toString().trim(), due[0]);
            String msg = arrangeItem(it.id, selType[0], title.getText().toString().trim(),
                    body.getText().toString(), due[0], it.eventId, it.done);
            dlg.dismiss();
            toast(msg.isEmpty() ? L("已保存", "Saved") : msg);
            refreshCurrent();
        }));
        box.addView(acts);
        dlg.show();
    }

    private void deleteWithUndo(Db.Item it) {
        unarrangeItem(it.id, it.eventId);
        db.delete(it.id);
        refreshCurrent();
        showUndoBar("已删除「" + it.title + "」", () -> {
            long newId = db.restore(it);
            if (!it.done) arrangeItem(newId, it.type, it.title, it.body, it.dueAt, 0, false);
            refreshCurrent();
        });
    }

    private LinearLayout undoBar;
    private void showUndoBar(String msg, Runnable undo) {
        if (undoBar != null) root.removeView(undoBar);
        undoBar = new LinearLayout(this);
        undoBar.setGravity(Gravity.CENTER_VERTICAL);
        undoBar.setPadding(dp(16), dp(12), dp(8), dp(12));
        undoBar.setBackground(rounded(dark ? Color.rgb(38, 48, 56) : Color.rgb(31, 41, 51), 14, 0));
        undoBar.setElevation(dp(12));
        TextView t = tv(msg, 14, false, Color.WHITE);
        t.setMaxLines(1); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        undoBar.addView(t, weight());
        TextView u = tv("撤销", 15, true, Color.rgb(94, 234, 212));
        u.setPadding(dp(14), dp(6), dp(14), dp(6));
        u.setOnClickListener(v -> { undo.run(); root.removeView(undoBar); undoBar = null; });
        undoBar.addView(u);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2);
        lp.gravity = Gravity.BOTTOM;
        lp.setMargins(dp(16), 0, dp(16), dp(128));
        undoBar.setLayoutParams(lp);
        root.addView(undoBar);
        final LinearLayout bar = undoBar;
        ui.postDelayed(() -> { if (undoBar == bar) { root.removeView(bar); undoBar = null; } }, 6000);
    }

    private void rescheduleDialog(Db.Item it) {
        String[] opts = {"推迟 1 小时", "明天 9:00", "下周一 9:00", "清除时间"};
        new AlertDialog.Builder(this).setTitle("改期：" + it.title)
                .setItems(opts, (d, w) -> {
                    long due = w == 0 ? System.currentTimeMillis() + 3600000L
                            : w == 1 ? tomorrow9() : w == 2 ? nextMonday9() : 0;
                    db.update(it.id, it.type, it.title, it.body, it.tags, due);
                    String msg = arrangeItem(it.id, it.type, it.title, it.body, due, it.eventId, it.done);
                    toast(msg.isEmpty()
                            ? (due > 0 ? "已改到 " + fmt(due) : "已清除时间") : msg);
                    refreshCurrent();
                }).setNegativeButton("取消", null).show();
    }

    private long tomorrow9() {
        Calendar c = Calendar.getInstance();
        c.add(Calendar.DAY_OF_YEAR, 1);
        c.set(Calendar.HOUR_OF_DAY, 9); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
    private long nextMonday9() {
        Calendar c = Calendar.getInstance();
        int diff = (Calendar.MONDAY - c.get(Calendar.DAY_OF_WEEK) + 7) % 7;
        if (diff == 0) diff = 7;
        c.add(Calendar.DAY_OF_YEAR, diff);
        c.set(Calendar.HOUR_OF_DAY, 9); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }


    // ================= press-and-hold anywhere to talk (v7) =================
    // Any page, any area (top/bottom included): hold ~300ms to record,
    // release to stop and file. Short taps, scrolls and button taps pass
    // through untouched. Not armed while typing in a focused text field,
    // while another recording runs, or in dialogs (detail view excepted:
    // it forwards touches here; other dialogs never reach this activity).
    @Override public boolean dispatchTouchEvent(MotionEvent ev) {
        // tap outside the open swipe card closes it
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && openSwipe != null) {
            int[] loc = new int[2];
            openSwipe.getLocationOnScreen(loc);
            float x = ev.getRawX(), y = ev.getRawY();
            if (x < loc[0] || x > loc[0] + openSwipe.getWidth()
                    || y < loc[1] || y > loc[1] + openSwipe.getHeight()) {
                swipeCoord.tapElsewhere();
                closeOpenSwipe();
            }
        }
        if (handleHoldTouch(ev, false)) return true;
        return super.dispatchTouchEvent(ev);
    }

    /** Returns true when the event was consumed by the hold gesture. */
    private boolean handleHoldTouch(MotionEvent ev, boolean fromDetail) {
        if (root == null) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                boolean eligible = !offlineListening && !listening && !starting
                        && !isTypingOrTextField(ev, fromDetail);
                if (holdGesture.onDown(ev.getX(), ev.getY(), System.currentTimeMillis(), eligible)) {
                    holdDownX = ev.getX(); holdDownY = ev.getY(); holdDownTime = ev.getDownTime();
                    holdFromDetail = fromDetail;
                    ui.postDelayed(holdTrigger, 300);
                }
                return false; // let the tap/scroll proceed unless the hold fires
            }
            case MotionEvent.ACTION_POINTER_DOWN: {
                ui.removeCallbacks(holdTrigger);
                if (holdGesture.onPointerDown() == HoldGesture.Action.STOP) {
                    endHoldVoice();
                    return true;
                }
                return holdActive;
            }
            case MotionEvent.ACTION_MOVE:
                if (holdActive) return true; // gesture locked while recording
                holdGesture.onMove(ev.getX(), ev.getY());
                if (!holdGesture.isArmed()) ui.removeCallbacks(holdTrigger);
                return false;
            case MotionEvent.ACTION_POINTER_UP:
                ui.removeCallbacks(holdTrigger);
                if (holdGesture.onPointerUp() == HoldGesture.Action.STOP) {
                    endHoldVoice();
                    return true;
                }
                return holdActive;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                ui.removeCallbacks(holdTrigger);
                HoldGesture.Action a = ev.getActionMasked() == MotionEvent.ACTION_UP
                        ? holdGesture.onUp() : holdGesture.onCancel();
                if (a == HoldGesture.Action.STOP) {
                    endHoldVoice();
                    return true; // swallow release so no click fires
                }
                return false;
            }
            default:
                return holdActive;
        }
    }

    private boolean isTypingOrTextField(MotionEvent ev, boolean fromDetail) {
        View focus = getCurrentFocus();
        if (focus instanceof EditText && focus.hasFocus()) return true;
        if (fromDetail && detailWindow != null) {
            View df = detailWindow.getDecorView().findFocus();
            if (df instanceof EditText) return true;
        }
        View decor = fromDetail && detailWindow != null ? detailWindow.getDecorView() : root;
        return decor != null && hitEditText(decor, ev.getRawX(), ev.getRawY());
    }

    private boolean hitEditText(View v, float rawX, float rawY) {
        if (v.getVisibility() != View.VISIBLE) return false;
        if (v instanceof EditText) {
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            return rawX >= loc[0] && rawX <= loc[0] + v.getWidth()
                    && rawY >= loc[1] && rawY <= loc[1] + v.getHeight();
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                if (hitEditText(g.getChildAt(i), rawX, rawY)) return true;
        }
        return false;
    }

    private Window detailWindow;
    private boolean lastExactOk = true, lastFullScreenOk = true;

    /** Detail view is a dialog: forward its touches to the hold gesture. */
    private void installHoldOnDialog(AlertDialog dlg) {
        dlg.setOnShowListener(d -> {
            Window w = dlg.getWindow();
            if (w == null) return;
            detailWindow = w;
            final Window.Callback orig = w.getCallback();
            detailOrigCallback = orig;
            w.setCallback(new Window.Callback() {
                public boolean dispatchKeyEvent(KeyEvent e) { return orig.dispatchKeyEvent(e); }
                public boolean dispatchKeyShortcutEvent(KeyEvent e) { return orig.dispatchKeyShortcutEvent(e); }
                public boolean dispatchTouchEvent(MotionEvent e) {
                    if (handleHoldTouch(e, true)) return true;
                    return orig.dispatchTouchEvent(e);
                }
                public boolean dispatchTrackballEvent(MotionEvent e) { return orig.dispatchTrackballEvent(e); }
                public boolean dispatchGenericMotionEvent(MotionEvent e) { return orig.dispatchGenericMotionEvent(e); }
                public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent e) { return orig.dispatchPopulateAccessibilityEvent(e); }
                public View onCreatePanelView(int f) { return orig.onCreatePanelView(f); }
                public boolean onCreatePanelMenu(int f, Menu m) { return orig.onCreatePanelMenu(f, m); }
                public boolean onPreparePanel(int f, View v, Menu m) { return orig.onPreparePanel(f, v, m); }
                public boolean onMenuOpened(int f, Menu m) { return orig.onMenuOpened(f, m); }
                public boolean onMenuItemSelected(int f, MenuItem m) { return orig.onMenuItemSelected(f, m); }
                public void onWindowAttributesChanged(WindowManager.LayoutParams a) { orig.onWindowAttributesChanged(a); }
                public void onContentChanged() { orig.onContentChanged(); }
                public void onWindowFocusChanged(boolean has) { orig.onWindowFocusChanged(has); }
                public void onAttachedToWindow() { orig.onAttachedToWindow(); }
                public void onDetachedFromWindow() { orig.onDetachedFromWindow(); }
                public void onPanelClosed(int f, Menu m) { orig.onPanelClosed(f, m); }
                public boolean onSearchRequested() { return orig.onSearchRequested(); }
                public boolean onSearchRequested(SearchEvent e) { return orig.onSearchRequested(e); }
                public ActionMode onWindowStartingActionMode(ActionMode.Callback c) { return orig.onWindowStartingActionMode(c); }
                public ActionMode onWindowStartingActionMode(ActionMode.Callback c, int t) { return orig.onWindowStartingActionMode(c, t); }
                public void onActionModeStarted(ActionMode m) { orig.onActionModeStarted(m); }
                public void onActionModeFinished(ActionMode m) { orig.onActionModeFinished(m); }
            });
        });
        dlg.setOnDismissListener(d -> {
            ui.removeCallbacks(holdTrigger);
            if (holdActive) endHoldVoice();
            holdGesture.reset();
            detailWindow = null;
            detailOrigCallback = null;
        });
    }

    // ================= reminder alarm helpers =================
    private String hm(long t) {
        return new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(t));
    }
    private String alarmPill(long due) {
        return Scheduler.canScheduleExact(this)
                ? L("闹钟 ", "Alarm ") + hm(due)
                : L("闹钟 ", "Alarm ") + hm(due) + L("·可能延迟", "·may delay");
    }
    private String alarmToast(long due, int result) {
        return result == Scheduler.EXACT
                ? L("闹钟已安排 ", "Alarm set for ") + fmt(due)
                : L("闹钟已安排 ", "Alarm set for ") + fmt(due)
                        + L("（未开精确闹钟，可能延迟）", " (exact alarms off, may be delayed)");
    }
    private boolean canUseFullScreenIntent() {
        if (Build.VERSION.SDK_INT < 34) return true;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        return nm != null && nm.canUseFullScreenIntent();
    }
    private void openExactAlarmSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) {}
        }
    }
    private void openFullScreenSettings() {
        try {
            Intent i = new Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT",
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) {}
        }
    }
    private void maybeGuideExactAlarm() {
        if (Scheduler.canScheduleExact(this)) return;
        new AlertDialog.Builder(this)
                .setTitle(L("开启精确闹钟", "Turn on exact alarms"))
                .setMessage(L("提醒已安排，但系统未允许精确闹钟，到点可能延迟。开启后才会准点全屏响铃（小米机型请在设置里允许「闹钟和提醒」）。",
                        "Reminder set, but exact alarms are not allowed, so it may ring late. Turn it on for on-time full-screen ringing."))
                .setPositiveButton(L("去开启", "Open settings"), (d, w) -> openExactAlarmSettings())
                .setNegativeButton(L("以后再说", "Later"), null)
                .show();
    }

    private void startHoldVoice() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            hideHoldOverlay(); holdActive = false; holdGesture.reset();
            showVoiceBar(L("需要麦克风权限，正在申请…", "Microphone permission needed…"), "");
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        if (offlineListening || listening || starting) return;
        startOffline(); // always the built-in offline engine for hold-to-talk
    }

    private void endHoldVoice() {
        holdActive = false;
        holdGesture.reset();
        hideHoldOverlay();
        if (offlineListening && offlineAsr != null) {
            offlineAsr.stop(); // flush + final transcript -> submit()
            showVoiceBar(L("正在整理…", "Filing…"), transcriptText.getText().toString());
        }
    }

    private void showHoldOverlay() {
        hideHoldOverlay();
        holdOverlay = new FrameLayout(this);
        holdOverlay.setBackgroundColor(Color.argb(165, 8, 14, 16));
        holdOverlay.setClickable(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(32), dp(28), dp(32), dp(28));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-1, -2);
        blp.gravity = Gravity.CENTER;
        blp.setMargins(dp(28), 0, dp(28), 0);
        box.setLayoutParams(blp);
        holdWave = new WaveView();
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(dp(180), dp(56));
        wlp.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(holdWave, wlp);
        holdTimer = tv("0:00", 30, true, Color.WHITE);
        holdTimer.setGravity(Gravity.CENTER);
        holdTimer.setPadding(0, dp(14), 0, dp(6));
        box.addView(holdTimer);
        holdTranscript = tv("", 17, false, Color.WHITE);
        holdTranscript.setGravity(Gravity.CENTER);
        holdTranscript.setMinLines(2);
        box.addView(holdTranscript);
        holdHint = tv(L("松开结束", "Release to finish"), 15, true, Color.rgb(94, 234, 212));
        holdHint.setGravity(Gravity.CENTER);
        holdHint.setPadding(0, dp(14), 0, 0);
        box.addView(holdHint);
        holdOverlay.addView(box);
        ViewGroup overlayParent = holdFromDetail && detailWindow != null
                ? (ViewGroup) detailWindow.getDecorView() : root;
        overlayParent.addView(holdOverlay, new FrameLayout.LayoutParams(-1, -1));
        holdStartedAt = System.currentTimeMillis();
        ui.removeCallbacks(holdTick);
        ui.post(holdTick);
    }

    private void hideHoldOverlay() {
        ui.removeCallbacks(holdTick);
        if (holdOverlay != null && holdOverlay.getParent() instanceof ViewGroup)
            ((ViewGroup) holdOverlay.getParent()).removeView(holdOverlay);
        holdOverlay = null; holdWave = null; holdTimer = null; holdTranscript = null; holdHint = null;
    }

    // ================= voice =================
    private void toggleVoice() {
        if (offlineListening) { if (offlineAsr != null) offlineAsr.stop(); showVoiceBar("正在整理…", transcriptText.getText().toString()); return; }
        if (listening || starting) { stopInline(); return; }
        startVoiceFlow(false);
    }

    private void startVoiceFlow(boolean forceInline) {
        long now = System.currentTimeMillis();
        if (now - lastVoiceTap < 700) return; // debounce double taps
        lastVoiceTap = now;
        if (listening || starting) return;
        forceInlineOnce = forceInline;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showVoiceBar("需要麦克风权限，正在申请…", "");
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        dispatchVoice();
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_MIC) {
            if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) dispatchVoice();
            else voiceFailed("没拿到麦克风权限。请在系统设置里允许本应用使用麦克风，或点下方输入框、用键盘麦克风键说话。");
        }
        if (req == REQ_CALENDAR) {
            boolean granted = grants.length > 0;
            for (int g : grants) if (g != PackageManager.PERMISSION_GRANTED) granted = false;
            long pid = pendingCalendarItemId;
            pendingCalendarItemId = 0;
            if (granted && pid > 0) {
                Db.Item it = db.get(pid);
                if (it != null) {
                    String msg = arrangeItem(it.id, it.type, it.title, it.body, it.dueAt, it.eventId, it.done);
                    toast(msg.isEmpty() ? L("日历已同步", "Calendar synced") : msg);
                    refreshCurrent();
                }
            } else if (!granted) {
                toast(L("日历未同步：未授权日历权限", "Calendar not synced: permission denied"));
            }
        }
    }

    private void dispatchVoice() {
        String mode = prefs.voiceMode();
        if (mode.equals("dialog")) startDialog();
        else if (mode.equals("inline") || forceInlineOnce && mode.equals("system")) startInline();
        else startOffline(); // offline (default) / auto: built-in, no system engine auth
        forceInlineOnce = false;
    }

    private void startOffline() {
        if (offlineAsr == null) offlineAsr = new OfflineAsr(this);
        String hw = prefs.hotwords().trim();
        if (!hw.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String w : hw.split("[\\s,，、;；]+")) if (!w.isEmpty()) sb.append(w).append(" :2.0\n");
            offlineAsr.setHotwords(sb.toString());
        } else offlineAsr.setHotwords("");
        offlineListening = true;
        setListeningUi(true);
        showVoiceBar(L("正在启动离线语音…（首次稍慢）", "Starting offline voice… (first time is slower)"), "");
        offlineAsr.start(new OfflineAsr.Callback() {
            public void onReady() {
                ui.post(() -> showVoiceBar(holdActive
                        ? L("正在听…松开结束", "Listening… release to finish")
                        : L("正在听…说完停顿或点麦克风停止", "Listening… pause or tap mic to stop"), ""));
            }
            public void onPartial(String text, float level) {
                ui.post(() -> {
                    if (wave != null) wave.setLevel(level * 10f - 2f);
                    if (holdWave != null) holdWave.setLevel(level * 10f - 2f);
                    if (text != null && !text.isEmpty()) {
                        transcriptText.setText(text);
                        transcriptText.setVisibility(View.VISIBLE);
                        if (holdTranscript != null) holdTranscript.setText(text);
                    }
                });
            }
            public void onFinal(String text) {
                ui.post(() -> {
                    offlineListening = false;
                    holdActive = false; holdGesture.reset(); hideHoldOverlay();
                    setListeningUi(false);
                    if (text != null && !text.trim().isEmpty()) {
                        showVoiceBar(L("听到了", "Got it"), text);
                        submit(text);
                    } else {
                        showVoiceBar(L("没听清，再按住说一遍。", "Didn't catch that. Hold and try again."), "");
                        ui.postDelayed(() -> voiceBar.setVisibility(View.GONE), 2600);
                    }
                });
            }
            public void onError(String message) {
                ui.post(() -> {
                    offlineListening = false;
                    boolean wasHold = holdActive;
                    holdActive = false; holdGesture.reset(); hideHoldOverlay();
                    setListeningUi(false);
                    if (wasHold) {
                        showVoiceBar(message, "");
                        ui.postDelayed(() -> voiceBar.setVisibility(View.GONE), 3200);
                    } else {
                        showVoiceBar(message + L("。正在打开系统语音…", ". Opening system voice…"), "");
                        startDialog();
                    }
                });
            }
        });
    }

    private void startInline() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            if (prefs.voiceMode().equals("inline"))
                voiceFailed("这台手机没有可用的内嵌识别服务。已为你保留打字入口，或到「我的」把语音方式改成系统对话框。");
            else startDialog();
            return;
        }
        destroyRecognizer();
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(listener);
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN");
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
            starting = true; readySeen = false;
            setListeningUi(true);
            showVoiceBar("正在启动聆听…", "");
            recognizer.startListening(i);
            // watchdog: service exists but never becomes ready (common ERROR_CLIENT path)
            ui.postDelayed(() -> {
                if (starting && !readySeen) {
                    destroyRecognizer(); starting = false; setListeningUi(false);
                    fallbackAfterInlineError(SpeechRecognizer.ERROR_CLIENT);
                }
            }, 2500);
        } catch (Exception e) {
            destroyRecognizer(); starting = false; setListeningUi(false);
            fallbackAfterInlineError(SpeechRecognizer.ERROR_CLIENT);
        }
    }

    private void stopInline() {
        if (recognizer != null) { try { recognizer.stopListening(); } catch (Exception ignored) {} }
        showVoiceBar("正在整理…", transcriptText.getText().toString());
    }

    private void destroyRecognizer() {
        if (recognizer != null) {
            try { recognizer.cancel(); } catch (Exception ignored) {}
            try { recognizer.destroy(); } catch (Exception ignored) {}
            recognizer = null;
        }
        listening = false;
    }

    private void endInline() {
        starting = false;
        destroyRecognizer();
        setListeningUi(false);
    }

    private void fallbackAfterInlineError(int error) {
        boolean auto = prefs.voiceMode().equals("auto");
        if (auto && (error == 5 || error == 9 || error == 12 || error == 13
                || error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_SERVER
                || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY)) {
            showVoiceBar("内嵌识别不可用，正在打开系统语音…", "");
            startDialog();
        } else {
            voiceFailed(errorMessage(error));
        }
    }

    private String errorMessage(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "没有麦克风权限，请在系统设置里允许，或用键盘麦克风键。";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "识别服务正忙，稍等一下再点。";
            case SpeechRecognizer.ERROR_NO_MATCH:
                return "没听清，再点一次说一遍。";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "没听到声音，再点一次。";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER:
                return "识别服务连不上（可能需要网络）。请用键盘麦克风键或打字。";
            case 12: case 13:
                return "识别服务不支持当前语言。请用键盘麦克风键或打字。";
            case 5:
                return "内嵌识别服务异常。可以到「我的」把语音方式改成系统对话框，或用键盘麦克风键。";
            default:
                return "语音识别暂时不可用。请再试一次，或用键盘麦克风键。";
        }
    }

    private void startDialog() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN");
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, "说一句话，我来自动归类");
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try {
            startActivityForResult(i, REQ_DIALOG);
        } catch (ActivityNotFoundException e) {
            voiceFailed("这台手机没有系统语音输入界面。请点下方输入框，用键盘上的麦克风键说话，或直接打字。");
        } catch (Exception e) {
            voiceFailed("系统语音打不开。请用键盘麦克风键或打字。");
        }
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_DIALOG) {
            if (result == RESULT_OK && data != null) {
                ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (r != null && !r.isEmpty() && !r.get(0).trim().isEmpty()) {
                    showVoiceBar("听到了", r.get(0));
                    submit(r.get(0));
                    return;
                }
            }
            showVoiceBar("没有听到内容，再点麦克风试一次。", "");
            ui.postDelayed(() -> voiceBar.setVisibility(View.GONE), 2600);
        }
    }

    private final RecognitionListener listener = new RecognitionListener() {
        public void onReadyForSpeech(Bundle p) {
            readySeen = true; starting = false; listening = true;
            showVoiceBar("正在听…说完点麦克风停止", "");
        }
        public void onBeginningOfSpeech() {}
        public void onRmsChanged(float rms) { if (wave != null) wave.setLevel(rms); }
        public void onBufferReceived(byte[] b) {}
        public void onEndOfSpeech() { showVoiceBar("正在整理…", transcriptText.getText().toString()); }
        public void onError(int error) {
            boolean wasStarting = starting;
            endInline();
            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                showVoiceBar(errorMessage(error), "");
                ui.postDelayed(() -> voiceBar.setVisibility(View.GONE), 2600);
            } else if (wasStarting || error == 5 || error == 9 || error == 12 || error == 13) {
                fallbackAfterInlineError(error);
            } else {
                voiceFailed(errorMessage(error));
            }
        }
        public void onResults(Bundle results) {
            endInline();
            ArrayList<String> r = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (r != null && !r.isEmpty() && !r.get(0).trim().isEmpty()) {
                showVoiceBar("听到了", r.get(0));
                submit(r.get(0));
            } else {
                showVoiceBar("没听清，再点一次说一遍。", "");
                ui.postDelayed(() -> voiceBar.setVisibility(View.GONE), 2600);
            }
        }
        public void onPartialResults(Bundle partial) {
            ArrayList<String> r = partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (r != null && !r.isEmpty()) transcriptText.setText(r.get(0));
        }
        public void onEvent(int type, Bundle params) {}
    };

    private void setListeningUi(boolean on) {
        listening = on;
        fab.setImageResource(on ? R.drawable.ic_stop : R.drawable.ic_mic);
        if (on) startPulse(); else { stopPulse(); if (wave != null) wave.setLevel(0); }
    }

    private void showVoiceBar(String status, String transcript) {
        voiceBar.setVisibility(View.VISIBLE);
        statusText.setText(status);
        transcriptText.setText(transcript == null ? "" : transcript);
        transcriptText.setVisibility(transcript == null || transcript.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void voiceFailed(String msg) {
        setListeningUi(false);
        showVoiceBar(msg, "");
        input.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
    }

    private String voiceDiagnostics() {
        StringBuilder sb = new StringBuilder("诊断：");
        sb.append("\n· 内嵌识别服务：").append(SpeechRecognizer.isRecognitionAvailable(this) ? "可用" : "不可用");
        try {
            List<ResolveInfo> svcs = getPackageManager().queryIntentServices(
                    new Intent("android.speech.RecognitionService"), 0);
            sb.append("\n· 已安装识别服务：").append(svcs.size()).append(" 个");
            for (ResolveInfo ri : svcs) sb.append("\n  - ").append(ri.serviceInfo.packageName);
        } catch (Exception ignored) {}
        try {
            String def = Settings.Secure.getString(getContentResolver(), "voice_recognition_service");
            sb.append("\n· 默认识别组件：").append(def == null ? "未设置" : def);
        } catch (Exception ignored) {}
        try {
            ResolveInfo dlg = getPackageManager().resolveActivity(
                    new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0);
            sb.append("\n· 系统语音对话框：").append(dlg == null ? "无" : dlg.activityInfo.packageName);
        } catch (Exception ignored) {}
        sb.append("\n· 离线内置识别：X-ASR 中英+标点 + Silero VAD（sherpa-onnx 2.0.3 官方包）");
        sb.append(OfflineAsr.diagnosticsText(this));
        sb.append("\n· 麦克风权限：").append(
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ? "已允许" : "未允许");
        return sb.toString();
    }

    private void startPulse() {
        stopPulse();
        pulse = ObjectAnimator.ofPropertyValuesHolder(fab,
                PropertyValuesHolder.ofFloat("scaleX", 1f, 1.1f),
                PropertyValuesHolder.ofFloat("scaleY", 1f, 1.1f));
        pulse.setDuration(600);
        pulse.setRepeatMode(ObjectAnimator.REVERSE);
        pulse.setRepeatCount(ObjectAnimator.INFINITE);
        pulse.start();
    }
    private void stopPulse() {
        if (pulse != null) { pulse.cancel(); pulse = null; }
        if (fab != null) { fab.setScaleX(1f); fab.setScaleY(1f); }
    }

    /** Simple level bars driven by onRmsChanged. */
    private class WaveView extends View {
        private float level = 0;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        WaveView() { super(MainActivity.this); paint.setColor(PRIMARY); paint.setStrokeCap(Paint.Cap.ROUND); }
        void setLevel(float rms) {
            level = Math.max(0f, Math.min(1f, (rms + 2f) / 12f));
            invalidate();
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int n = 7;
            float w = getWidth(), h = getHeight();
            paint.setStrokeWidth(dp(3));
            for (int i = 0; i < n; i++) {
                float x = w * (i + 0.5f) / n;
                float amp = (0.25f + 0.75f * level) * (0.5f + 0.5f * (float) Math.sin(i * 1.1 + level * 6));
                float bh = Math.max(dp(4), h * amp);
                canvas.drawLine(x, (h - bh) / 2, x, (h + bh) / 2, paint);
            }
        }
    }

    /** Jev / Coarena / local three-route benchmark. Untested routes stay untested. */
    private String runBench() {
        List<Bench.Case> cases = Bench.cases();
        List<Bench.Prediction> jevPreds = new ArrayList<>();
        List<Bench.Prediction> coPreds = new ArrayList<>();
        List<Bench.Prediction> localPreds = new ArrayList<>();
        Jev jev = new Jev(prefs.jevEndpoint(), prefs.jevModel(), prefs.jevKey());
        Coarena coa = co();
        for (Bench.Case c : cases) {
            localPreds.add(Bench.localPredict(c));
            if (jev.hasKey()) {
                long t0 = System.currentTimeMillis();
                Jev.Decision d = jev.classify(c.text, c.lang);
                long ms = System.currentTimeMillis() - t0;
                if (d == null) jevPreds.add(new Bench.Prediction("error", 0, ms));
                else jevPreds.add(Bench.jevPredict(c, d.type, d.confidence,
                        d.negation, d.compound, ms));
            } else jevPreds.add(Bench.Prediction.untested());
            if (coa.hasKey()) {
                long t0 = System.currentTimeMillis();
                Router.Result r = coa.classify(c.text, c.lang);
                long ms = System.currentTimeMillis() - t0;
                if (r == null) coPreds.add(new Bench.Prediction("error", 0, ms));
                else coPreds.add(new Bench.Prediction(
                        r.confidence < 0.5 ? "confirm" : r.type, r.confidence, ms));
            } else coPreds.add(Bench.Prediction.untested());
        }
        List<List<Bench.Prediction>> routes = new ArrayList<>();
        routes.add(jevPreds); routes.add(coPreds); routes.add(localPreds);
        return Bench.report(cases,
                new String[]{"Jev", "Coarena", L("本地规则", "Local")}, routes, en());
    }

    // ================= submit / classify =================
    private DeepSeek ds() { return new DeepSeek(prefs.baseUrl(), prefs.model(), prefs.apiKey()); }
    private Coarena co() { return new Coarena(prefs.coarenaModel(), prefs.coarenaKey()); }

    /** Research/Q&A chat: Coarena when selected (or when only it has a key), else DeepSeek. */
    private boolean aiHasKey() { return ds().hasKey() || co().hasKey(); }
    private String aiName() {
        return ("coarena".equals(prefs.routerMode()) && co().hasKey()) || (!ds().hasKey() && co().hasKey())
                ? "Coarena" : "DeepSeek";
    }
    private String aiChat(String system, String user) throws Exception {
        if ("Coarena".equals(aiName())) return co().chat(system, user);
        return ds().chat(system, user);
    }

    private void submit(String rawText) {
        String text = rawText == null ? "" : rawText.trim();
        if (text.isEmpty()) { toast(L("先说一句话", "Say something first")); return; }
        input.setText("");
        showVoiceBar(L("正在判断…", "Classifying…"), text);
        final String lang = Router.isEnglish(text) ? "en" : prefs.lang();
        new Thread(() -> {
            List<Router.Result> local = Router.classifyAll(text, lang);
            boolean localAction = !"none".equals(local.get(0).action);
            boolean special = local.size() > 1 || localAction;
            List<Router.Result> results = local;
            String source = L("本地规则", "Local rules");
            String mode = prefs.routerMode();
            // Jev is consulted even when local rules already split a
            // compound (so compound handling is Jev-driven and labelled);
            // local cancel/delete actions still bypass Jev entirely.
            if (!localAction && (mode.equals("auto") || mode.equals("jev"))) {
                Jev jev = new Jev(prefs.jevEndpoint(), prefs.jevModel(), prefs.jevKey());
                if (jev.hasKey()) {
                    Jev.Decision dec = jev.classify(text, lang);
                    if (dec != null) {
                        List<String> splitTypes = new ArrayList<>();
                        for (Router.Result lr : local) splitTypes.add(lr.type);
                        JevPolicy.Outcome o = JevPolicy.decide(dec.type, dec.confidence,
                                dec.negation, dec.compound, splitTypes);
                        Router.Result base = local.get(0);
                        if (o.kind == JevPolicy.Kind.COMPOUND) {
                            for (Router.Result lr : local)
                                lr.reason = L("Jev 判断复合，本地拆分", "Jev compound, local split")
                                        + (lr.reason == null || lr.reason.isEmpty() ? ""
                                                : L("；", "; ") + lr.reason);
                            results = local;
                            source = L("Jev+本地拆分", "Jev + local split");
                        } else if (local.size() > 1
                                && o.kind != JevPolicy.Kind.CANCEL) {
                            // Jev missed the compound but local split it:
                            // never drop half the sentence for a single type.
                            results = local;
                            source = L("本地规则拆分（Jev 未判复合）",
                                    "Local split (Jev saw no compound)");
                        } else {
                            Router.Result r = new Router.Result();
                            r.title = base.title; r.body = text; r.tags = base.tags;
                            r.timeText = base.timeText; r.timeKind = base.timeKind;
                            r.timeFlags = base.timeFlags; r.timeAt = base.timeAt;
                            ArrangePolicy.TimeCheck tc = ArrangePolicy.crossCheck(
                                    dec.hasTime, base.timeText != null && !base.timeText.isEmpty());
                            if (o.kind == JevPolicy.Kind.CANCEL) {
                                // Negation wins: create nothing as task/reminder.
                                r.type = "note"; r.dueAt = 0;
                                r.confidence = Math.min(dec.confidence, 0.4);
                                r.reason = L("Jev 判断为取消/否定，未新建，请确认",
                                        "Jev saw a cancellation; nothing created, please confirm");
                            } else if (o.kind == JevPolicy.Kind.CONFIRM) {
                                r.type = "note"; r.dueAt = 0;
                                r.confidence = dec.type.equals("confirm")
                                        ? Math.min(dec.confidence, 0.4) : dec.confidence;
                                r.reason = dec.type.equals("confirm")
                                        ? L("Jev 认为表达太模糊，待确认",
                                                "Too vague for Jev, please confirm")
                                        : L("Jev 倾向" + labelOf(dec.type) + "但把握不足，待确认",
                                                "Jev leans " + labelOf(dec.type)
                                                        + " but is unsure, please confirm");
                            } else if (tc == ArrangePolicy.TimeCheck.JEV_ONLY
                                    && (dec.type.equals("reminder") || dec.type.equals("task"))) {
                                // Jev says there is a time, local found none:
                                // confirm and ask, never invent one.
                                r.type = "note"; r.dueAt = 0;
                                r.confidence = Math.min(dec.confidence, 0.4);
                                r.reason = L("Jev 认为有时间但本地没抽到，请补时间（未安排）",
                                        "Jev saw a time but local extraction found none; please add it");
                            } else {
                                r.type = dec.type;
                                r.dueAt = (r.type.equals("reminder") || r.type.equals("task"))
                                        ? base.dueAt : 0;
                                r.confidence = dec.confidence;
                                r.reason = L("Jev 判断", "Jev decision")
                                        + (tc == ArrangePolicy.TimeCheck.LOCAL_ONLY
                                                ? L("；本地识别到时间（Jev 未判有时间）",
                                                        "; local time used (Jev saw none)")
                                                : "");
                            }
                            results = new ArrayList<>(); results.add(r);
                            source = "Jev " + prefs.jevModel();
                        }
                    } else {
                        source = L("本地规则（Jev 失败回落）", "Local rules (Jev fallback)");
                    }
                } else {
                    source = L("本地规则（未填 Jev key）", "Local rules (no Jev key)");
                }
            } else if (!special && mode.equals("coarena")) {
                Coarena c = co();
                if (c.hasKey()) {
                    Router.Result r = c.classify(text, lang);
                    if (r != null) {
                        if (r.reason == null || r.reason.isEmpty()) r.reason = L("Coarena 判断", "Coarena decision");
                        results = new ArrayList<>(); results.add(r); source = "Coarena " + prefs.coarenaModel();
                    } else source = L("本地规则（Coarena 失败回落）", "Local rules (Coarena fallback)");
                } else {
                    source = L("本地规则（未填 Coarena key）", "Local rules (no Coarena key)");
                }
            } else if (!special && mode.equals("deepseek")) {
                DeepSeek d = ds();
                if (d.hasKey()) {
                    Router.Result r = d.classify(text, lang);
                    if (r != null) {
                        if (r.reason == null || r.reason.isEmpty()) r.reason = L("DeepSeek 判断", "DeepSeek decision");
                        results = new ArrayList<>(); results.add(r); source = "DeepSeek";
                    } else source = L("本地规则（DeepSeek 失败回落）", "Local rules (DeepSeek fallback)");
                }
            }
            final List<Router.Result> fr = results; final String fSource = source;
            runOnUiThread(() -> handleAll(fr, text, fSource));
        }).start();
    }

    private void handleAll(List<Router.Result> results, String original, String source) {
        if (bannerBox != null) bannerBox.removeAllViews();
        for (Router.Result r : results) handleOne(r, original, source, results.size() > 1);
        if (page.equals("list")) { buildChips(); refreshList(); }
        else if (!page.equals("knowledge")) renderPage();
        ui.postDelayed(() -> { if (!listening) voiceBar.setVisibility(View.GONE); }, 3200);
    }

    private void handleOne(Router.Result r, String original, String source, boolean multi) {
        if ("cancel_reminder".equals(r.action)) {
            java.util.List<Long> cancelled = db.cancelRemindersReturningIds(r.title);
            for (long cid : cancelled) {
                Db.Item ci = db.get(cid);
                unarrangeItem(cid, ci == null ? 0 : ci.eventId);
            }
            int n = cancelled.size();
            showVoiceBar(n > 0 ? L("已关闭 " + n + " 条相关提醒", "Cancelled " + n + " reminder(s)") : L("没找到要关闭的提醒，没有新建。", "No matching reminder; nothing created."), original);
            return;
        }
        if ("delete_last".equals(r.action)) {
            Db.Item last = db.latest();
            if (last == null) { showVoiceBar("没有可删的记录。", ""); return; }
            new AlertDialog.Builder(this).setTitle("删除最近一条？").setMessage(last.title)
                    .setPositiveButton("删除", (d, w) -> deleteWithUndo(last))
                    .setNegativeButton("取消", null).show();
            return;
        }
        if (r.type.equals("query")) { page = "knowledge"; renderPage(); answerQuery(original); return; }
        // Fill time fragment from the original when an AI route set dueAt.
        if ((r.timeText == null || r.timeText.isEmpty())) {
            TimeExtract.Mention m = TimeExtract.first(original, System.currentTimeMillis());
            if (m != null) {
                r.timeText = m.text; r.timeKind = m.kind; r.timeFlags = m.flags; r.timeAt = m.at;
                if (r.dueAt == 0 && (r.type.equals("task") || r.type.equals("reminder")))
                    r.dueAt = m.at;
            }
        }
        // Reminder without a usable time: confirm, never silently store
        // as a reminder with no alarm.
        ArrangePolicy.Decision ad = ArrangePolicy.decide(r.type, r.dueAt,
                System.currentTimeMillis(), false, prefs.calendarSync(),
                CalendarSync.hasPermission(this));
        if (ad.confirmNoTime) {
            r.type = "note";
            r.confidence = Math.min(r.confidence, 0.4);
            r.reason = L("识别为提醒但没识别到时间，待确认补时间（未排闹钟）",
                    "Reminder but no time recognized; please add a time (no alarm set)");
        }
        long id = db.insert(r.type, r.title, r.body, r.tags, r.dueAt,
                r.timeText, r.timeKind, r.timeFlags);
        String arrangeMsg = arrangeItem(id, r.type, r.title, r.body, r.dueAt, 0, false);
        showResultBanner(id, r, source, arrangeMsg);
        showVoiceBar(multi ? L("已拆成多条分别归类", "Split into multiple items") : L("已归为", "Filed as ") + labelOf(r.type), original);
        if (r.confidence < 0.75 && !multi) showReroute(id);
        if (r.type.equals("research")) runResearch(id, r);
    }

    /** Bilingual recognized-time line: fragment + kind + inferred/rolled/deadline. */
    private String timeLine(String timeText, String timeKind, int timeFlags, long dueAt, String type) {
        if (timeText == null || timeText.isEmpty()) {
            if ("reminder".equals(type) || "task".equals(type))
                return L("未识别到时间", "No time recognized");
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(L("识别时间「", "Time \"")).append(timeText).append(L("」", "\""));
        if (timeKind != null && !timeKind.isEmpty())
            sb.append(" · ").append(TimeExtract.kindLabel(timeKind, en()));
        if ((timeFlags & TimeExtract.FLAG_DEADLINE) != 0) sb.append(L(" · 截止", " · deadline"));
        if ((timeFlags & TimeExtract.FLAG_INFERRED) != 0) sb.append(L(" · 时刻为推断", " · time inferred"));
        if ((timeFlags & TimeExtract.FLAG_ROLLED) != 0) sb.append(L(" · 已顺延", " · rolled forward"));
        if ((timeFlags & TimeExtract.FLAG_PAST) != 0) sb.append(L(" · 时间已过去", " · in the past"));
        if (dueAt > 0) sb.append(" → ").append(fmt(dueAt));
        return sb.toString();
    }

    /**
     * Dual-channel auto-arrange for one item. Reminder -> alarm;
     * timed task -> calendar event. Returns honest status lines
     * (never claims arranged/synced when it was not).
     */
    private String arrangeItem(long id, String type, String title, String body,
                               long dueAt, long eventId, boolean done) {
        long now = System.currentTimeMillis();
        boolean calPerm = CalendarSync.hasPermission(this);
        ArrangePolicy.Decision d = ArrangePolicy.decide(
                type, dueAt, now, done, prefs.calendarSync(), calPerm);
        StringBuilder msg = new StringBuilder();
        if (d.cancelAlarm) Scheduler.cancel(this, id);
        if (d.deleteCalendar && eventId > 0) {
            CalendarSync.delete(this, eventId);
            db.setEventId(id, 0);
            eventId = 0;
        }
        if (d.scheduleAlarm) {
            int ar = Scheduler.schedule(this, id, title, dueAt);
            if (ar == Scheduler.EXACT) msg.append(alarmToast(dueAt, ar));
            else if (ar == Scheduler.INEXACT) {
                msg.append(alarmToast(dueAt, ar));
                maybeGuideExactAlarm();
            } else msg.append(L("闹钟未安排成功，请检查精确闹钟权限",
                    "Alarm could not be set; check exact-alarm permission"));
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED)
                msg.append(L("；通知权限未开，到点可能不弹通知",
                        "; notifications off, may not alert"));
            if (Build.VERSION.SDK_INT >= 34 && !canUseFullScreenIntent())
                msg.append(L("；全屏闹钟权限未开，到点可能只弹通知",
                        "; full-screen alarm off, may only notify"));
        }
        if (d.confirmNoTime) {
            msg.append(L("识别为提醒但没识别到时间，未排闹钟，请补时间",
                    "Reminder with no time recognized; no alarm set, please add a time"));
        }
        if (d.writeCalendar) {
            long ev = CalendarSync.upsert(this, eventId, id, title, body, dueAt);
            if (ev > 0) {
                db.setEventId(id, ev);
                msg.append(L("日程已写入日历 ", "Added to calendar ")).append(fmt(dueAt));
            } else if (ev == CalendarSync.NO_PERMISSION) {
                msg.append(L("日历未同步：未授权日历权限", "Calendar not synced: no permission"));
            } else if (ev == CalendarSync.NO_CALENDAR) {
                msg.append(L("日历未同步：手机上没有可写日历", "Calendar not synced: no writable calendar"));
            } else {
                msg.append(L("日历未同步：写入失败", "Calendar not synced: write failed"));
            }
        }
        if (d.calendarDegraded) {
            if ("calendar-permission-denied".equals(d.reason)) {
                pendingCalendarItemId = id;
                requestPermissions(new String[]{Manifest.permission.READ_CALENDAR,
                        Manifest.permission.WRITE_CALENDAR}, REQ_CALENDAR);
                msg.append(L("日历未同步：需要日历权限，已申请",
                        "Calendar not synced: permission requested"));
            } else {
                msg.append(L("日历未同步：自动同步日历已关",
                        "Calendar not synced: auto-sync is off"));
            }
        }
        if ("task".equals(type) && dueAt > 0 && dueAt <= now && !done)
            msg.append(L("时间已过去，未安排日程", "Time already past; nothing scheduled"));
        return msg.toString();
    }

    private void unarrangeItem(long id, long eventId) {
        Scheduler.cancel(this, id);
        if (eventId > 0) {
            CalendarSync.delete(this, eventId);
            db.setEventId(id, 0);
        }
    }

    private void showResultBanner(long id, Router.Result r, String source, String arrangeMsg) {
        if (bannerBox == null) return;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(12));
        card.setBackground(rounded(SURFACE, 16, catColor(r.type)));
        card.setElevation(dp(2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(4), 0, dp(10));
        card.setLayoutParams(lp);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView iv = new ImageView(this);
        iv.setImageResource(catIcon(r.type)); iv.setColorFilter(catColor(r.type));
        row.addView(iv, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView t = tv(labelOf(r.type) + " · " + r.title, 16, true, INK);
        LinearLayout.LayoutParams tlp = weight(); tlp.setMargins(dp(8), 0, 0, 0);
        row.addView(t, tlp);
        card.addView(row);
        String tl = timeLine(r.timeText, r.timeKind, r.timeFlags, r.dueAt, r.type);
        String why = source
                + (r.reason == null || r.reason.isEmpty() ? "" : L("：", ": ") + r.reason)
                + L("（把握 ", " (confidence ") + Math.round(r.confidence * 100) + L("%）", "%)")
                + (tl.isEmpty() ? "" : "\n" + tl)
                + (arrangeMsg == null || arrangeMsg.isEmpty() ? "" : "\n" + arrangeMsg);
        TextView w = tv(why, 13, false, MUTED);
        w.setPadding(0, dp(6), 0, dp(8));
        card.addView(w);
        LinearLayout acts = new LinearLayout(this);
        acts.setGravity(Gravity.CENTER_VERTICAL);
        acts.addView(tv(L("改成", "Move to"), 13, false, MUTED));
        for (int i = 0; i < TYPES.length; i++) {
            final String tp = TYPES[i];
            acts.addView(chipView(labels()[i], r.type.equals(tp), () -> {
                db.setType(id, tp);
                Db.Item cur = db.get(id);
                String msg = arrangeItem(id, tp, r.title, r.body, r.dueAt,
                        cur == null ? 0 : cur.eventId, false);
                toast(msg.isEmpty() ? L("已改为", "Moved to ") + labelOf(tp) : msg);
                refreshCurrent();
            }));
        }
        card.addView(acts);
        card.setOnClickListener(v -> showDetail(id));
        bannerBox.addView(card);
    }

    private void showReroute(long id) {
        new AlertDialog.Builder(this).setTitle(L("判断不太确定，改成哪类？", "Not sure — which type?"))
                .setItems(labels(), (d, w) -> {
                    db.setType(id, TYPES[w]);
                    Db.Item it = db.get(id);
                    String msg = it == null ? "" : arrangeItem(id, TYPES[w], it.title,
                            it.body, it.dueAt, it.eventId, it.done);
                    toast(msg.isEmpty() ? L("已改为", "Moved to ") + labels()[w] : msg);
                    refreshCurrent();
                }).setNegativeButton(L("就这样", "Keep"), null).show();
    }

    private void answerQuery(String q) {
        if (q == null || q.trim().isEmpty()) return;
        if (answerBox != null) {
            answerBox.removeAllViews();
            answerBox.addView(tv("正在查你的笔记…", 15, false, MUTED));
        }
        new Thread(() -> {
            List<Db.Item> hits = db.searchNotes(q, 5);
            String answer;
            if (hits.isEmpty()) answer = "你的笔记里没找到相关内容。";
            else if (aiHasKey()) {
                StringBuilder ctx = new StringBuilder();
                for (Db.Item h : hits) ctx.append("《").append(h.title).append("》").append(h.body).append("\n");
                try {
                    answer = aiChat("只根据下面用户笔记回答，注明出处笔记标题；笔记里没有就直说没有。",
                            "问题：" + q + "\n\n笔记：\n" + ctx);
                } catch (Exception e) { answer = rawHits(hits); }
            } else answer = rawHits(hits);
            final String fa = answer;
            runOnUiThread(() -> {
                if (answerBox != null) {
                    answerBox.removeAllViews();
                    LinearLayout card = panel();
                    card.addView(tv("回答", 15, true, PRIMARY));
                    TextView a = tv(fa, 15, false, INK);
                    a.setPadding(0, dp(6), 0, 0);
                    card.addView(a);
                    answerBox.addView(card);
                    if (!hits.isEmpty()) {
                        TextView h = tv("出处", 15, true, INK);
                        h.setPadding(dp(2), dp(10), 0, dp(4));
                        answerBox.addView(h);
                        for (Db.Item hit : hits) answerBox.addView(itemCard(hit));
                    }
                } else {
                    new AlertDialog.Builder(this).setTitle("知识检索").setMessage(fa)
                            .setPositiveButton("好", null).show();
                }
            });
        }).start();
    }

    private String rawHits(List<Db.Item> hits) {
        StringBuilder sb = new StringBuilder("相关笔记（未填 AI key，显示原文）：");
        for (Db.Item h : hits) sb.append("\n\n《").append(h.title).append("》\n").append(h.body);
        return sb.toString();
    }

    private void runResearch(long id, Router.Result r) {
        if (!aiHasKey()) return;
        final String ai = aiName();
        new Thread(() -> {
            try {
                String out = aiChat("你是研究助理。给出研究提纲、关键问题和初步结论，并注明未联网核实。",
                        r.title + "\n" + r.body);
                db.insert("note", "研究：" + r.title, out + "\n\n（" + ai + " 生成，未联网核实）", "研究", 0);
                db.setDone(id, true);
                runOnUiThread(() -> { toast("研究提纲已存为笔记（未联网核实）"); refreshCurrent(); });
            } catch (Exception e) {
                runOnUiThread(() -> toast("研究生成失败，已保留在研究队列"));
            }
        }).start();
    }

    // ================= small building blocks =================
    private GradientDrawable rounded(int fill, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }
    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1f); }
    private TextView tv(String s, int sp, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setLineSpacing(dp(2), 1f);
        return t;
    }
    private ImageButton iconBtn(int icon, int tint, View.OnClickListener l) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setColorFilter(tint);
        b.setBackground(null);
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        return b;
    }
    private TextView chipView(String label, boolean selected, Runnable onTap) {
        TextView c = tv(label, 14, selected, selected ? Color.WHITE : INK);
        c.setGravity(Gravity.CENTER);
        c.setPadding(dp(14), dp(8), dp(14), dp(8));
        c.setBackground(rounded(selected ? PRIMARY : CHIP_BG, 20, selected ? 0 : LINE));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, 0, dp(8), 0);
        c.setLayoutParams(lp);
        c.setOnClickListener(v -> onTap.run());
        return c;
    }
    private TextView tagPill(String label, int color) {
        TextView t = tv(label, 12, true, color);
        int bg = Color.argb(dark ? 46 : 28, Color.red(color), Color.green(color), Color.blue(color));
        t.setBackground(rounded(bg, 10, 0));
        t.setPadding(dp(8), dp(3), dp(8), dp(3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, 0, dp(6), 0);
        t.setLayoutParams(lp);
        return t;
    }
    private LinearLayout panel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16), dp(16), dp(16), dp(16));
        p.setBackground(rounded(SURFACE, 16, LINE));
        p.setElevation(dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(8), 0, dp(8));
        p.setLayoutParams(lp);
        return p;
    }
    private View sectionHint(String title, String sub) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(2), dp(6), 0, dp(12));
        box.addView(tv(title, 20, true, INK));
        box.addView(tv(sub, 13, false, MUTED));
        return box;
    }
    private View emptyState(String title, String hint) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(24), dp(48), dp(24), dp(48));
        ImageView iv = new ImageView(this);
        iv.setImageResource(R.drawable.ic_spark);
        iv.setColorFilter(MUTED);
        box.addView(iv, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView t = tv(title, 16, true, INK);
        t.setGravity(Gravity.CENTER); t.setPadding(0, dp(12), 0, dp(4));
        box.addView(t);
        TextView h = tv(hint, 14, false, MUTED);
        h.setGravity(Gravity.CENTER);
        box.addView(h);
        return box;
    }
    private TextView fieldLabel(String s) {
        TextView t = tv(s, 13, true, MUTED);
        t.setPadding(0, dp(14), 0, dp(6));
        return t;
    }
    private EditText field(String hint, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(15); e.setTextColor(INK); e.setHintTextColor(MUTED);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setBackground(rounded(CHIP_BG, 12, LINE));
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(6), 0, dp(6));
        e.setLayoutParams(lp);
        return e;
    }
    private TextView primaryBtn(String label, View.OnClickListener l) {
        TextView b = tv(label, 15, true, Color.WHITE);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(22), dp(12), dp(22), dp(12));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{PRIMARY, PRIMARY_DARK});
        g.setCornerRadius(dp(24));
        b.setBackground(g);
        b.setOnClickListener(l);
        return b;
    }
    private String fmt(long t) {
        return en() ? new SimpleDateFormat("MMM d HH:mm", Locale.US).format(new Date(t))
                    : new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(new Date(t));
    }
    private String relTime(long t) {
        long diff = System.currentTimeMillis() - t;
        if (diff < 60000) return L("刚刚", "just now");
        if (diff < 3600000) return (diff / 60000) + L("分钟前", "m ago");
        if (diff < 86400000) return (diff / 3600000) + L("小时前", "h ago");
        if (diff < 7L * 86400000) return (diff / 86400000) + L("天前", "d ago");
        return en() ? new SimpleDateFormat("MMM d", Locale.US).format(new Date(t))
                    : new SimpleDateFormat("M月d日", Locale.CHINA).format(new Date(t));
    }
    private String dueLabel(long due, boolean done) {
        long now = System.currentTimeMillis();
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        long dayStart = c.getTimeInMillis();
        String hm = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(due));
        if (!done && due < now) return L("已逾期 · ", "Overdue · ") + fmt(due);
        if (due >= dayStart && due < dayStart + 86400000L) return L("今天 ", "Today ") + hm;
        if (due >= dayStart + 86400000L && due < dayStart + 2L * 86400000L) return L("明天 ", "Tomorrow ") + hm;
        return fmt(due);
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
