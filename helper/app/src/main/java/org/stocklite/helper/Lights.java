package org.stocklite.helper;

import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The stick lights. Only Anbernic's own Control app can drive them and it keeps the settings to itself, so this
 * presses the buttons of its page (Control Center > Device > Control > Stick LED) the way you would, behind a
 * plain cover. Only when frontBlue asks (LightsProvider). Runs on the helper's worker thread.
 */
final class Lights {
    private static final String PKG = "com.anbernic.control", ID = PKG + ":id/";
    static final String[] BRIGHT = { "Low", "Mid", "High" };

    /** Last result, read by frontBlue. Keys: busy, ok, why, and what the page really shows (on, bright, effect, speed, c1, c2). */
    static volatile Bundle state = new Bundle();

    private static final class N {
        String text, id; Rect r = new Rect(); boolean checked; AccessibilityNodeInfo node;
        boolean is(String t, String i) { return t.equals(text) && i.equals(id); }
    }
    private static final class Stop extends Exception { Stop(String m) { super(m); } }

    private final KeyService s;
    private List<N> now = new ArrayList<>();
    private boolean touched;

    Lights(KeyService s) { this.s = s; }

    void run(Bundle want) {
        long t0 = SystemClock.uptimeMillis();
        Bundle out = new Bundle();
        try {
            openPage();
            N sw = need("switch of Enable", () -> besideSwitch("Enable"));
            boolean on = want.getBoolean("on", true);
            if (sw.checked != on) {
                click(sw);
                need("Enable switched", () -> { N x = besideSwitch("Enable"); return x != null && x.checked == on ? x : null; });
            }
            out.putBoolean("on", on);
            if (on) {
                choose("Brightness", want.getString("bright"));
                choose("Effect", want.getString("effect"));
                if (want.containsKey("speed")) choose(row("Breath Speed"), want.getString("speed"));
                // Breathe has Color 1 + 2, Chase Foreground + Background, Steady and Game one Color.
                if (want.containsKey("c1")) colour(row("Color 1", "Foreground", "Color"), want.getInt("c1"));
                if (want.containsKey("c2")) colour(row("Color 2", "Background"), want.getInt("c2"));
                read();
                out.putString("bright", value("Brightness")); out.putString("effect", value("Effect"));
                if (value("Breath Speed") != null) out.putString("speed", value("Breath Speed"));
            }
            if (want.containsKey("sync")) sync(want.getBoolean("sync"));
            out.putBoolean("ok", true);
        } catch (Exception e) {
            android.util.Log.w("StockOSLiteBlueHelper", "stick lights: " + e.getMessage() + ", on screen: " + texts());
            out.putString("why", String.valueOf(e.getMessage()));
        }
        // Leave Anbernic's pages again.
        for (int i = 0; i < 5; i++) {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null || root.getPackageName() == null || !PKG.contentEquals(root.getPackageName())) { if (i > 0 || !touched) break; }
            else s.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
            SystemClock.sleep(450);
        }
        android.util.Log.i("StockOSLiteBlueHelper", "stick lights: " + (out.getBoolean("ok") ? "set" : "failed") + " in " + (SystemClock.uptimeMillis() - t0) + " ms");
        state = out;
    }

    // ---- the page ---------------------------------------------------------------------------------

    private void openPage() throws Stop {
        long end = SystemClock.uptimeMillis() + 15000, opened = 0;
        while (SystemClock.uptimeMillis() < end) {
            read();
            N led = find("Stick LED", ID + "tv_group_title"), page = find("Device", ID + "tv_page_title");
            // The group above is folded first: open, it can push the light rows below the screen (RG477V).
            N stick = find("Stick", ID + "tv_group_title");
            if (stick != null && title("Sensitivity") != null) { click(stick); continue; }
            if (title("Enable") != null && title("Effect") != null) return;
            if (led != null) { click(led); continue; }
            if (page != null) { N tab = find("Control", ""); if (tab != null) click(tab); else pause(150); continue; }
            N dev = find("Device", ID + "tab_text");
            if (dev != null) { click(dev); continue; }
            if (SystemClock.uptimeMillis() - opened > 2500) {
                opened = SystemClock.uptimeMillis(); touched = true;
                s.startActivity(new Intent().setComponent(new ComponentName(PKG, PKG + ".ui.controlcenter.ControlCenterActivity"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            }
            pause(150);
        }
        throw new Stop("page not found");
    }

    /** A row with a list: opens it and picks [want]. Nothing to do when it already shows it. */
    private void choose(String row, String want) throws Stop {
        read();
        if (want == null || want.equals(value(row))) return;
        N t = title(row); if (t == null) return;
        click(t);
        need("list of " + row, () -> find("Cancel", "") != null ? find(want, "") : null);
        click(find(want, ""));
        need(row + " = " + want, () -> want.equals(value(row)) ? title(row) : null);
    }

    /**
     * "Status Sync": Anbernic's own colours while charging and at low battery. Off = the lights always stay as set.
     * The row can be below the screen, so the page is scrolled until it is there.
     */
    private void sync(boolean on) throws Stop {
        for (int i = 0; i < 8; i++) {
            read();
            N sw = besideSwitch("Status Sync");
            if (sw != null) {
                if (sw.checked == on) return;
                click(sw);
                need("Status Sync switched", () -> { N x = besideSwitch("Status Sync"); return x != null && x.checked == on ? x : null; });
                return;
            }
            AccessibilityNodeInfo p = null;
            for (N n : now) if (n.id.equals(ID + "tv_title")) { p = n.node; break; }
            while (p != null && !p.isScrollable()) p = p.getParent();
            if (p == null || !p.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break;
            pause(350);
        }
        throw new Stop("no Status Sync");
    }

    /** The first of these rows the page has (they appear a moment after the effect is chosen). */
    private String row(String... names) throws Stop {
        return need("row " + names[0], () -> { for (String n : names) if (title(n) != null) return title(n); return null; }).text;
    }

    private void colour(String row, int rgb) throws Stop {
        read();
        N t = title(row); if (t == null) throw new Stop("no " + row);
        click(t);
        need("sliders of " + row, () -> title("B") != null && find("OK", "") != null ? title("R") : null);
        pause(250);                                         // an early drag on a page still opening is lost
        int[] want = { rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255 };
        String[] names = { "R", "G", "B" };
        boolean changed = false;
        for (int i = 0; i < 3; i++) {
            float aim = -1;
            for (int go = 0; ; go++) {
                read();
                N track = beside(names[i], ID + "slider_track"); String v = value(names[i]);
                if (track == null || v == null) throw new Stop("no slider " + names[i]);
                int is = Integer.parseInt(v.trim());
                if (Math.abs(is - want[i]) <= (want[i] == 0 || want[i] == 255 ? 0 : 2)) break;
                if (go == 6) throw new Stop("slider " + names[i] + " stays at " + is);
                float w = track.r.width();
                if (want[i] == 0) aim = track.r.left - 60; else if (want[i] == 255) aim = track.r.right + 60;
                else aim = aim < 0 ? track.r.left + want[i] * w / 255f : aim + (want[i] - is) * w / 255f;
                float from = aim > track.r.centerX() ? track.r.centerX() - 60 : track.r.centerX() + 60;
                drag(from, aim, track.r.centerY());
                changed = true;
                pause(120);
            }
        }
        click(find(changed ? "OK" : "Cancel", ""));
        need(row + " closed", () -> title("B") == null ? title(row) : null);
    }

    // ---- reading and pressing ---------------------------------------------------------------------

    private interface Look { N get(); }

    private N need(String what, Look look) throws Stop {
        long end = SystemClock.uptimeMillis() + 4000;
        while (true) {
            read();
            N n = look.get();
            if (n != null) return n;
            if (SystemClock.uptimeMillis() > end) throw new Stop("not seen: " + what);
            pause(80);
        }
    }

    private void read() {
        List<N> l = new ArrayList<>();
        AccessibilityNodeInfo root = s.getRootInActiveWindow();
        if (root != null && root.getPackageName() != null && PKG.contentEquals(root.getPackageName())) { root.refresh(); walk(root, l, 0); }
        now = l;
    }

    private void walk(AccessibilityNodeInfo n, List<N> l, int depth) {
        N x = new N();
        x.text = n.getText() == null ? "" : n.getText().toString();
        x.id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName();
        n.getBoundsInScreen(x.r); x.checked = n.isChecked(); x.node = n;
        if (!x.text.isEmpty() || !x.id.isEmpty()) l.add(x);
        if (depth > 50) return;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c == null) continue;
            c.refresh();
            if (c.isVisibleToUser()) walk(c, l, depth + 1);
        }
    }

    /** The last one on the page = the topmost. */
    private N find(String text, String id) {
        for (int i = now.size() - 1; i >= 0; i--) if (now.get(i).is(text, id)) return now.get(i);
        return null;
    }
    private N title(String t) { return find(t, ID + "tv_title"); }
    private N beside(String title, String id) {
        N t = title(title); if (t == null) return null;
        for (int i = now.size() - 1; i >= 0; i--) { N n = now.get(i); if (n.id.equals(id) && Math.abs(n.r.centerY() - t.r.centerY()) < 18) return n; }
        return null;
    }
    private String value(String title) { N n = beside(title, ID + "tv_value"); return n == null ? null : n.text; }
    private N besideSwitch(String title) { return beside(title, ID + "switch_toggle"); }

    private String texts() {
        StringBuilder b = new StringBuilder();
        for (N n : now) if (!n.text.isEmpty() && b.length() < 400) b.append(n.text).append(" | ");
        return b.toString();
    }

    private void click(N n) throws Stop {
        if (n == null) throw new Stop("nothing to press");
        AccessibilityNodeInfo c = n.node;
        for (int i = 0; c != null && !c.isClickable() && i < 4; i++) c = c.getParent();
        Rect r = new Rect(); if (c != null) c.getBoundsInScreen(r);
        // The clickable parent must be this row or button, not a whole page around it.
        if (c == null || !c.isClickable() || r.height() > 120 || !c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) stroke(n.r.exactCenterX(), n.r.exactCenterX(), n.r.exactCenterY(), 50);
        pause(200);
    }

    private void drag(float from, float to, float y) { stroke(from, to, y, 220); }

    private void stroke(float from, float to, float y, long ms) {
        Path p = new Path(); p.moveTo(Math.max(from, 0), y); if (from != to) p.lineTo(Math.max(to, 0), y);
        CountDownLatch done = new CountDownLatch(1);
        s.dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(),
                new android.accessibilityservice.AccessibilityService.GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription g) { done.countDown(); }
                    @Override public void onCancelled(GestureDescription g) { done.countDown(); }
                }, new android.os.Handler(android.os.Looper.getMainLooper()));
        try { done.await(ms + 1500, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { }
    }

    private static void pause(long ms) { SystemClock.sleep(ms); }
}