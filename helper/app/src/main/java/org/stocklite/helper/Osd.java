package org.stocklite.helper;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * What the helper itself draws over the screen: the brightness bar (side button + volume), and a plain
 * "Setting the lights" cover while it works through Anbernic's own light page. Touches go through both.
 */
final class Osd {
    private final AccessibilityService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Face bar, cover;                     // main thread only
    private final Runnable barOff = () -> { remove(bar); bar = null; };

    Osd(AccessibilityService service) { this.service = service; }

    void bar(int percent) {
        main.post(() -> {
            if (bar == null) bar = add(false);
            if (bar != null) { bar.percent = percent; bar.invalidate(); }
            main.removeCallbacks(barOff);
            main.postDelayed(barOff, 1300);
        });
    }

    void cover(boolean on) {
        main.post(() -> {
            if (on && cover == null) cover = add(true);
            else if (!on && cover != null) { remove(cover); cover = null; }
        });
    }

    void close() { main.post(() -> { remove(bar); remove(cover); bar = cover = null; }); }

    private WindowManager wm() { return (WindowManager) service.getSystemService(Context.WINDOW_SERVICE); }

    private Face add(boolean full) {
        try {
            Face f = new Face(service, full);
            int w = wm().getCurrentWindowMetrics().getBounds().width();
            f.unit = w / 960f;
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                    full ? WindowManager.LayoutParams.MATCH_PARENT : Math.round(520 * f.unit),
                    full ? WindowManager.LayoutParams.MATCH_PARENT : Math.round(104 * f.unit),
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    full ? PixelFormat.OPAQUE : PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            if (!full) p.y = Math.round(36 * f.unit);
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            wm().addView(f, p);
            return f;
        } catch (Exception e) {
            android.util.Log.w("StockOSLiteBlueHelper", "overlay refused", e);
            return null;
        }
    }

    private void remove(Face f) {
        if (f != null) try { wm().removeView(f); } catch (Exception ignored) { }
    }

    private static final class Face extends View {
        final boolean full;
        float unit = 1f;
        int percent;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Face(Context c, boolean full) { super(c); this.full = full; }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (full) {
                c.drawColor(0xFF101217);
                p.setColor(0xFFF5F7FC); p.setTextAlign(Paint.Align.CENTER); p.setFakeBoldText(true); p.setTextSize(36 * unit);
                c.drawText("Setting the stick lights\u2026", w / 2, h / 2, p);
                p.setColor(0xFFB2BDCC); p.setFakeBoldText(false); p.setTextSize(22 * unit);
                c.drawText("This takes a few seconds", w / 2, h / 2 + 42 * unit, p);
                return;
            }
            r.set(0, 0, w, h); p.setColor(0xF0101217); c.drawRoundRect(r, 22 * unit, 22 * unit, p);
            p.setColor(0xFFF5F7FC); p.setFakeBoldText(true); p.setTextSize(26 * unit);
            p.setTextAlign(Paint.Align.LEFT); c.drawText("Screen brightness", 28 * unit, 42 * unit, p);
            p.setTextAlign(Paint.Align.RIGHT); c.drawText(percent + "%", w - 28 * unit, 42 * unit, p);
            float l = 28 * unit, t = 62 * unit, b = 82 * unit, e = w - 28 * unit, k = 10 * unit;
            r.set(l, t, e, b); p.setColor(0xFF303744); c.drawRoundRect(r, k, k, p);
            r.set(l, t, Math.max(l + 2 * k, l + (e - l) * percent / 100f), b); p.setColor(0xFF006EFF); c.drawRoundRect(r, k, k, p);
        }
    }
}