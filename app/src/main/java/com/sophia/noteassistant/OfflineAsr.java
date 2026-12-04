package com.sophia.noteassistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;
import com.k2fsa.sherpa.onnx.SpeechSegment;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Built-in offline ASR: X-ASR zh-en punct int8 (sherpa-onnx) + Silero VAD.
 *  Uses the OFFICIAL sherpa-onnx 2.0.3 AAR (classes.jar + jni .so from the
 *  same release). v4 hand-copied Java classes whose OfflineRecognizerResult
 *  constructor (7 args) did not match the JNI signature in the .so (8 args),
 *  which crashed natively on device. Never hand-copy these classes again.
 *  VAD segments are decoded and committed incrementally at each pause.
 *  No dependence on the phone's system speech engine or its authorization. */
public class OfflineAsr {
    public interface Callback {
        void onReady();
        void onPartial(String text, float level);
        void onFinal(String text);
        void onError(String message);
    }

    // Expected exact byte sizes of the bundled model assets. A file with any
    // other size is treated as a partial/corrupt extraction and re-extracted.
    private static final String[] MODEL_FILES = {
            "encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt", "bpe.model", "silero_vad.onnx"};
    private static final long[] MODEL_SIZES = {
            161015713L, 11309084L, 2581422L, 58806L, 119265L, 643854L};

    private static OfflineRecognizer recognizer;
    private static Vad vad;
    public static long lastInitMillis = -1;

    private final Context ctx;
    private volatile boolean running;
    private Thread thread;
    private AudioRecord recorder;
    private String hotwords = "";

    public OfflineAsr(Context ctx) { this.ctx = ctx.getApplicationContext(); }
    public void setHotwords(String hw) { hotwords = hw == null ? "" : hw.trim(); }
    public boolean isRunning() { return running; }

    // ---------- breadcrumbs / crash log (survive native crash) ----------
    private static SharedPreferences diag(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences("asr_diag", Context.MODE_PRIVATE);
    }

    private void breadcrumb(String stage) {
        diag(ctx).edit()
                .putString("stage", stage)
                .putLong("stage_time", System.currentTimeMillis())
                .commit();
    }

    private void recordError(String where, Throwable e) {
        StringWriter sw = new StringWriter();
        e.printStackTrace(new PrintWriter(sw));
        diag(ctx).edit()
                .putString("last_error", where + ": " + e)
                .putString("last_error_stack", sw.toString())
                .putLong("last_error_time", System.currentTimeMillis())
                .commit();
    }

    /** Install once from MainActivity.onCreate. Records Java uncaught
     *  exceptions (with stack) before delegating to the previous handler. */
    public static void installCrashLogger(Context ctx) {
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                diag(app).edit()
                        .putString("crash_log", "thread=" + t.getName() + "\n" + sw)
                        .putLong("crash_time", System.currentTimeMillis())
                        .commit();
            } catch (Throwable ignored) {}
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    private static String fmtTime(long ms) {
        if (ms <= 0) return "无";
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date(ms));
    }

    /** Human-readable diagnostics for the settings page. */
    public static String diagnosticsText(Context ctx) {
        SharedPreferences p = diag(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("\n· 上次语音阶段：").append(p.getString("stage", "无记录"))
                .append("（").append(fmtTime(p.getLong("stage_time", 0))).append("）");
        String err = p.getString("last_error", "");
        if (!err.isEmpty())
            sb.append("\n· 最近语音错误：").append(err)
                    .append("（").append(fmtTime(p.getLong("last_error_time", 0))).append("）");
        String crash = p.getString("crash_log", "");
        if (!crash.isEmpty()) {
            String first = crash.split("\n", 3)[0];
            sb.append("\n· 最近崩溃日志：").append(first)
                    .append("（").append(fmtTime(p.getLong("crash_time", 0))).append("）");
        }
        if (lastInitMillis > 0)
            sb.append("\n· 离线引擎初始化耗时：").append(lastInitMillis).append(" ms");
        return sb.toString();
    }

    // ---------- model extraction with integrity check ----------
    private File extractModel() throws Exception {
        File dir = new File(ctx.getFilesDir(), "asr-xasr");
        if (!dir.exists()) dir.mkdirs();
        for (int i = 0; i < MODEL_FILES.length; i++) {
            String name = MODEL_FILES[i];
            long expected = MODEL_SIZES[i];
            File out = new File(dir, name);
            if (out.exists() && out.length() == expected) continue;
            // missing or partial/corrupt (e.g. left by a crash): re-extract
            breadcrumb("extract:" + name);
            File tmp = new File(dir, name + ".tmp");
            if (tmp.exists()) tmp.delete();
            try (InputStream in = ctx.getAssets().open("asr/" + name);
                 FileOutputStream fos = new FileOutputStream(tmp)) {
                byte[] buf = new byte[262144];
                int n;
                while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                fos.flush();
                fos.getFD().sync();
            }
            if (tmp.length() != expected) {
                tmp.delete();
                throw new IllegalStateException(
                        "模型解压不完整：" + name + " " + tmp.length() + "/" + expected);
            }
            if (out.exists()) out.delete();
            if (!tmp.renameTo(out)) throw new IllegalStateException("模型解压失败：" + name);
        }
        return dir;
    }

    private synchronized void ensureEngines() throws Exception {
        if (recognizer != null && vad != null) return;
        long t0 = System.currentTimeMillis();
        try {
            breadcrumb("extract_start");
            File dir = extractModel();
            breadcrumb("extract_done");

            OfflineTransducerModelConfig t = new OfflineTransducerModelConfig();
            t.setEncoder(new File(dir, "encoder.onnx").getAbsolutePath());
            t.setDecoder(new File(dir, "decoder.onnx").getAbsolutePath());
            t.setJoiner(new File(dir, "joiner.onnx").getAbsolutePath());
            OfflineModelConfig m = new OfflineModelConfig();
            m.setTransducer(t);
            m.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
            m.setModelingUnit("bpe");
            m.setBpeVocab(new File(dir, "bpe.model").getAbsolutePath());
            m.setNumThreads(2);
            m.setProvider("cpu");
            m.setModelType("transducer");
            OfflineRecognizerConfig config = new OfflineRecognizerConfig();
            config.setModelConfig(m);
            if (!hotwords.isEmpty()) {
                config.setDecodingMethod("modified_beam_search");
                config.setMaxActivePaths(4);
            }
            breadcrumb("recognizer_start");
            recognizer = new OfflineRecognizer(null, config);
            breadcrumb("recognizer_done");

            VadModelConfig vc = new VadModelConfig();
            vc.getSileroVadModelConfig().setModel(new File(dir, "silero_vad.onnx").getAbsolutePath());
            vc.getSileroVadModelConfig().setThreshold(0.5f);
            vc.getSileroVadModelConfig().setMinSilenceDuration(0.6f);
            vc.getSileroVadModelConfig().setMinSpeechDuration(0.25f);
            vc.getSileroVadModelConfig().setWindowSize(512);
            vc.getSileroVadModelConfig().setMaxSpeechDuration(20f);
            vc.setSampleRate(16000);
            vc.setNumThreads(1);
            breadcrumb("vad_start");
            vad = new Vad(null, vc);
            breadcrumb("vad_done");
            lastInitMillis = System.currentTimeMillis() - t0;
        } catch (Throwable e) {
            recordError("ensureEngines", e);
            // release any half-initialized engine so a retry starts clean
            try { if (recognizer != null) recognizer.release(); } catch (Throwable ignored) {}
            try { if (vad != null) vad.release(); } catch (Throwable ignored) {}
            recognizer = null;
            vad = null;
            throw new IllegalStateException("离线语音初始化失败：" + e.getMessage());
        }
    }

    private String decodeSegment(float[] samples) {
        breadcrumb("decode_start");
        OfflineStream stream = hotwords.isEmpty()
                ? recognizer.createStream() : recognizer.createStream(hotwords);
        try {
            stream.acceptWaveform(samples, 16000);
            recognizer.decode(stream);
            String text = recognizer.getResult(stream).getText();
            breadcrumb("decode_done");
            return text == null ? "" : text.trim();
        } finally {
            stream.release();
        }
    }

    public void start(Callback cb) {
        if (running) return;
        running = true;
        thread = new Thread(() -> runLoop(cb), "offline-asr");
        thread.start();
    }

    public void stop() { running = false; }

    private void runLoop(Callback cb) {
        StringBuilder committed = new StringBuilder();
        try {
            breadcrumb("start");
            ensureEngines();
            vad.reset();
            vad.clear();
            breadcrumb("audiorecord_start");
            int sampleRate = 16000;
            int minBuf = AudioRecord.getMinBufferSize(sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) throw new IllegalStateException("录音设备不可用");
            recorder = new AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(minBuf, sampleRate));
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED)
                throw new IllegalStateException("录音初始化失败，请确认麦克风权限");
            recorder.startRecording();
            breadcrumb("listening");
            cb.onReady();

            short[] buf = new short[512]; // VAD window
            long startedAt = System.currentTimeMillis();
            long lastSegmentAt = startedAt;
            while (running) {
                int n = recorder.read(buf, 0, buf.length);
                if (n <= 0) continue;
                float[] samples = new float[n];
                double sum = 0;
                for (int i = 0; i < n; i++) {
                    samples[i] = buf[i] / 32768f;
                    sum += samples[i] * samples[i];
                }
                float rms = (float) Math.sqrt(sum / n);
                vad.acceptWaveform(samples);
                boolean segmentDone = false;
                while (!vad.empty()) {
                    SpeechSegment seg = vad.front();
                    vad.pop();
                    String text = decodeSegment(seg.getSamples());
                    if (!text.isEmpty()) {
                        if (committed.length() > 0) committed.append(" ");
                        committed.append(text);
                        segmentDone = true;
                    }
                }
                long now = System.currentTimeMillis();
                if (segmentDone) lastSegmentAt = now;
                String preview = committed.toString();
                if (vad.isSpeechDetected()) preview = preview.isEmpty() ? "…" : preview + " …";
                cb.onPartial(preview, Math.min(1f, rms * 14f));
                // auto-stop: got text and 2.5s of silence after last segment
                if (committed.length() > 0 && now - lastSegmentAt > 2500
                        && !vad.isSpeechDetected()) break;
                if (committed.length() == 0 && now - startedAt > 15000) break;
                if (now - startedAt > 120000) break;
            }
            // flush remaining speech
            try {
                vad.flush();
                while (!vad.empty()) {
                    SpeechSegment seg = vad.front();
                    vad.pop();
                    String text = decodeSegment(seg.getSamples());
                    if (!text.isEmpty()) {
                        if (committed.length() > 0) committed.append(" ");
                        committed.append(text);
                    }
                }
            } catch (Throwable e) {
                recordError("flush", e);
            }
            breadcrumb("done");
            cb.onFinal(committed.toString().trim());
        } catch (Throwable e) {
            recordError("runLoop", e);
            breadcrumb("error");
            cb.onError(e.getMessage() == null ? "离线语音不可用" : e.getMessage());
        } finally {
            running = false;
            try { if (recorder != null) { recorder.stop(); recorder.release(); } } catch (Throwable ignored) {}
            recorder = null;
        }
    }
}
