package com.rjbilal.mayraai;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/* Page side of the floating Mayra bubble (see MayraBubble). */
@CapacitorPlugin(name = "MayraBubble")
public class MayraBubblePlugin extends Plugin {

    @PluginMethod
    public void show(PluginCall call) {
        JSObject o = new JSObject();
        boolean ok = MayraBubble.show();
        o.put("ok", ok);
        if (!ok) o.put("needAccess", true);
        call.resolve(o);
    }

    @PluginMethod
    public void hide(PluginCall call) {
        MayraBubble.hide();
        call.resolve();
    }

    @PluginMethod
    public void speak(PluginCall call) {
        Boolean on = call.getBoolean("on", false);
        Double lv = call.getDouble("level", 0.6);
        MayraBubble.speak(on != null && on, lv == null ? 0.6f : lv.floatValue());
        call.resolve();
    }

    /* Team voice with earphones: the same voice also from the loudspeaker (see MayraTeamSpeaker) */
    @PluginMethod
    public void teamPcm(PluginCall call) {
        JSObject o = new JSObject();
        o.put("played", MayraTeamSpeaker.push(getContext(), call.getString("b64", "")));
        call.resolve(o);
    }

    @PluginMethod
    public void teamFlush(PluginCall call) { MayraTeamSpeaker.flush(); call.resolve(); }

    @PluginMethod
    public void teamStop(PluginCall call) { MayraTeamSpeaker.stop(); call.resolve(); }

    @PluginMethod
    public void headset(PluginCall call) {
        JSObject o = new JSObject();
        o.put("on", MayraTeamSpeaker.headsetOn(getContext()));
        call.resolve(o);
    }

    @PluginMethod
    public void status(PluginCall call) {
        JSObject o = new JSObject();
        o.put("shown", MayraBubble.isShown());
        o.put("access", MayraAccessService.instance != null);
        call.resolve(o);
    }
}
