package com.rjbilal.mayraai;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Build;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.io.File;
import java.io.FileInputStream;

// (2026-12-04) "Hi Mayra" wake service on/off, the wake flag, and the "both speakers" audio switch.
// The wake service runs in its own process (":wake"), so it keeps listening after "Exit app";
// it leaves a small file when it hears the wake word, and the page reads that file here.
@CapacitorPlugin(name = "MayraSpeech")
public class MayraSpeech extends Plugin {

    @PluginMethod
    public void start(PluginCall call) {
        try {
            Intent i = new Intent(getContext(), MayraWakeService.class);
            if (Build.VERSION.SDK_INT >= 26) getContext().startForegroundService(i);
            else getContext().startService(i);
            call.resolve();
        } catch (Exception e) {
            call.reject("could not start: " + e.getMessage());
        }
    }

    @PluginMethod
    public void stop(PluginCall call) {
        try { getContext().stopService(new Intent(getContext(), MayraWakeService.class)); } catch (Exception e) { }
        call.resolve();
    }

    // True once, within 90 seconds of a wake (so the page can start the talk straight away)
    @PluginMethod
    public void consumeWake(PluginCall call) {
        JSObject o = new JSObject();
        boolean w = false;
        try {
            File f = new File(getContext().getFilesDir(), "mayra_wake_at");
            if (f.exists()) {
                w = System.currentTimeMillis() - f.lastModified() < 90000;
                f.delete();
            }
        } catch (Exception e) { }
        o.put("wake", w);
        call.resolve(o);
    }

    // Is the free offline model in this APK, and did the service report a problem?
    @PluginMethod
    public void state(PluginCall call) {
        JSObject o = new JSObject();
        boolean model = false;
        try {
            String[] l = getContext().getAssets().list("model-en-us");
            model = l != null && l.length > 0;
        } catch (Exception e) { }
        boolean lib = false;
        try { Class.forName("org.vosk.Model"); lib = true; } catch (Throwable t) { }
        String err = "";
        try {
            File f = new File(getContext().getFilesDir(), "mayra_wake_err");
            if (f.exists()) {
                FileInputStream in = new FileInputStream(f);
                byte[] b = new byte[(int) Math.min(f.length(), 400)];
                int n = in.read(b);
                in.close();
                if (n > 0) err = new String(b, 0, n, "UTF-8");
            }
        } catch (Exception e) { }
        o.put("model", model);
        o.put("lib", lib);
        o.put("error", err);
        call.resolve(o);
    }

    // Both speakers: during a talk the WebView puts the phone in "call" mode (only the bottom speaker).
    // This asks for normal (media) mode, which on stereo phones plays from the top and bottom speakers.
    @PluginMethod
    public void setStereo(PluginCall call) {
        boolean on = Boolean.TRUE.equals(call.getBoolean("on", false));
        JSObject o = new JSObject();
        try {
            AudioManager am = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                if (on && am.getMode() != AudioManager.MODE_NORMAL) {
                    am.setMode(AudioManager.MODE_NORMAL);
                    o.put("changed", true);
                }
                o.put("mode", am.getMode());
            }
        } catch (Exception e) {
            o.put("error", String.valueOf(e));
        }
        call.resolve(o);
    }
}
