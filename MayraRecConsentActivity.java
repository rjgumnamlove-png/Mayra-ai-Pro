package com.rjbilal.mayraai;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;

/*
 * A tiny see-through screen, in its own task, that only asks Android's "start recording" permission.
 * Used when Mayra is behind another app (for example a game): the permission shows over the game,
 * and when it closes the game is still in front — the user never has to go back into Mayra.
 */
public class MayraRecConsentActivity extends Activity {
    public interface Cb { void done(int code, Intent data); }
    static volatile Cb cb;
    private static final int REQ = 7311;
    private boolean asked = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) asked = b.getBoolean("asked", false);
        if (asked) return;
        try {
            MediaProjectionManager m = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            asked = true;
            startActivityForResult(m.createScreenCaptureIntent(), REQ);
        } catch (Exception e) {
            send(Activity.RESULT_CANCELED, null);
            finish();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("asked", asked);
    }

    @Override
    protected void onActivityResult(int req, int code, Intent data) {
        super.onActivityResult(req, code, data);
        if (req != REQ) return;
        send(code, data);
        finish();
        overridePendingTransition(0, 0);
    }

    private static void send(int code, Intent data) {
        Cb c = cb; cb = null;
        if (c != null) { try { c.done(code, data); } catch (Exception ignored) {} }
    }
}
