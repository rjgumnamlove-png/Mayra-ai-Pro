package com.rjbilal.mayraai;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.util.Base64;

import java.util.concurrent.LinkedBlockingQueue;

/*
 * "Team voice" with earphones on: Mayra's voice still plays in the earphones (from the page),
 * and this plays the SAME voice from the phone's own loudspeaker at the same time, so the phone's
 * microphone (used by the game) can pick it up and the teammates hear her.
 * It only plays when earphones / a headset are connected; without them the page's sound already
 * comes from the speaker, so nothing is doubled.
 */
public class MayraTeamSpeaker {
    private static final int RATE = 24000;
    private static final LinkedBlockingQueue<byte[]> Q = new LinkedBlockingQueue<>();
    private static volatile AudioTrack track;
    private static volatile Thread worker;
    private static volatile long gen = 0;

    public static boolean headsetOn(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                int t = d.getType();
                if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        || t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || t == AudioDeviceInfo.TYPE_USB_HEADSET) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private static AudioDeviceInfo speaker(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
                if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return d;
        } catch (Exception ignored) {}
        return null;
    }

    /** returns false when no headset is connected (nothing played) */
    public static boolean push(Context c, String b64) {
        if (!headsetOn(c)) return false;
        try { Q.offer(Base64.decode(b64, Base64.DEFAULT)); } catch (Exception e) { return false; }
        ensure(c);
        return true;
    }

    public static void flush() {
        gen++;
        Q.clear();
        AudioTrack t = track;
        if (t != null) { try { t.pause(); t.flush(); t.play(); } catch (Exception ignored) {} }
    }

    public static void stop() {
        gen++;
        Q.clear();
        AudioTrack t = track; track = null;
        if (t != null) { try { t.stop(); } catch (Exception ignored) {} try { t.release(); } catch (Exception ignored) {} }
        Thread w = worker; worker = null;
        if (w != null) w.interrupt();
    }

    private static synchronized void ensure(final Context c) {
        if (worker != null && track != null) return;
        try {
            int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioTrack t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(Math.max(min * 2, RATE)).build();
            AudioDeviceInfo sp = speaker(c);
            if (sp != null) t.setPreferredDevice(sp);   // the loudspeaker, even with earphones in
            t.play();
            track = t;
        } catch (Exception e) { track = null; return; }
        Thread w = new Thread(new Runnable() { public void run() {
            while (worker == Thread.currentThread()) {
                try {
                    byte[] b = Q.take();
                    long g = gen;
                    AudioTrack t = track;
                    if (t == null) break;
                    if (g == gen) t.write(b, 0, b.length);   // blocking write keeps the voice in time
                } catch (InterruptedException ie) { break; } catch (Exception ignored) {}
            }
        } }, "mayra-team-speaker");
        worker = w;
        w.start();
    }
}
