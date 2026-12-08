package com.rjbilal.mayra;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.os.Build;
import android.util.Base64;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

@CapacitorPlugin(
        name = "MayraAccess",
        permissions = {@Permission(strings = {Manifest.permission.READ_CONTACTS}, alias = "contacts")}
)
public class MayraAccessPlugin extends Plugin {

    @PluginMethod
    public void isEnabled(PluginCall call) {
        JSObject o = new JSObject();
        o.put("enabled", MayraAccessService.instance != null);
        call.resolve(o);
    }

    @PluginMethod
    public void openSettings(PluginCall call) {
        Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(i);
        call.resolve();
    }

    @PluginMethod
    public void arm(PluginCall call) {
        String t = call.getString("task", "send");
        MayraAccessService.arm(t);
        call.resolve();
    }

    @PluginMethod
    public void uiRead(PluginCall call) {
        org.json.JSONArray a = MayraAccessService.readScreen();
        if (a == null) { call.reject("not enabled"); return; }
        JSObject o = new JSObject();
        o.put("items", a);
        call.resolve(o);
    }

    @PluginMethod
    public void uiClick(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.clickLabel(call.getString("label", "")));
        call.resolve(o);
    }

    @PluginMethod
    public void uiSwipe(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.swipe(call.getString("dir", "up")));
        call.resolve(o);
    }

    @PluginMethod
    public void uiType(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.typeText(call.getString("text", "")));
        call.resolve(o);
    }

    // (2026-12-08) Notification Effect: its own settings, saved where the notification service can read them
    @PluginMethod
    public void fxSet(PluginCall call) {
        android.content.SharedPreferences.Editor e = getContext().getSharedPreferences("mayra_fx", 0).edit();
        e.putBoolean("on", Boolean.TRUE.equals(call.getBoolean("on", false)));
        e.putString("style", call.getString("style", "flow"));
        e.putString("colors", call.getString("colors", ""));
        e.putInt("speed", call.getInt("speed", 3));
        e.putInt("dur", call.getInt("dur", 4));
        e.putInt("width", call.getInt("width", 4));
        e.putBoolean("wake", !Boolean.FALSE.equals(call.getBoolean("wake", true)));
        e.putBoolean("pill", !Boolean.FALSE.equals(call.getBoolean("pill", true)));
        e.putString("apps", call.getString("apps", "all"));
        e.apply();
        JSObject o = new JSObject(); o.put("ok", true); o.put("access", MayraAccessService.instance != null);
        call.resolve(o);
    }

    @PluginMethod
    public void fxTest(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.fxTest(getContext()));
        o.put("access", MayraAccessService.instance != null);
        call.resolve(o);
    }

    @PluginMethod
    public void uiGlobal(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.global(call.getString("action", "back")));
        call.resolve(o);
    }

    @PluginMethod
    public void disarm(PluginCall call) {
        MayraAccessService.task = null;
        call.resolve();
    }

    @PluginMethod
    public void torch(PluginCall call) {
        JSObject o = new JSObject();
        try {
            android.hardware.camera2.CameraManager cm = (android.hardware.camera2.CameraManager) getContext().getSystemService(android.content.Context.CAMERA_SERVICE);
            cm.setTorchMode(cm.getCameraIdList()[0], Boolean.TRUE.equals(call.getBoolean("on", true)));
            o.put("ok", true);
        } catch (Exception e) { o.put("ok", false); }
        call.resolve(o);
    }

    @PluginMethod
    public void setVolume(PluginCall call) {
        JSObject o = new JSObject();
        try {
            android.media.AudioManager am = (android.media.AudioManager) getContext().getSystemService(android.content.Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            Integer lv = call.getInt("level", 50);
            int l = lv == null ? 50 : lv;
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.max(0, Math.min(max, Math.round(max * l / 100f))), 0);
            o.put("ok", true);
        } catch (Exception e) { o.put("ok", false); }
        call.resolve(o);
    }

    @PluginMethod
    public void getContacts(PluginCall call) {
        if (getPermissionState("contacts") != PermissionState.GRANTED) {
            requestPermissionForAlias("contacts", call, "contactsResult");
            return;
        }
        doContacts(call);
    }

    @PermissionCallback
    private void contactsResult(PluginCall call) {
        if (getPermissionState("contacts") != PermissionState.GRANTED) {
            call.reject("Contacts permission denied");
            return;
        }
        doContacts(call);
    }

    private void doContacts(PluginCall call) {
        JSArray arr = new JSArray();
        Cursor c = null;
        try {
            c = getContext().getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC");
            if (c != null) {
                while (c.moveToNext()) {
                    String n = c.getString(0);
                    String p = c.getString(1);
                    if (n == null || p == null) continue;
                    JSObject o = new JSObject();
                    o.put("n", n);
                    o.put("p", p);
                    arr.put(o);
                }
            }
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
            return;
        } finally {
            if (c != null) c.close();
        }
        JSObject res = new JSObject();
        res.put("contacts", arr);
        call.resolve(res);
    }

    @PluginMethod
    public void openUri(PluginCall call) {
        String uri = call.getString("uri", "");
        String pkg = call.getString("pkg", "");
        JSObject o = new JSObject();
        String[] pkgs = pkg.isEmpty() ? new String[]{""} : pkg.split(",");
        for (String p : pkgs) {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
            if (!p.isEmpty()) i.setPackage(p);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (startAny(i)) { o.put("ok", true); call.resolve(o); return; }
        }
        o.put("ok", false);
        call.resolve(o);
    }

    // (2026-12-02) every app on the phone that has an icon: name + package, so any app can be opened by its name
    @PluginMethod
    public void apps(PluginCall call) {
        JSObject o = new JSObject();
        JSArray arr = new JSArray();
        try {
            PackageManager pm = getContext().getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> list = pm.queryIntentActivities(main, 0);
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            for (android.content.pm.ResolveInfo ri : list) {
                String p = ri.activityInfo.packageName;
                if (!seen.add(p)) continue;
                JSObject a = new JSObject();
                a.put("name", String.valueOf(ri.loadLabel(pm)));
                a.put("pkg", p);
                arr.put(a);
            }
        } catch (Exception ignored) {}
        o.put("apps", arr);
        call.resolve(o);
    }

    @PluginMethod
    public void openApp(PluginCall call) {
        JSObject o = new JSObject();
        for (String p : call.getString("pkg", "").split(",")) {
            if (p.isEmpty()) continue;
            Intent i = getContext().getPackageManager().getLaunchIntentForPackage(p);
            if (i == null) continue;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (startAny(i)) { o.put("ok", true); call.resolve(o); return; }
        }
        o.put("ok", false);
        call.resolve(o);
    }

    private boolean startAny(Intent i) {
        MayraAccessService s = MayraAccessService.instance;
        if (s != null) { try { s.startActivity(i); return true; } catch (Exception ignored) {} }
        try { getContext().startActivity(i); return true; } catch (Exception e) { return false; }
    }

    @PluginMethod
    public void whatsappCall(PluginCall call) {
        String number = call.getString("number", "");
        boolean video = Boolean.TRUE.equals(call.getBoolean("video", false));
        if (getContext().checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            call.reject("no contacts permission");
            return;
        }
        String digits = number.replaceAll("\\D", "");
        if (digits.length() > 10) digits = digits.substring(digits.length() - 10);
        String mime = video
                ? "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
                : "vnd.android.cursor.item/vnd.com.whatsapp.voip.call";
        long id = -1;
        Cursor c = null;
        try {
            c = getContext().getContentResolver().query(
                    ContactsContract.Data.CONTENT_URI,
                    new String[]{ContactsContract.Data._ID, ContactsContract.Data.DATA1},
                    ContactsContract.Data.MIMETYPE + "=?",
                    new String[]{mime}, null);
            if (c != null) {
                while (c.moveToNext()) {
                    String d = c.getString(1);
                    if (d != null && d.contains(digits)) { id = c.getLong(0); break; }
                }
            }
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
            return;
        } finally {
            if (c != null) c.close();
        }
        if (id < 0) { call.reject("contact not found in WhatsApp"); return; }
        if (MayraAccessService.instance != null) MayraAccessService.arm("confirm");
        String lastErr = "WhatsApp not installed";
        for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.parse("content://com.android.contacts/data/" + id), mime);
            i.setPackage(pkg);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                getContext().startActivity(i);
                call.resolve();
                return;
            } catch (Exception e) {
                lastErr = String.valueOf(e.getMessage());
            }
        }
        call.reject(lastErr);
    }

    // ---------- (2026-11-27) WhatsApp voice note ----------
    @PluginMethod
    public void waVoiceFind(PluginCall call) {
        JSObject o = new JSObject();
        float[] b = MayraAccessService.findWaVoiceButton();
        o.put("ok", b != null);
        if (b != null) { o.put("x", b[0]); o.put("y", b[1]); o.put("byId", b[2] > 0); }
        call.resolve(o);
    }

    @PluginMethod
    public void waVoiceStart(PluginCall call) {
        JSObject o = new JSObject();
        float[] b = MayraAccessService.findWaVoiceButton();
        if (b == null) { o.put("ok", false); o.put("error", "WhatsApp mic button not found"); call.resolve(o); return; }
        o.put("ok", MayraAccessService.voiceHoldStart(b[0], b[1]));
        call.resolve(o);
    }

    @PluginMethod
    public void waVoiceLockNow(PluginCall call) {
        JSObject o = new JSObject();
        float[] b = MayraAccessService.findWaVoiceButton();
        if (b == null) { o.put("ok", false); o.put("error", "WhatsApp mic button not found"); call.resolve(o); return; }
        Double dy = call.getDouble("dy", 0.0);
        o.put("ok", MayraAccessService.voiceLockGesture(b[0], b[1], dy == null ? 0f : dy.floatValue()));
        call.resolve(o);
    }

    @PluginMethod
    public void waVoiceCancel(PluginCall call) {
        JSObject o = new JSObject();
        float[] b = MayraAccessService.findWaVoiceButton();
        if (b == null) { o.put("ok", false); call.resolve(o); return; }
        o.put("ok", MayraAccessService.voiceCancelGesture(b[0], b[1]));
        call.resolve(o);
    }

    // (2026-12-02) restored: these 9 were in the 11-22 build and got lost later — Mayra's eyes (uiMap), typing (uiKeyboard), taps by place, scroll, screenshot
    @PluginMethod
    public void uiMap(PluginCall call) {
        org.json.JSONObject m = MayraAccessService.screenMap();
        if (m == null) { call.reject("not enabled"); return; }
        try { call.resolve(JSObject.fromJSONObject(m)); } catch (Exception e) { call.reject(String.valueOf(e.getMessage())); }
    }

    @PluginMethod
    public void uiTapAt(PluginCall call) {
        JSObject o = new JSObject();
        Double x = call.getDouble("x", 50.0), y = call.getDouble("y", 50.0);
        o.put("ok", MayraAccessService.tapPercent(x == null ? 50f : x.floatValue(), y == null ? 50f : y.floatValue()));
        call.resolve(o);
    }

    @PluginMethod
    public void uiKeyboard(PluginCall call) {
        JSObject o = new JSObject();
        String mode = call.getString("mode", "replace");
        if ("read".equals(mode)) {
            String t = MayraAccessService.imeRead();
            o.put("ok", t != null);
            if (t != null) o.put("text", t);
        } else {
            boolean ok = MayraAccessService.imeWrite(call.getString("text", ""), mode);
            o.put("ok", ok);
            String t = ok ? MayraAccessService.imeRead() : null;
            if (t != null) o.put("text", t);
        }
        o.put("ready", MayraAccessService.imeReady());
        call.resolve(o);
    }

    @PluginMethod
    public void uiScroll(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.scroll(call.getString("dir", "down")));
        call.resolve(o);
    }

    @PluginMethod
    public void uiSnap(final PluginCall call) {
        MayraAccessService.snap(new MayraAccessService.SnapResult() {
            @Override
            public void done(String b64, String error) {
                JSObject o = new JSObject();
                o.put("ok", b64 != null);
                if (b64 != null) o.put("data", b64);
                if (error != null) o.put("error", error);
                call.resolve(o);
            }
        });
    }

    @PluginMethod
    public void uiSubmit(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.submit());
        call.resolve(o);
    }

    @PluginMethod
    public void uiFill(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.fillField(call.getString("label", ""), call.getString("text", "")));
        call.resolve(o);
    }

    @PluginMethod
    public void uiEnter(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.imeEnter());
        call.resolve(o);
    }

    @PluginMethod
    public void uiDoubleTap(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.doubleTap());
        call.resolve(o);
    }

    // ===== (2026-12-03) Game Buddy mic: listen with the VOICE_RECOGNITION source from the app that owns Mayra's
    // accessibility service. Android's compatibility rules (CDD 5.4.5) let an accessibility service capture this way
    // at the same time as another app — even one using a private VOICE_COMMUNICATION mic like PUBG voice chat.
    // And it never takes the mic away from PUBG. Each 40 ms of 16 kHz PCM goes to the page as an "a11yMic" event;
    // "silent" tells the page when Android is giving us only silence (this phone does not share).
    private volatile AudioRecord micRec;
    private volatile Thread micThread;
    private volatile boolean micOn = false;
    private volatile long micFrames = 0, micZero = 0;
    private AcousticEchoCanceler micAec;

    @PluginMethod
    public void a11yMicStart(PluginCall call) {
        JSObject o = new JSObject();
        if (micOn) { o.put("ok", true); o.put("already", true); call.resolve(o); return; }
        try {
            final int rate = 16000;
            int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord r;
            if (Build.VERSION.SDK_INT >= 30) {
                r = new AudioRecord.Builder()
                        .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                        .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                        .setBufferSizeInBytes(Math.max(min, rate))
                        .setPrivacySensitive(false)   // shareable: we must never take the mic from PUBG
                        .build();
            } else {
                r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, rate));
            }
            if (r.getState() != AudioRecord.STATE_INITIALIZED) { r.release(); o.put("ok", false); o.put("error", "mic could not start"); call.resolve(o); return; }
            boolean aec = false;
            try { if (AcousticEchoCanceler.isAvailable()) { micAec = AcousticEchoCanceler.create(r.getAudioSessionId()); if (micAec != null) { micAec.setEnabled(true); aec = true; } } } catch (Exception ignored) {}
            r.startRecording();
            micRec = r; micOn = true; micFrames = 0; micZero = 0;
            micThread = new Thread(new Runnable() { public void run() {
                short[] buf = new short[640];   // 40 ms
                byte[] bytes = new byte[1280];
                while (micOn && micRec != null) {
                    int n;
                    try { n = micRec.read(buf, 0, buf.length); } catch (Exception e) { break; }
                    if (n <= 0) continue;
                    long sum = 0; int peak = 0;
                    for (int i = 0; i < n; i++) { int v = buf[i]; bytes[2 * i] = (byte) (v & 0xff); bytes[2 * i + 1] = (byte) ((v >> 8) & 0xff); int a = Math.abs(v); sum += a; if (a > peak) peak = a; }
                    micFrames++;
                    if (peak == 0) micZero++; else micZero = 0;   // Android gives exact zeros when it silences an app
                    JSObject e = new JSObject();
                    e.put("d", Base64.encodeToString(bytes, 0, n * 2, Base64.NO_WRAP));
                    e.put("silent", micZero > 25);               // ~1 s of pure zeros
                    notifyListeners("a11yMic", e);
                }
            }}, "MayraA11yMic");
            micThread.start();
            o.put("ok", true); o.put("aec", aec); o.put("source", "VOICE_RECOGNITION");
        } catch (SecurityException se) { o.put("ok", false); o.put("error", "microphone permission"); }
        catch (Exception ex) { o.put("ok", false); o.put("error", String.valueOf(ex.getMessage())); }
        call.resolve(o);
    }

    @PluginMethod
    public void a11yMicStop(PluginCall call) {
        micOn = false;
        try { if (micRec != null) { micRec.stop(); micRec.release(); } } catch (Exception ignored) {}
        try { if (micAec != null) micAec.release(); } catch (Exception ignored) {}
        micRec = null; micAec = null;
        JSObject o = new JSObject(); o.put("ok", true); call.resolve(o);
    }

    @PluginMethod
    public void a11yMicState(PluginCall call) {
        JSObject o = new JSObject(); o.put("on", micOn); o.put("frames", micFrames); o.put("silent", micZero > 25); call.resolve(o);
    }

    @PluginMethod
    public void learnStart(PluginCall call) {
        MayraAccessService.learnStart();
        JSObject o = new JSObject(); o.put("ok", MayraAccessService.instance != null); call.resolve(o);
    }

    @PluginMethod
    public void learnStop(PluginCall call) {
        JSObject o = new JSObject();
        try { o.put("steps", new JSArray(MayraAccessService.learnStop().toString())); } catch (Exception e) { o.put("steps", new JSArray()); }
        call.resolve(o);
    }

    @PluginMethod
    public void learnState(PluginCall call) {
        JSObject o = new JSObject(); o.put("learning", MayraAccessService.learning); o.put("count", MayraAccessService.learnCount()); call.resolve(o);
    }

    @PluginMethod
    public void nodeAct(PluginCall call) {
        JSObject o = new JSObject();
        String r = MayraAccessService.nodeAct(call.getString("id", ""), call.getString("text", ""), call.getString("desc", ""), Boolean.TRUE.equals(call.getBoolean("long", false)));
        o.put("ok", "ok".equals(r)); o.put("result", r); call.resolve(o);
    }

    @PluginMethod
    public void waVoiceStop(PluginCall call) {
        MayraAccessService.voiceHoldStop();
        JSObject o = new JSObject();
        o.put("ok", true);
        call.resolve(o);
    }

    @PluginMethod
    public void waVoiceLock(PluginCall call) {
        JSObject o = new JSObject();
        Double dy = call.getDouble("dy", 0.0);
        o.put("ok", MayraAccessService.voiceLock(dy == null ? 0f : dy.floatValue()));
        call.resolve(o);
    }

    @PluginMethod
    public void ttWatch(PluginCall call) {
        Double ms = call.getDouble("ms", 300000.0);
        MayraAccessService.ttStart(call.getString("handle", "mayra.ai.pro"), ms == null ? 300000L : ms.longValue());
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.instance != null);
        call.resolve(o);
    }

    @PluginMethod
    public void ttState(PluginCall call) {
        JSObject o = new JSObject();
        o.put("sawProfile", MayraAccessService.ttSawProfile);
        o.put("following", MayraAccessService.ttFollowing);
        o.put("sawFollowButton", MayraAccessService.ttSawFollowBtn);
        call.resolve(o);
    }

    @PluginMethod
    public void waVoiceState(PluginCall call) {
        JSObject o = new JSObject();
        o.put("holding", MayraAccessService.holding);
        o.put("locked", MayraAccessService.locked);
        call.resolve(o);
    }

    @PluginMethod
    public void hideKeyboard(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", MayraAccessService.hideKeyboard());
        call.resolve(o);
    }

    @PluginMethod
    public void waInstalled(PluginCall call) {
        JSObject o = new JSObject();
        PackageManager pm = getContext().getPackageManager();
        o.put("normal", pm.getLaunchIntentForPackage("com.whatsapp") != null);
        o.put("business", pm.getLaunchIntentForPackage("com.whatsapp.w4b") != null);
        call.resolve(o);
    }
}
