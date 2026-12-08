package com.rjbilal.mayraai;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

/*
 * Page side of "Call & message alerts".
 *   Capacitor.Plugins.MayraNotify.config({on, msgs, key, voice, lang, uname, nightQuiet})
 *   .setLive({live})            Mayra is (not) in a live talk: the page speaks / the service speaks
 *   .status()                   {listener, callPerm, battery}
 *   .openListenerSettings() / .requestCallPerm() / .openBattery()
 *   .act({id, action:'answer'|'decline'|'reply', text})
 *   .recent()
 *   event 'notif'  {id, app, who, group, text, kind, canAnswer, canDecline, canReply, repeat}
 */
@CapacitorPlugin(name = "MayraNotify")
public class MayraNotifyPlugin extends Plugin {

    static volatile MayraNotifyPlugin inst;

    @Override public void load() { inst = this; }

    @Override protected void handleOnDestroy() { if (inst == this) inst = null; super.handleOnDestroy(); }

    /* called by the service (any thread); false when the page is not there */
    static boolean emit(JSONObject ev) {
        final MayraNotifyPlugin p = inst;
        if (p == null || p.getBridge() == null) return false;
        try {
            final JSObject o = JSObject.fromJSONObject(ev);
            new Handler(Looper.getMainLooper()).post(() -> { try { p.notifyListeners("notif", o); } catch (Exception ignored) {} });
            return true;
        } catch (Exception e) { return false; }
    }

    /* (2026-12-07) "a notification just came" (any app), sent at once so the page can ignore its beep for a moment */
    static void ping(JSONObject ev) {
        final MayraNotifyPlugin p = inst;
        if (p == null || p.getBridge() == null) return;
        try {
            final JSObject o = JSObject.fromJSONObject(ev);
            new Handler(Looper.getMainLooper()).post(() -> { try { p.notifyListeners("ping", o); } catch (Exception ignored) {} });
        } catch (Exception ignored) {}
    }

    private SharedPreferences sp() { return MayraNotifyService.prefs(getContext()); }

    @PluginMethod
    public void config(PluginCall call) {
        SharedPreferences.Editor ed = sp().edit();
        if (call.getData().has("on")) ed.putBoolean("on", Boolean.TRUE.equals(call.getBoolean("on", false)));
        if (call.getData().has("msgs")) ed.putBoolean("msgs", Boolean.TRUE.equals(call.getBoolean("msgs", true)));
        if (call.getData().has("nightQuiet")) ed.putBoolean("nightQuiet", Boolean.TRUE.equals(call.getBoolean("nightQuiet", true)));
        if (call.getData().has("geminiVoice")) ed.putBoolean("geminiVoice", Boolean.TRUE.equals(call.getBoolean("geminiVoice", true)));
        String[] keys = {"key", "key2", "key3", "key4", "key5", "voice", "lang", "uname"};
        for (String k : keys) if (call.getData().has(k)) ed.putString(k, call.getString(k, ""));
        ed.apply();
        if (Boolean.TRUE.equals(call.getBoolean("on", false)) && Build.VERSION.SDK_INT >= 24) {
            try { NotificationListenerService.requestRebind(new ComponentName(getContext(), MayraNotifyService.class)); } catch (Exception ignored) {}
        }
        call.resolve(statusObj());
    }

    @PluginMethod
    public void setLive(PluginCall call) {
        boolean live = Boolean.TRUE.equals(call.getBoolean("live", false));
        sp().edit().putBoolean("live", live).putLong("liveAt", System.currentTimeMillis()).apply();
        if (live && MayraNotifyService.inst != null) MayraNotifyService.inst.stopVoice();
        call.resolve();
    }

    private boolean listenerOn() {
        try {
            String flat = Settings.Secure.getString(getContext().getContentResolver(), "enabled_notification_listeners");
            return flat != null && flat.contains(getContext().getPackageName());
        } catch (Exception e) { return false; }
    }

    private boolean callPermOn() {
        if (Build.VERSION.SDK_INT < 26) return true;
        return ContextCompat.checkSelfPermission(getContext(), Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean batteryFree() {
        try {
            PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getContext().getPackageName());
        } catch (Exception e) { return false; }
    }

    private JSObject statusObj() {
        JSObject o = new JSObject();
        o.put("listener", listenerOn());
        o.put("connected", MayraNotifyService.inst != null);
        o.put("callPerm", callPermOn());
        o.put("battery", batteryFree());
        o.put("on", sp().getBoolean("on", false));
        o.put("ttsErr", sp().getString("ttsErr", ""));
        o.put("ttsModel", sp().getString("ttsModel", ""));
        o.put("voiceLast", sp().getString("voiceLast", ""));
        return o;
    }

    @PluginMethod
    public void status(PluginCall call) { call.resolve(statusObj()); }

    @PluginMethod
    public void openListenerSettings(PluginCall call) {
        try {
            Intent i = new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) { call.reject(String.valueOf(e.getMessage())); }
    }

    @PluginMethod
    public void requestCallPerm(PluginCall call) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && getActivity() != null)
                ActivityCompat.requestPermissions(getActivity(), new String[]{Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_PHONE_STATE}, 7713);
            call.resolve(statusObj());
        } catch (Exception e) { call.reject(String.valueOf(e.getMessage())); }
    }

    @PluginMethod
    public void openBattery(PluginCall call) {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getContext().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getContext().getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(i);
                call.resolve();
            } catch (Exception e2) { call.reject(String.valueOf(e2.getMessage())); }
        }
    }

    @PluginMethod
    public void act(PluginCall call) {
        int id = call.getInt("id", 0);
        String action = call.getString("action", "");
        String text = call.getString("text", "");
        JSONObject r = MayraNotifyService.act(getContext(), id, action, text);
        try { call.resolve(JSObject.fromJSONObject(r)); } catch (Exception e) { call.reject(String.valueOf(e.getMessage())); }
    }

    @PluginMethod
    public void recent(PluginCall call) {
        JSONArray a = MayraNotifyService.recent();
        JSObject o = new JSObject();
        o.put("events", a);
        call.resolve(o);
    }

    @PluginMethod
    public void allRecent(PluginCall call) {
        JSObject o = new JSObject();
        o.put("items", MayraNotifyService.allRecent());
        call.resolve(o);
    }

    @PluginMethod
    public void stopVoice(PluginCall call) {
        if (MayraNotifyService.inst != null) MayraNotifyService.inst.stopVoice();
        call.resolve();
    }
}
