package com.rjbilal.mayraai;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.AssetManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

// Background wake-word service (opt-in). Runs only while the user keeps it on.
// It uses the free Vosk offline model that the build adds (see add_speech.sh).
// The Vosk classes are loaded by reflection, so a missing model never breaks the build.
// (2026-12-04) It runs in its own process (":wake"), so "Exit app" does not stop it. On "Hi Mayra" it writes the
// file mayra_wake_at and opens Mayra; the page reads the file (MayraSpeech.consumeWake) and starts the talk.
public class MayraWakeService extends Service {

    static final String CH_LISTEN = "mayra_listen";
    static final String CH_ALERT = "mayra_alert";
    static final int NOTE_LISTEN = 4711;
    static final int NOTE_ALERT = 4712;
    static final String EXTRA_WAKE = "mayra_wake";
    static final String GRAMMAR = "[\"mayra wake up\",\"hey mayra wake up\",\"hello mayra wake up\",\"mera wake up\",\"hey mera wake up\",\"hello mera wake up\",\"[unk]\"]";   // (2026-12-06) "Mayra Wake Up": words that do not come up in normal Urdu talk

    private long lastWake = 0;

    private volatile boolean running = false;
    private AudioRecord record;
    private Thread worker;
    private Object recognizer;      // org.vosk.Recognizer (via reflection)
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CH_LISTEN, "Mayra listening", NotificationManager.IMPORTANCE_LOW));
            nm.createNotificationChannel(new NotificationChannel(CH_ALERT, "Mayra wake", NotificationManager.IMPORTANCE_HIGH));
        }
        Notification n = new NotificationCompat.Builder(this, CH_LISTEN)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("مائرہ · Mayra")
                .setContentText("کہیں \"مائرہ ویک اپ\" · Say \"Mayra Wake Up\"")
                .setOngoing(true)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_LISTEN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(NOTE_LISTEN, n);
        } catch (Throwable t) {
            // Android may refuse a microphone service started from the background: stop quietly, the page will say so
            note("could not start in the background: " + t.getClass().getSimpleName());
            stopSelf();
        }
    }

    /* why the last wake was ignored (for the log only; not an error) */
    private void skip(String why) {
        try (OutputStream out = new FileOutputStream(new File(getFilesDir(), "mayra_wake_skip"))) { out.write(why.getBytes("UTF-8")); } catch (Exception e) { }
    }

    private void note(String why) {
        try (OutputStream out = new FileOutputStream(new File(getFilesDir(), "mayra_wake_err"))) {
            out.write(why.getBytes("UTF-8"));
        } catch (Exception e) { }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!running) startListening();
        return START_STICKY;
    }

    private void startListening() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf();
            return;
        }
        running = true;
        worker = new Thread(this::loop, "mayra-wake");
        worker.start();
        handler.postDelayed(this::batteryCheck, 60000);
    }

    private void batteryCheck() {
        if (!running) return;
        BatteryManager bm = (BatteryManager) getSystemService(Context.BATTERY_SERVICE);
        int level = bm == null ? 100 : bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        boolean charging = bm != null && bm.isCharging();
        if (!charging && level <= 15) {   // stop to protect the battery
            stopSelf();
            return;
        }
        handler.postDelayed(this::batteryCheck, 60000);
    }

    private void loop() {
        try {
            Object model = loadModel();
            if (model == null) { note("no speech model in this app build"); running = false; stopSelf(); return; }
            new File(getFilesDir(), "mayra_wake_err").delete();
            Class<?> recCls = Class.forName("org.vosk.Recognizer");
            recognizer = recCls.getConstructor(Class.forName("org.vosk.Model"), float.class, String.class)
                    .newInstance(model, 16000f, GRAMMAR);
            try { recCls.getMethod("setWords", boolean.class).invoke(recognizer, true); } catch (Throwable ignored) { }   // per-word confidence
            int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            record = null;
            long freeSince = 0, lastCheck = 0, gotAt = 0; long needFree = 2000;   // (2026-12-11) needFree grows when the mic is taken away right after we got it
            byte[] buf = new byte[3200];
            byte[] prev = new byte[3200]; int prevN = 0;
            long hold = 0;   // (2026-12-09) keep feeding for a while after any sound, so soft words are heard whole
            java.lang.reflect.Method accept = recCls.getMethod("acceptWaveForm", byte[].class, int.class);
            java.lang.reflect.Method result = recCls.getMethod("getResult");
            while (running) {
                /* (2026-12-09) he recorded a WhatsApp voice note himself while Mayra's wake listening ran in the background,
                   and his voice came out with small cuts and scratches: two apps were taking the mic at once. Now, the moment
                   another app records (WhatsApp voice note, call, voice typing, recorder), Mayra lets go of the mic completely
                   and takes it back only 2 s after that app is done. */
                long now0 = System.currentTimeMillis();
                if (record == null) {
                    if (otherUsesMic()) { freeSince = 0; try { Thread.sleep(400); } catch (InterruptedException ie) { } continue; }
                    if (freeSince == 0) freeSince = now0;
                    if (now0 - freeSince < needFree) { try { Thread.sleep(300); } catch (InterruptedException ie) { } continue; }
                    try {
                        record = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 3200));
                        record.startRecording();
                    } catch (Throwable te) { try { if (record != null) record.release(); } catch (Throwable ig) { } record = null; try { Thread.sleep(1000); } catch (InterruptedException ie) { } continue; }
                    lastCheck = now0; gotAt = now0;
                }
                if (gotAt > 0 && needFree > 2000 && now0 - gotAt > 60000) needFree = 2000;   // a calm minute: back to normal
                if (now0 - lastCheck > 300) {
                    lastCheck = now0;
                    if (otherUsesMic()) {
                        try { record.stop(); } catch (Throwable ig) { }
                        try { record.release(); } catch (Throwable ig) { }
                        record = null; freeSince = 0; prevN = 0; hold = 0;
                        /* (2026-12-11) taken away again soon after we got it: wait longer next time (2 s → 6 s → 18 s → 30 s),
                           because each grab-and-let-go makes a small cut in the other app's recording (his WhatsApp voice note) */
                        if (now0 - gotAt < 15000) needFree = Math.min(needFree * 3, 30000);
                        skip(waFront ? "listening paused: WhatsApp is open (so his voice notes record clean)" : "listening paused: another app is using the mic (next try after " + (needFree / 1000) + " s quiet)");
                        continue;
                    }
                }
                int n = record.read(buf, 0, buf.length);
                if (n <= 0) continue;
                // Save battery: only hand audio to the recognizer when there is some sound.
                // (2026-12-09) he had to shout: the old gate (250) dropped soft speech and cut word beginnings.
                // Now: a lower gate (90), the 0.1 s just before the sound is given too, and 1.5 s after it is always given.
                double lvl = rms(buf, n);
                long now = System.currentTimeMillis();
                if (lvl < 90 && now > hold) { System.arraycopy(buf, 0, prev, 0, n); prevN = n; continue; }
                if (now > hold && prevN > 0) { try { accept.invoke(recognizer, boost(prev, prevN), prevN); } catch (Throwable ignored) { } }
                prevN = 0;
                if (lvl >= 90) hold = now + 1500;
                boolean done = (Boolean) accept.invoke(recognizer, boost(buf, n), n);
                if (done) {
                    String json = (String) result.invoke(recognizer);
                    String text = textOf(json);
                    if (containsWake(text)) {
                        // (2026-12-06) strict wake: "میرا / میری" in a video or in his normal talk woke her up.
                        // Now she wakes only when (1) the phrase is said ON ITS OWN (nothing else in that piece of speech),
                        // (2) the recognizer is sure of every word, and (3) no video / music is playing on the phone.
                        if (!isWholePhrase(text)) skip("wake ignored: part of a longer sentence: " + text);
                        else if (minConf(json) < 0.70)   /* (2026-12-09) 0.82 → 0.70: a soft voice gives lower scores; the whole-phrase rule still blocks stray words */ skip("wake ignored: not sure enough (" + minConf(json) + ")");
                        else if (mediaPlaying()) skip("wake ignored: a video or music is playing on the phone");
                        else if (micBusy()) skip("wake ignored: another app is using the mic (voice note / voice typing / call)");
                        else onWakeWord();
                    }
                }
            }
        } catch (Throwable t) {
            note("listening stopped: " + t.getClass().getSimpleName());
            running = false;
        } finally {
            try { if (record != null) { record.stop(); record.release(); } } catch (Exception e) { }
            record = null;
        }
    }

    /* soft speech made louder for the recognizer (up to x4, never clipping); loud speech is left as it is */
    static float wkGain = 1f;
    static byte[] boost(byte[] b, int n) {
        int peak = 1;
        for (int i = 0; i + 1 < n; i += 2) { int s = Math.abs((short) ((b[i + 1] << 8) | (b[i] & 0xff))); if (s > peak) peak = s; }
        float want = Math.max(1f, Math.min(4f, 12000f / peak));
        wkGain = want < wkGain ? want : wkGain + (want - wkGain) * 0.3f;   // fall fast, rise slowly
        if (wkGain <= 1.01f) return b;
        byte[] o = new byte[n];
        for (int i = 0; i + 1 < n; i += 2) {
            int s = Math.round(((short) ((b[i + 1] << 8) | (b[i] & 0xff))) * wkGain);
            s = Math.max(-32768, Math.min(32767, s));
            o[i] = (byte) (s & 0xff); o[i + 1] = (byte) ((s >> 8) & 0xff);
        }
        return o;
    }

    static double rms(byte[] b, int n) {
        double sum = 0; int count = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            short s = (short) ((b[i + 1] << 8) | (b[i] & 0xff));
            sum += (double) s * s; count++;
        }
        return count == 0 ? 0 : Math.sqrt(sum / count);
    }

    static String textOf(String json) {
        if (json == null) return "";
        int i = json.indexOf("\"text\"");
        if (i < 0) return "";
        int a = json.indexOf('"', json.indexOf(':', i) + 1);
        int b = json.indexOf('"', a + 1);
        return (a >= 0 && b > a) ? json.substring(a + 1, b).toLowerCase() : "";
    }

    static final String[] PHRASES = {"mayra wake up","hey mayra wake up","hello mayra wake up","mera wake up","hey mera wake up","hello mera wake up"};
    /* the whole piece of speech is just the wake phrase (no [unk] / other words before or after it) */
    static boolean isWholePhrase(String t) {
        String x = t.replace("[unk]", " # ").replaceAll("\\s+", " ").trim();
        for (String p : PHRASES) if (x.equals(p)) return true;
        return false;
    }
    /* the lowest word confidence in a Vosk result ({"result":[{"conf":0.97,...},...],"text":"..."}); 1 when not given */
    static double minConf(String json) {
        if (json == null) return 1;
        double m = 1; boolean any = false; int i = 0;
        while ((i = json.indexOf("\"conf\"", i)) >= 0) {
            int c = json.indexOf(':', i); if (c < 0) break;
            int e = c + 1; while (e < json.length() && " -+.0123456789eE".indexOf(json.charAt(e)) >= 0) e++;
            try { double v = Double.parseDouble(json.substring(c + 1, e).trim()); m = Math.min(m, v); any = true; } catch (Exception ignored) { }
            i = e;
        }
        return any ? m : 1;
    }
    private boolean mediaPlaying() {
        try { android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE); return am != null && am.isMusicActive(); }
        catch (Throwable t) { return false; }
    }

    /* another app records right now (not us), or the phone is in a call / call mode */
    private boolean waFront = false; private long frontReadAt = 0;
    /* the app in front, as Mayra's accessibility service wrote it (read at most once a second) */
    private boolean whatsappFront() {
        long now = System.currentTimeMillis();
        if (now - frontReadAt < 1000) return waFront;
        frontReadAt = now;
        try {
            File f = new File(getFilesDir(), "mayra_front");
            if (!f.exists()) { waFront = false; return false; }
            byte[] b = new byte[Math.min(200, (int) f.length())];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { int n = in.read(b); waFront = n > 0 && new String(b, 0, n, "UTF-8").trim().startsWith("com.whatsapp"); }
        } catch (Throwable t) { waFront = false; }
        return waFront;
    }

    private boolean otherUsesMic() {
        try {
            if (whatsappFront()) return true;   // (2026-12-11) WhatsApp open: keep off the mic, his voice notes stay clean
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            if (am.getMode() != android.media.AudioManager.MODE_NORMAL) return true;
            if (Build.VERSION.SDK_INT >= 24) {
                int mine = record != null ? record.getAudioSessionId() : -1;
                java.util.List<android.media.AudioRecordingConfiguration> l = am.getActiveRecordingConfigurations();
                if (l != null) for (android.media.AudioRecordingConfiguration c : l) {
                    if (c.getClientAudioSessionId() == mine) {
                        if (Build.VERSION.SDK_INT >= 29 && c.isClientSilenced()) return true;   // Android gave the mic to another app
                        continue;
                    }
                    if (c.getClientAudioSource() != 1999) return true;   // 1999 = the phone's own hotword listener
                }
            }
        } catch (Throwable t) { }
        return false;
    }

    /* another app records (WhatsApp voice note, keyboard voice typing, recorder) or a call is on: never wake then */
    private boolean micBusy() {
        try {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            if (am.getMode() != android.media.AudioManager.MODE_NORMAL) return true;
            if (Build.VERSION.SDK_INT >= 24) {
                int mine = record != null ? record.getAudioSessionId() : -1;
                java.util.List<android.media.AudioRecordingConfiguration> l = am.getActiveRecordingConfigurations();
                if (l != null) for (android.media.AudioRecordingConfiguration c : l) {
                    if (c.getClientAudioSessionId() == mine) {   // our own mic was muted because another app took it
                        if (Build.VERSION.SDK_INT >= 29 && c.isClientSilenced()) return true;
                        continue;
                    }
                    if (c.getClientAudioSource() != 1999) return true;   // another app records (1999 = the phone's own hotword listener)
                }
            }
        } catch (Throwable t) { }
        return false;
    }

    static boolean containsWake(String t) {
        return t.contains("wake up") && (t.contains("mayra") || t.contains("mera"));
    }

    private void onWakeWord() {
        long now = System.currentTimeMillis();
        if (now - lastWake < 6000) return;   // one wake, not three for one sentence
        lastWake = now;
        try (OutputStream out = new FileOutputStream(new File(getFilesDir(), "mayra_wake_at"))) {
            out.write(String.valueOf(now).getBytes("UTF-8"));
        } catch (Exception e) { }
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch == null) return;
        launch.putExtra(EXTRA_WAKE, true);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        PendingIntent pi = PendingIntent.getActivity(this, 1, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification n = new NotificationCompat.Builder(this, CH_ALERT)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("مائرہ آپ کو بلا رہی ہے")
                .setContentText("ایپ کھولیں تاکہ بات شروع ہو · Tap to talk")
                .setContentIntent(pi).setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH).build();
        getSystemService(NotificationManager.class).notify(NOTE_ALERT, n);
        try { startActivity(launch); } catch (Exception e) { }   // some devices allow it; the notification is the fallback
    }

    // Copies the model from the app assets into a folder the recognizer can read.
    private Object loadModel() {
        try {
            File dir = new File(getFilesDir(), "model-en-us");
            if (!new File(dir, "conf").exists()) copyAssets("model-en-us", dir);
            Class<?> modelCls = Class.forName("org.vosk.Model");
            return modelCls.getConstructor(String.class).newInstance(dir.getAbsolutePath());
        } catch (Throwable t) {
            return null;
        }
    }

    private void copyAssets(String path, File dest) throws Exception {
        AssetManager am = getAssets();
        String[] list = am.list(path);
        if (list == null || list.length == 0) {
            dest.getParentFile().mkdirs();
            try (InputStream in = am.open(path); OutputStream out = new FileOutputStream(dest)) {
                byte[] b = new byte[8192]; int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            return;
        }
        dest.mkdirs();
        for (String f : list) copyAssets(path + "/" + f, new File(dest, f));
    }

    @Override
    public void onDestroy() {
        running = false;
        try { if (worker != null) worker.interrupt(); } catch (Exception e) { }
        try { handler.removeCallbacksAndMessages(null); } catch (Exception e) { }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
