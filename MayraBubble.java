package com.rjbilal.mayraai;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/*
 * Floating Mayra bubble shown over other apps (for example over a game) while Mayra is live in the background.
 * It is drawn by the accessibility service as an accessibility overlay, so no extra "draw over apps" permission is needed.
 *  - small round Mayra logo, soft (half see-through) while she is quiet so it does not disturb the game
 *  - when she speaks: it brightens, a coloured ring turns and soft waves spread out from its edges
 *  - drag it anywhere; the place is remembered; a short tap opens Mayra
 *  - its size follows the screen (about 11% of the short side)
 */
public class MayraBubble {
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static BubbleView view;
    private static WindowManager.LayoutParams lp;
    private static WindowManager wm;
    private static volatile boolean speaking = false;
    private static volatile float level = 0f;

    public static boolean isShown() { return view != null; }

    public static boolean show() {
        final MayraAccessService s = MayraAccessService.instance;
        if (s == null) return false;
        H.post(new Runnable() { public void run() { showOnMain(s); } });
        return true;
    }

    public static void hide() {
        H.post(new Runnable() { public void run() {
            try { if (view != null && wm != null) wm.removeView(view); } catch (Exception ignored) {}
            view = null; speaking = false;
        } });
    }

    public static void speak(boolean on, float lv) {
        speaking = on;
        level = Math.max(0f, Math.min(1f, lv));
        final BubbleView v = view;
        if (v != null) H.post(new Runnable() { public void run() { v.kick(); } });
    }

    private static void showOnMain(MayraAccessService s) {
        if (view != null) return;
        try {
            wm = (WindowManager) s.getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics dm = s.getResources().getDisplayMetrics();
            int shortSide = Math.min(dm.widthPixels, dm.heightPixels);
            int logo = Math.max(72, Math.round(shortSide * 0.11f));
            int size = Math.round(logo * 1.7f);              // room for the waves around it
            view = new BubbleView(s, logo, size);
            lp = new WindowManager.LayoutParams(size, size,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            SharedPreferences p = s.getSharedPreferences("mayra_bubble", Context.MODE_PRIVATE);
            lp.x = p.getInt("x", dm.widthPixels - size);
            lp.y = p.getInt("y", Math.round(dm.heightPixels * 0.30f));
            clamp(dm, size);
            wm.addView(view, lp);
            view.kick();
        } catch (Exception e) { view = null; }
    }

    private static void clamp(DisplayMetrics dm, int size) {
        int pad = Math.round(size * 0.2f);
        lp.x = Math.max(-pad, Math.min(dm.widthPixels - size + pad, lp.x));
        lp.y = Math.max(-pad, Math.min(dm.heightPixels - size + pad, lp.y));
    }

    private static class BubbleView extends View {
        private final int logo, size;
        private final Paint pImg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pRing = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pWave = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();
        private float alpha = 0.5f, talk = 0f, angle = 0f;
        private long lastFrame = 0;
        private boolean running = false;
        private float downX, downY; private int startX, startY; private long downT; private boolean moved;

        BubbleView(Context c, int logo, int size) {
            super(c);
            this.logo = logo; this.size = size;
            Bitmap b = iconBitmap(c, logo);
            if (b != null) {
                BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                Matrix t = new Matrix(); t.setTranslate((size - logo) / 2f, (size - logo) / 2f); sh.setLocalMatrix(t);
                pImg.setShader(sh);
            } else pImg.setColor(Color.rgb(150, 70, 230));
            pRing.setStyle(Paint.Style.STROKE);
            pRing.setStrokeWidth(Math.max(3f, logo * 0.06f));
            pRing.setShader(new SweepGradient(size / 2f, size / 2f,
                    new int[]{Color.rgb(255, 181, 46), Color.rgb(224, 123, 255), Color.rgb(138, 92, 255), Color.rgb(255, 79, 184), Color.rgb(255, 181, 46)}, null));
            pWave.setStyle(Paint.Style.STROKE);
            pGlow.setShader(new RadialGradient(size / 2f, size / 2f, size / 2f,
                    new int[]{Color.argb(150, 224, 123, 255), Color.argb(70, 255, 79, 184), Color.argb(0, 138, 92, 255)},
                    new float[]{0.45f, 0.7f, 1f}, Shader.TileMode.CLAMP));
        }

        void kick() { if (!running) { running = true; lastFrame = SystemClock.uptimeMillis(); postInvalidateOnAnimation(); } }

        @Override protected void onDraw(Canvas c) {
            long now = SystemClock.uptimeMillis();
            float dt = Math.min(0.05f, (now - lastFrame) / 1000f); lastFrame = now;
            float targetTalk = speaking ? 1f : 0f;
            talk += (targetTalk - talk) * Math.min(1f, dt * 6f);
            float targetA = speaking ? 0.95f : 0.5f;
            alpha += (targetA - alpha) * Math.min(1f, dt * 5f);
            angle = (angle + dt * (40f + 200f * talk)) % 360f;
            float cx = size / 2f, cy = size / 2f, r = logo / 2f;
            int a255 = Math.round(alpha * 255);

            if (talk > 0.02f) {                                   // soft glow + waves while she speaks
                pGlow.setAlpha(Math.round(talk * (150 + 100 * level)));
                c.drawCircle(cx, cy, size / 2f, pGlow);
                float t = (now % 1400L) / 1400f;
                for (int i = 0; i < 3; i++) {
                    float k = (t + i / 3f) % 1f;
                    float rr = r * (1.02f + 0.62f * k);
                    pWave.setStrokeWidth(Math.max(2f, logo * 0.04f * (1f - k)));
                    int col = i == 0 ? Color.rgb(255, 79, 184) : i == 1 ? Color.rgb(224, 123, 255) : Color.rgb(255, 181, 46);
                    pWave.setColor(col);
                    pWave.setAlpha(Math.round(talk * 200 * (1f - k)));
                    c.drawCircle(cx, cy, rr, pWave);
                }
            }
            pImg.setAlpha(a255);
            c.drawCircle(cx, cy, r, pImg);
            c.save();
            c.rotate(angle, cx, cy);
            pRing.setAlpha(Math.round(a255 * (0.7f + 0.3f * talk)));
            c.drawCircle(cx, cy, r, pRing);
            c.restore();

            boolean settling = Math.abs(targetTalk - talk) > 0.01f || Math.abs(targetA - alpha) > 0.01f;
            if (speaking || settling) postInvalidateOnAnimation();
            else running = false;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX(); downY = e.getRawY(); startX = lp.x; startY = lp.y; downT = SystemClock.uptimeMillis(); moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (Math.abs(dx) > 12 || Math.abs(dy) > 12) moved = true;
                    if (moved) {
                        lp.x = startX + Math.round(dx); lp.y = startY + Math.round(dy);
                        clamp(getResources().getDisplayMetrics(), size);
                        try { wm.updateViewLayout(this, lp); } catch (Exception ignored) {}
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (moved) {
                        try {
                            getContext().getSharedPreferences("mayra_bubble", Context.MODE_PRIVATE).edit().putInt("x", lp.x).putInt("y", lp.y).apply();
                        } catch (Exception ignored) {}
                    } else if (SystemClock.uptimeMillis() - downT < 400) {
                        try {
                            Context c = getContext();
                            Intent i = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
                            if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); c.startActivity(i); }
                        } catch (Exception ignored) {}
                    }
                    return true;
            }
            return false;
        }
    }

    private static Bitmap iconBitmap(Context c, int px) {
        try {
            Drawable d = c.getPackageManager().getApplicationIcon(c.getPackageName());
            Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            // adaptive icons carry an outer safe margin: draw a little larger so the face fills the circle
            int extra = Math.round(px * 0.12f);
            d.setBounds(-extra, -extra, px + extra, px + extra);
            d.draw(cv);
            return b;
        } catch (Exception e) { return null; }
    }
}
