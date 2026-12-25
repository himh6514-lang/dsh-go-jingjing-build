package com.jingjing.doorbell;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 「鲸鲸」常驻门铃：前台服务里离线听唤醒词，听到后播一句晓萱回应并把 DSH Go 拉到前台。
 */
public class DoorbellService extends Service {
    private static final String TAG = "JingjingDoorbell";
    private static final String CHANNEL_ID = "jingjing_doorbell";
    private static final int NOTIFY_ID = 0x4a4a;
    private static final int SAMPLE_RATE = 16000;
    private String wakeWord = "鲸鲸";

    private String wakeGrammar() {
        // 自定义唤醒词 + 常见同音容错，判定仍要求完整词命中
        java.util.LinkedHashSet<String> words = new java.util.LinkedHashSet<>();
        words.add(wakeWord);
        if ("鲸鲸".equals(wakeWord)) {
            words.add("静静"); words.add("晶晶"); words.add("京京"); words.add("鲸鱼");
        }
        StringBuilder sb = new StringBuilder("[");
        for (String w : words) sb.append("\"").append(w).append("\",");
        sb.append("\"[unk]\"]");
        return sb.toString();
    }

    private Thread worker;
    private volatile boolean running = true;

    /** 启动门铃服务，失败只记日志（后台启动可能被系统拦）。 */
    public static void startQuietly(Context ctx) {
        try {
            Intent i = new Intent(ctx, DoorbellService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            Log.e(TAG, "doorbell start failed", t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startAsForeground();
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "jingjing-doorbell");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (worker != null) worker.interrupt();
        super.onDestroy();
    }

    private void startAsForeground() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "语音唤醒", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("离线听唤醒词「鲸鲸」");
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }

        Intent tap = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (tap == null) tap = new Intent(Intent.ACTION_MAIN);
        int pflag = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) pflag |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, tap, pflag);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        Notification notif = b
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("语音唤醒在听…")
                .setContentText("喊唤醒词，DSH Go 就来开门")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFY_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFY_ID, notif);
        }
    }

    private void loop() {
        LibVosk.setLogLevel(LogLevel.WARNINGS);
        Model model = null;
        Recognizer rec = null;
        AudioRecord record = null;
        try {
            File dir = ensureModel();
            Log.i(TAG, "loading model: " + dir.getAbsolutePath());
            model = new Model(dir.getAbsolutePath());
            wakeWord = getSharedPreferences("jingjing_doorbell", MODE_PRIVATE)
                    .getString("wake_word", "鲸鲸");
            rec = new Recognizer(model, SAMPLE_RATE, wakeGrammar());

            int minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(minBuf, SAMPLE_RATE * 2);
            try {
                record = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, bufSize);
            } catch (Exception e) {
                Log.w(TAG, "VOICE_RECOGNITION source failed, fallback MIC", e);
            }
            if (record == null || record.getState() != AudioRecord.STATE_INITIALIZED) {
                if (record != null) record.release();
                record = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
            }
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord init failed");
                return;
            }
            record.startRecording();
            Log.i(TAG, "doorbell listening");

            short[] buffer = new short[1600]; // 0.1s @16k
            int wakeIdx = 0;
            while (running) {
                int n = record.read(buffer, 0, buffer.length);
                if (n <= 0) {
                    SystemClock.sleep(20);
                    continue;
                }
                rec.acceptWaveForm(buffer, n);
                String res = rec.getResult();
                if (res == null || res.isEmpty()) continue;
                String text = extractText(res);
                if (isWake(text)) {
                    Log.i(TAG, "wake: " + text);
                    speakReply(wakeIdx++);
                    openApp();
                    SystemClock.sleep(1500);
                    rec.reset();
                }
            }
        } catch (Throwable e) {
            Log.e(TAG, "loop error", e);
        } finally {
            if (record != null) {
                try { record.stop(); } catch (Throwable ignored) {}
                try { record.release(); } catch (Throwable ignored) {}
            }
            if (rec != null) {
                try { rec.close(); } catch (Throwable ignored) {}
            }
            if (model != null) {
                try { model.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private void openApp() {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (launch == null) return;
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(launch);
            Log.i(TAG, "opened app: " + launch);
        } catch (Throwable e) {
            Log.e(TAG, "open app failed", e);
        }
    }

    private void speakReply(int idx) {
        android.content.SharedPreferences sp =
                getSharedPreferences("jingjing_doorbell", MODE_PRIVATE);
        String reply = sp.getString("reply_text", "我在，主人");
        String voice = sp.getString("voice_id", "xiaoxuan");
        float pitch = 1.0f, rate = 1.0f;
        if ("yunxi".equals(voice)) { pitch = 0.8f; }
        else if ("xiaojing".equals(voice)) { pitch = 1.3f; rate = 1.1f; }
        else if ("dafeiyu".equals(voice)) { pitch = 0.6f; rate = 0.9f; }
        else if ("guanjia".equals(voice)) { pitch = 0.9f; rate = 0.95f; }
        final CountDownLatch latch = new CountDownLatch(1);
        final float fp = pitch, fr = rate;
        android.speech.tts.TextToSpeech[] holder = new android.speech.tts.TextToSpeech[1];
        holder[0] = new android.speech.tts.TextToSpeech(this, status -> {
            if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                holder[0].setLanguage(java.util.Locale.CHINA);
                holder[0].setPitch(fp);
                holder[0].setSpeechRate(fr);
                holder[0].speak(reply, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "wake");
                SystemClock.sleep(1600);
            } else {
                playWakeAudio(idx);
            }
            try { holder[0].shutdown(); } catch (Throwable ignored) {}
            latch.countDown();
        });
        try { latch.await(5, TimeUnit.SECONDS); } catch (Throwable ignored) {}
    }

    private void playWakeAudio(int idx) {
        final String name = "doorbell/wake_" + ((idx % 3) + 1) + ".wav";
        final CountDownLatch latch = new CountDownLatch(1);
        MediaPlayer mp = new MediaPlayer();
        try {
            AssetFileDescriptor afd = getAssets().openFd(name);
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            mp.setVolume(1f, 1f);
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer m) {
                    latch.countDown();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer m, int what, int extra) {
                    latch.countDown();
                    return true;
                }
            });
            mp.prepare();
            mp.start();
            latch.await(4, TimeUnit.SECONDS);
        } catch (Throwable e) {
            Log.e(TAG, "play " + name + " failed", e);
        } finally {
            try { mp.release(); } catch (Throwable ignored) {}
        }
    }

    private File ensureModel() throws IOException {
        File dir = new File(getFilesDir(), "doorbell-vosk-model");
        File ready = new File(dir, ".ready");
        if (ready.exists()) return dir;
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("mkdirs failed: " + dir);
        copyAssets("vosk-model", dir);
        ready.createNewFile();
        return dir;
    }

    private void copyAssets(String prefix, File dst) throws IOException {
        AssetManager am = getAssets();
        String[] list = am.list(prefix);
        if (list == null) return;
        for (String name : list) {
            String rel = prefix + "/" + name;
            File out = new File(dst, name);
            String[] children = am.list(rel);
            if (children != null && children.length > 0) {
                if (!out.exists() && !out.mkdirs()) throw new IOException("mkdirs failed: " + out);
                copyAssets(rel, out);
            } else {
                InputStream in = am.open(rel);
                OutputStream os = new FileOutputStream(out);
                try {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                } finally {
                    try { in.close(); } catch (Throwable ignored) {}
                    try { os.close(); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private static String extractText(String json) {
        try {
            return new JSONObject(json).optString("text", "");
        } catch (Throwable e) {
            return "";
        }
    }

    private boolean isWake(String text) {
        if (text == null) return false;
        String t = text.replace(" ", "");
        if (t.equals(wakeWord)) return true;
        return "鲸鲸".equals(wakeWord) && (t.equals("静静") || t.equals("晶晶")
                || t.equals("京京") || t.equals("鲸鱼"));
    }
}
