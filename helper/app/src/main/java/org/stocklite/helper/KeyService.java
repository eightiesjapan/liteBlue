package org.stocklite.helper;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

/**
 * RG406V side button (scancode 68 = KEYCODE_F10) -> short press: open / close Anbernic's Control Center;
 * hold: close all background apps (presses "Clear all" in Recents).
 * RG406V Home button: in RetroArch tap = RetroArch menu (untouched), double tap or hold = close RetroArch;
 * in ARMSX2 a double tap closes the PS2 game (its own in-game menu "Close"); in any other app (not liteBlue /
 * the stock launcher) a double tap goes back to liteBlue (the Home app).
 *
 * Golden rule: onKeyEvent() must answer instantly. While a key-filtering accessibility service
 * is busy, Android holds back EVERY button press, so all slow work (window checks) runs on a
 * separate background thread, never on the key path.
 */
public class KeyService extends AccessibilityService {
    private static final String CONTROL_PKG = "com.anbernic.control";
    private static final String TOGGLE_ACTION = "com.anbernic.control.ACTION_TOGGLE_CONTROL_CENTER";
    private static final String TOGGLE_RECEIVER = "com.anbernic.control.broadcast.ControlCenterReceiver";

    /** RetroArch comes as two apps. On the RG477V Anbernic's own copy sits in the system under the first name, so liteBlue uses the second one there. */
    private static final java.util.Set<String> RETROARCHS = new java.util.HashSet<>(java.util.Arrays.asList("com.retroarch.aarch64", "com.retroarch"));
    private volatile String raPkg = "com.retroarch.aarch64";      // the one that was in front last
    private static final String ARMSX2_PKG = "com.armsx2";
    private volatile boolean armsx2MenuAtTap;
    private volatile boolean melonPausedAtTap;
    /** Dolphin (GameCube, Wii) and the apps made from it. */
    private static final java.util.Set<String> DOLPHINS = new java.util.HashSet<>(java.util.Arrays.asList("org.dolphinemu.dolphinemu", "org.dolphinemu.handheld",
            "org.dolphinemu.mmjr", "org.mm.jr", "org.mm.j", "org.shiiion.primehack", "org.dolphin.ishiirukadark", "com.joeyos.dolphinemu"));
    private volatile boolean dolphinMenuAtTap;
    private static final int DOLPHIN_PATIENCE_MS = 3000;
    private static final String[] ARMSX2_TABS = { "Game", "Display", "Fixes", "Speed", "Controls", "Features", "RetroAchievements", /* before 3.0.6: */ "In-game menu", "Renderer", "Advanced", "Performance", "Settings" };
    private static final String[] ARMSX2_MENU_ROWS = { "Close", "Resume", "Fast-Forward", "Restart", "Swap Disc", "Load / Manage Saves" };
    private static final String LAUNCHER_PKG = "com.android.launcher3";   // stock launcher = Recents screen
    private static final int HOME_SCANCODE = 158;     // RG406V Home button = KEY_BACK on retrogame_joypad
    private static final String RETROARCH_ACTIVITY = "com.retroarch.browser.retroactivity.RetroActivityFuture";
    private static final long HOME_HOLD_MS = 400;      // held this long in RetroArch = close RetroArch
    private static final long DOUBLE_TAP_MS = 350;     // 2nd tap within this time after the 1st = close RetroArch
    private volatile long lastHomeTapUpAt;             // release time of the last normal Home tap
    private volatile String lastHomeTapApp;            // app that was in front for that tap
    private static final java.util.Set<String> HOME_SCREENS = new java.util.HashSet<>(java.util.Arrays.asList(
            "org.stocklite.launcher", "com.neogamelab.neostation", "com.magneticchen.daijishou", "com.android.launcher3", "android"));

    private HandlerThread workerThread;
    private Handler worker;
    private volatile String frontApp;           // app whose screen opened last (from window events)
    private volatile boolean homeTaken;         // this Home press is handled by us (RetroArch was in front)
    private volatile boolean homeWatched;       // this press may be the 1st of a double tap (any app but Home screens)
    private volatile String homeApp;            // app in front when this press started
    private volatile boolean homeHeld;          // Home button currently down
    private volatile boolean homeHoldFired;     // this press closed RetroArch

    @Override
    protected void onServiceConnected() {
        workerThread = new HandlerThread("stocklite-worker");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        osd = new Osd(this);
        instance = this;
        worker.post(() -> { if (frontApp == null) frontApp = activeAppPackage(); });
        startRotationGuard();
    }

    // ---- Rotation guard -------------------------------------------------------------------------
    // The installer locks the screen to landscape (auto-rotate off, rotation 1 = landscape on this
    // natively portrait panel). Something in the firmware sometimes resets both settings to Android's
    // defaults (auto-rotate on, portrait), which turns the screen sideways. This puts landscape back.
    // Needs "Modify system settings" (WRITE_SETTINGS), which the installer grants over adb. It only
    // ever writes these two rotation settings.
    private android.database.ContentObserver rotationObserver;
    private final Runnable rotationFix = this::enforceLandscape;

    private void startRotationGuard() {
        if (!android.provider.Settings.System.canWrite(this)) {
            android.util.Log.i("StockOSLiteBlueHelper", "rotation guard off (no WRITE_SETTINGS)");
            return;
        }
        rotationObserver = new android.database.ContentObserver(worker) {
            @Override public void onChange(boolean selfChange) {
                worker.removeCallbacks(rotationFix);
                worker.postDelayed(rotationFix, 300);     // let a burst of changes settle first
            }
        };
        android.content.ContentResolver cr = getContentResolver();
        cr.registerContentObserver(android.provider.Settings.System.getUriFor(
                android.provider.Settings.System.ACCELEROMETER_ROTATION), false, rotationObserver);
        cr.registerContentObserver(android.provider.Settings.System.getUriFor(
                android.provider.Settings.System.USER_ROTATION), false, rotationObserver);
        worker.post(rotationFix);
    }

    /** Landscape as a rotation: 0 on panels that are wide by themselves (RG476H, RG477V), 1 on the RG406V's tall one. */
    private int landscape() {
        android.view.Display d = getSystemService(android.hardware.display.DisplayManager.class)
                .getDisplay(android.view.Display.DEFAULT_DISPLAY);
        if (d == null) return 1;
        android.view.Display.Mode m = d.getMode();     // always the panel's own shape, however it is turned now
        return m.getPhysicalWidth() >= m.getPhysicalHeight() ? 0 : 1;
    }

    private void enforceLandscape() {
        try {
            android.content.ContentResolver cr = getContentResolver();
            int acc = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.ACCELEROMETER_ROTATION, 1);
            int rot = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.USER_ROTATION, 0);
            int land = landscape();
            if (acc == 0 && rot == land) return;
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.ACCELEROMETER_ROTATION, 0);
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.USER_ROTATION, land);
            android.util.Log.i("StockOSLiteBlueHelper", "rotation guard: was auto=" + acc + " rotation=" + rot
                    + ", landscape lock restored");
        } catch (Exception e) {
            android.util.Log.w("StockOSLiteBlueHelper", "rotation guard failed", e);
        }
    }

    @Override
    public void onDestroy() {
        instance = null;
        if (osd != null) osd.close();
        if (steadyView != null) try { getSystemService(android.view.WindowManager.class).removeView(steadyView); } catch (RuntimeException e) { }
        if (rotationObserver != null) getContentResolver().unregisterContentObserver(rotationObserver);
        if (workerThread != null) workerThread.quitSafely();
        super.onDestroy();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        long lateMs = SystemClock.uptimeMillis() - event.getEventTime();
        if (lateMs > 150) {
            android.util.Log.w("StockOSLiteBlueHelper", "key " + event.getKeyCode() + " action " + event.getAction()
                    + " reached the helper " + lateMs + " ms late (uptime " + SystemClock.uptimeMillis() + ")");
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getScanCode() == HOME_SCANCODE) {
            return onHomeButton(event);
        }
        if (lightsBusy) return true;                     // the helper is pressing buttons itself: nothing may get in between
        int volume = event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP ? 1 : event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN ? -1 : 0;
        if (volume != 0) return onVolume(event, volume);
        if (event.getKeyCode() != KeyEvent.KEYCODE_F10) return false;
        // Side button: short press = Control Center; hold = close all background apps (Recents "Clear all").
        if (worker != null) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                sideHoldFired = false;
                sideDown = true; brightUsed = false;
                worker.removeCallbacks(sideHoldCheck);
                worker.postDelayed(sideHoldCheck, SIDE_HOLD_MS);
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                sideDown = false;
                worker.removeCallbacks(sideHoldCheck);
                if (!sideHoldFired && !event.isCanceled()) worker.post(this::toggleControlCenter);
            }
        }
        return true;   // consume both DOWN and UP (keeps the stock launcher-switch handler away)
    }

    // ---- Side button held + volume = screen brightness ---------------------------------------------
    private volatile boolean sideDown;               // side button held right now
    private volatile int volumeTaken;                // the volume button being used for brightness (its key code)
    private volatile int brightStep;
    private Osd osd;
    private final Runnable brightRepeat = new Runnable() {
        @Override public void run() {
            if (volumeTaken == 0) return;
            stepBrightness(brightStep);
            worker.postDelayed(this, 110);
        }
    };

    private boolean onVolume(KeyEvent event, int way) {
        if (worker == null) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (volumeTaken == event.getKeyCode()) return true;
            if (!sideDown || sideHoldFired && volumeTaken == 0 && !brightUsed) return false;
            brightUsed = true; sideHoldFired = true;         // this press of the side button does nothing else any more
            worker.removeCallbacks(sideHoldCheck);
            volumeTaken = event.getKeyCode(); brightStep = way;
            worker.removeCallbacks(brightRepeat);
            worker.post(() -> stepBrightness(way));
            worker.postDelayed(brightRepeat, 400);           // held: keeps going
            return true;
        }
        if (volumeTaken != event.getKeyCode()) return false;
        volumeTaken = 0;
        worker.removeCallbacks(brightRepeat);
        return true;
    }
    private volatile boolean brightUsed;

    /** One step of 5%. The same scale as frontBlue's slider: Android's 0-255 is far too coarse at the dark end. */
    private void stepBrightness(int way) {
        try {
            android.content.ContentResolver cr = getContentResolver();
            int v = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128);
            int percent = (int) Math.round(Math.sqrt(Math.max(0, v - 5) / 250.0) * 20) * 5;
            percent = Math.max(0, Math.min(100, percent + way * 5));
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, 0);
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS, (int) Math.round(5 + 250 * percent * percent / 10000.0));
            osd.bar(percent);
        } catch (Exception e) {
            android.util.Log.w("StockOSLiteBlueHelper", "brightness", e);
            toast("Could not change the brightness");
        }
    }

    // ---- Stick lights (frontBlue asks through LightsProvider) ----------------------------------------
    private volatile boolean lightsBusy;

    static boolean running() { KeyService s = instance; return s != null && s.worker != null; }

    static boolean setLights(android.os.Bundle want) {
        KeyService s = instance;
        if (s == null || s.worker == null || s.lightsBusy) return false;
        s.lightsBusy = true;
        android.os.Bundle b = new android.os.Bundle(); b.putBoolean("busy", true); Lights.state = b;
        s.osd.cover(true);
        s.worker.post(() -> {
            try { s.uiModeOn(); new Lights(s).run(want); }
            catch (Throwable t) { android.util.Log.w("StockOSLiteBlueHelper", "stick lights", t); Lights.state = new android.os.Bundle(); }
            finally { s.lightsBusy = false; s.osd.cover(false); }
        });
        return true;
    }

    private static volatile KeyService instance;      // for the adb-only test hook in WallpaperReceiver

    /** adb test hook: run the side-button-hold action. True if the service is running. */
    static boolean testClearAll() {
        KeyService s = instance;
        if (s == null || s.worker == null) return false;
        s.worker.post(s::clearAllApps);
        return true;
    }

    /** adb test hook: what a Home double tap does in ARMSX2. True if the service is running. */
    static boolean testArmsx2Close() {
        KeyService s = instance;
        if (s == null || s.worker == null) return false;
        s.worker.post(s::closeArmsx2Game);
        return true;
    }

    // ---- Screen description for the PC installer (adb only) ---------------------------------------
    // The installer sets up Control Center by tapping through their screens. To know what is
    // on screen it used Android's "uiautomator dump" (~2 s per look). This writes the same XML in ~0.1 s.
    // Only reachable through WallpaperReceiver (permission DUMP = adb shell only). While it is in use the
    // service also asks for view ids and content-change events; 2 minutes after the last request it goes
    // back to its normal, minimal settings.
    private volatile long lastEventMs;
    private volatile boolean uiMode;
    private android.accessibilityservice.AccessibilityServiceInfo normalInfo;
    private final Runnable uiModeOff = () -> {
        // While ARMSX2 is in front its menu must be readable at once (a Home tap checks whether it is open).
        if (ARMSX2_PKG.equals(frontApp)) { worker.postDelayed(this.uiModeOff, UI_MODE_KEEP_MS); return; }
        if (normalInfo != null) setServiceInfo(normalInfo);
        uiMode = false;
    };
    private static final long UI_MODE_KEEP_MS = 120_000;

    private void uiModeOn() {
        worker.removeCallbacks(uiModeOff);
        worker.postDelayed(uiModeOff, UI_MODE_KEEP_MS);
        if (uiMode) return;
        android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
        if (normalInfo == null) {
            normalInfo = new android.accessibilityservice.AccessibilityServiceInfo();
            normalInfo.eventTypes = info.eventTypes;
            normalInfo.feedbackType = info.feedbackType;
            normalInfo.flags = info.flags;
            normalInfo.notificationTimeout = info.notificationTimeout;
        }
        info.eventTypes |= AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED | AccessibilityEvent.TYPE_VIEW_SCROLLED
                | AccessibilityEvent.TYPE_WINDOWS_CHANGED;
        info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                | android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        setServiceInfo(info);
        uiMode = true;
        lastEventMs = SystemClock.uptimeMillis();
    }

    /** Writes the active window's layout as uiautomator-style XML to out. False if the service isn't running. */
    static boolean dumpUi(java.io.File out) throws java.io.IOException {
        KeyService s = instance;
        if (s == null || s.worker == null) return false;
        s.uiModeOn();
        // Wait until the screen has been quiet for 150 ms (an animation still running), at most 900 ms.
        long start = SystemClock.uptimeMillis();
        while (SystemClock.uptimeMillis() - s.lastEventMs < 150 && SystemClock.uptimeMillis() - start < 900) {
            SystemClock.sleep(25);
        }
        AccessibilityNodeInfo root = s.getRootInActiveWindow();
        if (root == null) { SystemClock.sleep(150); root = s.getRootInActiveWindow(); }
        StringBuilder sb = new StringBuilder(32768);
        int rot = ((android.view.WindowManager) s.getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRotation();
        sb.append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"").append(rot).append("\">");
        if (root != null) {
            root.refresh();
            // Clip like uiautomator does: to the display's app area (without the navigation bar), so the
            // installer sees exactly the same bounds as with "uiautomator dump".
            android.graphics.Point size = new android.graphics.Point();
            ((android.view.WindowManager) s.getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getSize(size);
            android.graphics.Rect clip = new android.graphics.Rect(0, 0, size.x, size.y);
            AccessibilityWindowInfo w = root.getWindow();
            if (w != null) {
                android.graphics.Rect wb = new android.graphics.Rect();
                w.getBoundsInScreen(wb);
                if (!clip.intersect(wb)) clip.setEmpty();
            }
            dumpNode(sb, root, 0, clip, 0);
        }
        sb.append("</hierarchy>");
        java.io.File tmp = new java.io.File(out.getPath() + ".tmp");
        try (java.io.Writer wr = new java.io.OutputStreamWriter(new java.io.FileOutputStream(tmp), "UTF-8")) {
            wr.write(sb.toString());
        }
        if (!tmp.renameTo(out)) { out.delete(); if (!tmp.renameTo(out)) return false; }
        return true;
    }

    private static void dumpNode(StringBuilder sb, AccessibilityNodeInfo n, int index, android.graphics.Rect clip, int depth) {
        android.graphics.Rect b = new android.graphics.Rect();
        n.getBoundsInScreen(b);
        if (!b.intersect(clip)) b.setEmpty();
        // Same attributes, same order as uiautomator (the installer's parsers rely on the order).
        sb.append("<node index=\"").append(index)
          .append("\" text=\"").append(esc(n.getText()))
          .append("\" resource-id=\"").append(esc(n.getViewIdResourceName()))
          .append("\" class=\"").append(esc(n.getClassName()))
          .append("\" package=\"").append(esc(n.getPackageName()))
          .append("\" content-desc=\"").append(esc(n.getContentDescription()))
          .append("\" checkable=\"").append(n.isCheckable())
          .append("\" checked=\"").append(n.isChecked())
          .append("\" clickable=\"").append(n.isClickable())
          .append("\" enabled=\"").append(n.isEnabled())
          .append("\" focusable=\"").append(n.isFocusable())
          .append("\" focused=\"").append(n.isFocused())
          .append("\" scrollable=\"").append(n.isScrollable())
          .append("\" long-clickable=\"").append(n.isLongClickable())
          .append("\" password=\"").append(n.isPassword())
          .append("\" selected=\"").append(n.isSelected())
          .append("\" bounds=\"[").append(b.left).append(',').append(b.top).append("][")
          .append(b.right).append(',').append(b.bottom).append("]\">");
        if (depth < 60) {
            int idx = 0;
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c == null) continue;
                c.refresh();                                   // never trust a cached (old) copy
                if (c.isVisibleToUser()) dumpNode(sb, c, idx++, clip, depth + 1);
            }
        }
        sb.append("</node>");
    }

    private static String esc(CharSequence cs) {
        if (cs == null) return "";
        StringBuilder o = new StringBuilder(cs.length() + 8);
        for (int i = 0; i < cs.length(); i++) {
            char ch = cs.charAt(i);
            switch (ch) {
                case '&': o.append("&amp;"); break;
                case '<': o.append("&lt;"); break;
                case '>': o.append("&gt;"); break;
                case '"': o.append("&quot;"); break;
                case '\n': o.append("&#10;"); break;
                case '\r': break;
                default: if (ch >= 0x20 || ch == '\t') o.append(ch);
            }
        }
        return o.toString();
    }

    private static final long SIDE_HOLD_MS = 1000;      // side button held this long = close all background apps
    private volatile boolean sideHoldFired;
    private final Runnable sideHoldCheck = () -> { sideHoldFired = true; clearAllApps(); };

    /**
     * Closes all background apps the way you would by hand: open Recents, scroll to the end of the card
     * list and press its "Clear all" button (a button press, not a swipe). liteBlue (the Home app) is not
     * in Recents, so it stays. Like swiping apps away, RetroArch does NOT get its clean exit here. Worker thread.
     */
    private void clearAllApps() {
        android.util.Log.w("StockOSLiteBlueHelper", "side button held: clearing all background apps");
        performGlobalAction(GLOBAL_ACTION_RECENTS);
        boolean recentsUp = false;
        for (int i = 0; i < 30 && !recentsUp; i++) {           // Recents window really active (≤1.5 s)
            SystemClock.sleep(50);
            recentsUp = isActiveWindowOf(LAUNCHER_PKG);
        }
        if (!recentsUp) { performGlobalAction(GLOBAL_ACTION_HOME); return; }
        SystemClock.sleep(300);                                // let the opening animation finish
        android.graphics.Rect screen = ((android.view.WindowManager) getSystemService(WINDOW_SERVICE))
                .getCurrentWindowMetrics().getBounds();
        boolean dragged = false;
        int presses = 0;
        for (int attempt = 0; attempt < 12; attempt++) {
            AccessibilityNodeInfo root = launcherRoot();
            if (root == null) {
                if (presses > 0) { done("Background apps closed"); return; }   // Recents went away after Clear all
                break;
            }
            List<AccessibilityNodeInfo> panel = root.findAccessibilityNodeInfosByViewId(LAUNCHER_PKG + ":id/overview_panel");
            CharSequence d = (panel == null || panel.isEmpty()) ? null : panel.get(0).getContentDescription();
            if (d != null && d.toString().toLowerCase().contains("no recent")) {   // nothing (left) to close
                performGlobalAction(GLOBAL_ACTION_HOME);
                toast(presses > 0 ? "Background apps closed" : "No background apps");
                return;
            }
            List<AccessibilityNodeInfo> clear = root.findAccessibilityNodeInfosByViewId(LAUNCHER_PKG + ":id/clear_all");
            if (clear != null && !clear.isEmpty() && clear.get(0).isVisibleToUser()) {
                if (dragged) {                                   // list may still be sliding: a press now is
                    dragged = false;                             // swallowed by the scroll. Wait, then re-read.
                    SystemClock.sleep(500);
                    continue;
                }
                if (presses >= 3) break;
                AccessibilityNodeInfo b = clear.get(0);
                while (b != null && !b.isClickable()) b = b.getParent();
                boolean clicked = b != null && b.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                if (!clicked) {                                  // fall back to tapping the visible button
                    android.graphics.Rect r = new android.graphics.Rect();
                    clear.get(0).getBoundsInScreen(r);
                    android.graphics.Path tap = new android.graphics.Path();
                    tap.moveTo(r.exactCenterX(), r.exactCenterY());
                    dispatchGesture(new android.accessibilityservice.GestureDescription.Builder()
                            .addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(tap, 0, 50)).build(), null, null);
                }
                presses++;
                android.util.Log.w("StockOSLiteBlueHelper", "Recents: Clear all pressed #" + presses + " (node click " + clicked + ")");
                SystemClock.sleep(700);                          // then check it really worked (next loop)
                continue;
            }
            // "Clear all" sits at the LEFT end of the card list: drag the list to the right along the empty strip
            // BELOW the cards (the accessibility scroll actions are refused on this launcher). A drag there can't
            // open an app even if it were read as a tap.
            float y = screen.height() * 0.90f;
            android.graphics.Path drag = new android.graphics.Path();
            drag.moveTo(screen.width() * 0.15f, y); drag.lineTo(screen.width() * 0.85f, y);
            dispatchGesture(new android.accessibilityservice.GestureDescription.Builder()
                    .addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(drag, 0, 200)).build(), null, null);
            dragged = true;
            android.util.Log.w("StockOSLiteBlueHelper", "Recents attempt " + attempt + ": clear_all "
                    + (clear == null || clear.isEmpty() ? "missing" : "off-screen") + ", dragged list right");
            SystemClock.sleep(450);
        }
        android.util.Log.w("StockOSLiteBlueHelper", "Recents: could not clear (presses " + presses + ")");
        performGlobalAction(GLOBAL_ACTION_HOME);
        toast("Could not close background apps");
    }

    private void done(String msg) {
        android.util.Log.w("StockOSLiteBlueHelper", "Recents: cleared");
        toast(msg);
    }

    /** Root node of the stock launcher's (Recents) window, if it is the active one. */
    private AccessibilityNodeInfo launcherRoot() {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return null;
        for (AccessibilityWindowInfo w : windows) {
            if (!w.isActive() && !w.isFocused()) continue;
            AccessibilityNodeInfo root = w.getRoot();
            if (root != null && root.getPackageName() != null && LAUNCHER_PKG.contentEquals(root.getPackageName())) return root;
        }
        return null;
    }

    private void toast(String msg) {
        new Handler(android.os.Looper.getMainLooper()).post(() ->
                android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show());
    }

    /**
     * Remembers which app's screen is in front. Only the package name of the event is read.
     * Panels and keyboards that open over an app (status bar, Control Center, ourselves) are ignored,
     * so the app underneath stays "in front".
     */
    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        lastEventMs = SystemClock.uptimeMillis();       // screen-description mode: "has the screen settled?"
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence p = event.getPackageName();
        if (p == null) return;
        String pkg = p.toString();
        if (pkg.equals("com.android.systemui") || pkg.equals(CONTROL_PKG) || pkg.equals(getPackageName())
                || pkg.startsWith("com.google.android.inputmethod")) return;
        frontApp = pkg;
        ui.removeCallbacks(steady);
        ui.postDelayed(steady, HOME_SCREENS.contains(pkg) ? 600 : 0);     // a Home app's event may be a false one (see below)
        if (ARMSX2_PKG.equals(pkg) && worker != null && !uiMode) worker.post(this::uiModeOn);
        // liteBlue keeps sending window events while a game it started runs in RetroArch (it watches the
        // game session), so an event from the Home app does not mean it is in front. Check the real
        // active window on the worker thread and put RetroArch back if it is still the one on screen.
        if (HOME_SCREENS.contains(pkg) && worker != null) {
            worker.removeCallbacks(frontRecheck);
            worker.postDelayed(frontRecheck, 250);
        }
    }

    // liteBlue keeps sending window events while another app (RetroArch, ARMSX2...) is in front:
    // 250 ms after one, ask which app really owns the active window.
    // ---- Even pictures on 120 Hz screens ---------------------------------------------------------------
    // Most games draw 60 pictures a second. On a 120 Hz screen about one in five of them is shown a moment too early or
    // too late; at 60 Hz every one gets the same time. frontBlue says which app is about to run such a game (LightsProvider
    // "hz"). While that app is in front, an invisible window of one pixel asks Android for the 60 Hz mode.
    private static volatile String steadyPkg;
    private android.view.View steadyView;
    private final Handler ui = new Handler(android.os.Looper.getMainLooper());
    static void setSteady(String pkg) { steadyPkg = pkg; KeyService s = instance; if (s != null) s.ui.post(s.steady); }
    private final Runnable steady = () -> {
        boolean want = steadyPkg != null && steadyPkg.equals(frontApp);
        if (want == (steadyView != null)) return;
        android.view.WindowManager wm = getSystemService(android.view.WindowManager.class);
        try {
            if (!want) { wm.removeView(steadyView); steadyView = null; return; }
            android.view.Display d = getSystemService(android.hardware.display.DisplayManager.class).getDisplay(android.view.Display.DEFAULT_DISPLAY);
            android.view.Display.Mode now = d.getMode(), slow = null;
            for (android.view.Display.Mode m : d.getSupportedModes())
                if (m.getPhysicalWidth() == now.getPhysicalWidth() && m.getPhysicalHeight() == now.getPhysicalHeight()
                        && m.getRefreshRate() > 59 && m.getRefreshRate() < 61) slow = m;
            if (slow == null || d.getSupportedModes().length < 2) return;
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(1, 1,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            lp.preferredDisplayModeId = slow.getModeId();
            android.view.View v = new android.view.View(this);
            wm.addView(v, lp); steadyView = v;
        } catch (RuntimeException e) { android.util.Log.w("StockOSLiteBlueHelper", "60 Hz for games: " + e); }
    };

    private final Runnable frontRecheck = () -> {
        if (!HOME_SCREENS.contains(frontApp)) return;
        String real = activeAppPackage();
        if (real != null && !HOME_SCREENS.contains(real) && !"com.android.systemui".equals(real)) {
            frontApp = real;
            android.util.Log.w("StockOSLiteBlueHelper", "front app: " + real + " (Home app event ignored)");
        }
    };

    /** Package of the active (or focused) app window, or null. */
    private String activeAppPackage() {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return null;
        for (AccessibilityWindowInfo w : windows) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            if (!w.isActive() && !w.isFocused()) continue;
            AccessibilityNodeInfo root = w.getRoot();
            if (root != null && root.getPackageName() != null) return root.getPackageName().toString();
        }
        return null;
    }

    /**
     * Physical Home button (scancode 158, delivered as KEYCODE_BACK).
     * Outside RetroArch it is left alone (Android and the app handle it as usual).
     * In RetroArch:
     *  - tap: passed through untouched = RetroArch opens / closes its menu;
     *  - double tap (2nd tap within DOUBLE_TAP_MS): RetroArch closes itself (closeRetroArch) and
     *    liteBlue comes back exactly where you left it, like "Quit" in RetroArch's menu;
     *  - hold 0.4 s: RetroArch is closed too, but this firmware turns any hold of Back (> ~0.5 s) into
     *    "go to the Home screen" before we see the key, so the Home app comes to the front.
     */
    private boolean onHomeButton(KeyEvent event) {
        if (worker == null) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                String app = frontApp;
                if (app == null) worker.post(() -> { if (frontApp == null) frontApp = activeAppPackage(); });
                android.util.Log.i("StockOSLiteBlueHelper", "Home down in " + app + ", " + (event.getEventTime() - lastHomeTapUpAt) + " ms after the last tap in " + lastHomeTapApp);
                boolean inRetroArch = app != null && RETROARCHS.contains(app);
                if (inRetroArch) raPkg = app;
                homeApp = app;
                homeWatched = app != null && !HOME_SCREENS.contains(app);
                homeTaken = inRetroArch;
                if (homeWatched && app.equals(lastHomeTapApp)
                        && event.getEventTime() - lastHomeTapUpAt <= DOUBLE_TAP_MS) {
                    // Second quick tap. This press is ours (the app must not see it), and as nothing is
                    // held, Android does not jump to the Home screen by itself.
                    lastHomeTapUpAt = 0; lastHomeTapApp = null;
                    homeTaken = true; homeHeld = false; homeHoldFired = true;
                    worker.removeCallbacks(homeHoldCheck);
                    if (inRetroArch) {
                        // RetroArch really closes; liteBlue comes back exactly where you left it.
                        android.util.Log.w("StockOSLiteBlueHelper", "Home double-tapped in RetroArch: closing RetroArch");
                        worker.post(() -> { if (resume()) quitRetroArch(true); else closeRetroArch(); });
                    } else if (MelonLaunchActivity.MELONDS_PKG.equals(app)) {
                        // melonDS: press "Exit" in its own pause menu (a game started by liteBlue then
                        // returns to liteBlue by itself).
                        android.util.Log.w("StockOSLiteBlueHelper", "Home double-tapped in melonDS: closing the game");
                        worker.post(this::closeMelonDsGame);
                    } else if (DOLPHINS.contains(app)) {
                        // Dolphin: press "Exit Emulation" in its own menu (a game started by liteBlue then returns to liteBlue by itself).
                        android.util.Log.w("StockOSLiteBlueHelper", "Home double-tapped in Dolphin: closing the game");
                        worker.post(() -> closeDolphinGame(app));
                    } else if (ARMSX2_PKG.equals(app)) {
                        // ARMSX2: press "Close" in its own in-game menu (saves the memory card; a game started by
                        // liteBlue then returns to liteBlue by itself).
                        android.util.Log.w("StockOSLiteBlueHelper", "Home double-tapped in ARMSX2: closing the game");
                        worker.post(this::closeArmsx2Game);
                    } else {
                        // Other apps can't be closed by another app: send them to the background, the Home app (liteBlue) in front.
                        android.util.Log.w("StockOSLiteBlueHelper", "Home double-tapped in " + app + ": back to the Home app");
                        worker.post(() -> performGlobalAction(GLOBAL_ACTION_HOME));
                    }
                    return true;
                }
                if (MelonLaunchActivity.MELONDS_PKG.equals(app)) {
                    // First tap in melonDS: note whether its pause menu is open now (this tap then closes it).
                    melonPausedAtTap = false;
                    worker.post(() -> melonPausedAtTap = melonPauseMenu() != null);
                }
                if (DOLPHINS.contains(app)) {
                    // First tap in Dolphin: note whether its menu is open now (this tap then closes it).
                    dolphinMenuAtTap = false;
                    worker.post(() -> dolphinMenuAtTap = dolphinExit(app) != null);
                }
                if (ARMSX2_PKG.equals(app)) {
                    // First tap in ARMSX2: note whether its menu is open now (this tap then closes it), so a
                    // double tap knows to reopen it at once instead of waiting for it to appear.
                    armsx2MenuAtTap = false;
                    worker.post(() -> {
                        uiModeOn();
                        armsx2MenuAtTap = armsx2MenuShown();
                        android.util.Log.i("StockOSLiteBlueHelper", "ARMSX2 tap: menu open = " + armsx2MenuAtTap);
                    });
                }
                if (inRetroArch) {
                    homeHeld = true; homeHoldFired = false;
                    worker.removeCallbacks(homeHoldCheck);
                    worker.postDelayed(homeHoldCheck, HOME_HOLD_MS);
                }
            } else if (homeTaken && homeHoldFired) {
                return true;                         // repeats of a press we already used
            }
            // First tap: the app must get the real button press (an injected Back is too short for
            // RetroArch to notice). NOTE: this firmware turns any hold of Back longer than ~0.5 s into
            // "go to the Home screen" before accessibility services see the key; that cannot be
            // blocked from here, so after a hold the Home app comes to the front.
            return false;
        }
        // ACTION_UP
        boolean used = homeTaken && homeHoldFired;
        if (homeWatched && !used) {                  // a normal tap: may be the first of two
            lastHomeTapUpAt = event.getEventTime(); lastHomeTapApp = homeApp;
        }
        homeWatched = false;
        if (!homeTaken) return false;
        homeTaken = false; homeHeld = false;
        worker.removeCallbacks(homeHoldCheck);
        return used;                             // already handled: keep the release away from the next app
    }

    /**
     * Closes RetroArch the way it closes itself when a launcher sends it a new game while one is
     * running: RetroArch receives the new launch, finishes and exits, and Android shows the previous
     * app again. (Apps may not close other apps on this firmware; this is RetroArch's own exit.)
     */
    private void closeRetroArch() {
        Intent i = new Intent();
        i.setComponent(new ComponentName(raPkg, RETROARCH_ACTIVITY));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);           // same as a launcher's launch (tested)
        i.putExtra("ROM", "/sdcard/stocklite-close-retroarch");
        i.putExtra("LIBRETRO", "fbneo");
        i.putExtra("CONFIGFILE", "/storage/emulated/0/Android/data/" + raPkg + "/files/retroarch.cfg");
        try {
            startActivity(i);
        } catch (RuntimeException e) {
            android.util.Log.w("StockOSLiteBlueHelper", "could not close RetroArch: " + e);
            performGlobalAction(GLOBAL_ACTION_HOME);
            return;
        }
        // Safety net: if RetroArch is somehow still in front 1.5 s later, go to the Home screen.
        worker.postDelayed(() -> { if (isActiveWindowOf(raPkg)) performGlobalAction(GLOBAL_ACTION_HOME); }, 1500);
    }

    // ---- frontBlue > RetroArch settings > Games start "Where you left off" --------------------------
    private static volatile Boolean resume;
    static void setResume(android.content.Context c, boolean on) {
        if (Boolean.valueOf(on).equals(resume)) return;
        resume = on;
        c.getSharedPreferences("retroarch", MODE_PRIVATE).edit().putBoolean("resume", on).apply();
    }
    private boolean resume() {
        if (resume == null) resume = getSharedPreferences("retroarch", MODE_PRIVATE).getBoolean("resume", false);
        return resume;
    }

    /**
     * Makes RetroArch quit by itself, so that it saves the place in the game: frontBlue gives it a tiny invisible button at the
     * left edge (RetroSet.SPOT), pressed here. wait: if RetroArch is still in front after a while, it is closed the usual way.
     */
    private void quitRetroArch(boolean wait) {
        android.graphics.Rect r = getSystemService(android.view.WindowManager.class).getMaximumWindowMetrics().getBounds();
        android.graphics.Path p = new android.graphics.Path();
        p.moveTo(r.width() * 0.03f, r.height() * 0.5f);
        boolean ok = dispatchGesture(new android.accessibilityservice.GestureDescription.Builder()
                .addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(p, 0, 100)).build(), null, null);
        android.util.Log.w("StockOSLiteBlueHelper", "RetroArch: quit and save the place, pressed " + ok + " in " + r);
        if (wait) quitWatch(SystemClock.uptimeMillis() + (ok ? 2500 : 0));
    }
    /** Looks until RetroArch has left; a game started right after that must not be closed by the safety net. */
    private void quitWatch(long until) {
        if (!isActiveWindowOf(raPkg)) return;
        if (SystemClock.uptimeMillis() >= until) closeRetroArch();
        else worker.postDelayed(() -> quitWatch(until), 150);
    }
    /** Test hook (adb only): same as a double tap (wait) or a hold of Home in RetroArch. */
    static boolean testQuitRetroArch(boolean wait) {
        KeyService s = instance;
        if (s == null || s.worker == null) return false;
        s.worker.post(() -> { String a = s.activeAppPackage(); if (RETROARCHS.contains(a)) s.raPkg = a; if (s.resume()) s.quitRetroArch(wait); else s.closeRetroArch(); });
        return true;
    }

    /**
     * Runs on the worker thread. Closes the running DS game with melonDS's own pause menu: the first Home tap
     * opened it (Home = Back = melonDS's "Pause" dialog: Settings, Save state, Load state, Cheats, Reset, Exit);
     * this presses "Exit". If the first tap closed an open menu instead, Back opens it again. No game running
     * (melonDS's own game list) or no "Exit" found: back to the Home app.
     */
    private void closeMelonDsGame() {
        if (melonPausedAtTap) { melonPausedAtTap = false; performGlobalAction(GLOBAL_ACTION_BACK); }
        boolean backTried = false;
        for (int waited = 0; waited <= 2000; waited += 50) {
            AccessibilityNodeInfo exit = melonPauseMenu();
            if (exit != null) {
                AccessibilityNodeInfo c = exit;
                while (c != null && !c.isClickable()) c = c.getParent();
                boolean ok = c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                android.util.Log.w("StockOSLiteBlueHelper", "melonDS: pressed Exit (" + ok + ", after " + waited + " ms)");
                if (ok) return;
            }
            if (!backTried && waited >= 700 && isActiveWindowOf(MelonLaunchActivity.MELONDS_PKG)) {
                backTried = true;                         // menu never showed up: ask for it once more
                performGlobalAction(GLOBAL_ACTION_BACK);
            }
            SystemClock.sleep(50);
        }
        android.util.Log.w("StockOSLiteBlueHelper", "melonDS: Exit not found, back to the Home app. Seen: " + describeWindows());
        performGlobalAction(GLOBAL_ACTION_HOME);
    }

    /** melonDS's "Exit" item when its in-game pause menu is on screen (the menu also has "Save state"), or null. */
    private AccessibilityNodeInfo melonPauseMenu() {
        List<AccessibilityWindowInfo> ws;
        try { ws = getWindows(); } catch (RuntimeException e) { return null; }
        for (AccessibilityWindowInfo w : ws) {
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null || root.getPackageName() == null || !MelonLaunchActivity.MELONDS_PKG.contentEquals(root.getPackageName())) continue;
            for (String[] t : melonTexts()) {
                AccessibilityNodeInfo exit = exactText(root, t[0]);
                if (exit != null && exactText(root, t[1]) != null) return exit;
            }
        }
        return null;
    }

    /** "Exit" and "Save state" as melonDS itself writes them in the handheld's language, then in English. */
    private List<String[]> melonTexts() {
        List<String[]> l = new java.util.ArrayList<>();
        try {
            android.content.res.Resources r = createPackageContext(MelonLaunchActivity.MELONDS_PKG, 0).getResources();
            int exit = r.getIdentifier("exit", "string", MelonLaunchActivity.MELONDS_PKG), save = r.getIdentifier("save_state", "string", MelonLaunchActivity.MELONDS_PKG);
            if (exit != 0 && save != 0) l.add(new String[] { r.getString(exit), r.getString(save) });
        } catch (Exception e) { android.util.Log.w("StockOSLiteBlueHelper", "melonDS texts: " + e.getClass().getSimpleName()); }
        l.add(new String[] { "Exit", "Save state" });
        return l;
    }

    /**
     * Runs on the worker thread. Closes the running GameCube / Wii game with Dolphin's own menu: the first Home tap opened it
     * (Home = Back); this presses "Exit Emulation". No game running (Dolphin's own game list): back to the Home app.
     */
    private void closeDolphinGame(String pkg) {
        if (dolphinMenuAtTap) { dolphinMenuAtTap = false; SystemClock.sleep(150); performGlobalAction(GLOBAL_ACTION_BACK); }
        boolean backTried = false;
        for (int waited = 0; waited <= 2000; waited += 50) {
            AccessibilityNodeInfo exit = dolphinExit(pkg);
            if (exit != null && exit.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                android.util.Log.w("StockOSLiteBlueHelper", "Dolphin: pressed Exit Emulation (after " + waited + " ms)");
                // Wii games now and then keep Dolphin waiting for its own one-minute clock while it closes (Dolphin 2612). It finishes by
                // itself, so don't leave the player with a frozen picture: back to the Home app.
                for (int gone = 0; gone < DOLPHIN_PATIENCE_MS; gone += 200) { SystemClock.sleep(200); if (!isActiveWindowOf(pkg)) return; }
                android.util.Log.w("StockOSLiteBlueHelper", "Dolphin: still closing, back to the Home app");
                performGlobalAction(GLOBAL_ACTION_HOME);
                toast("Dolphin is still closing, it can take a minute");
                return;
            }
            if (!backTried && waited >= 800 && isActiveWindowOf(pkg)) { backTried = true; performGlobalAction(GLOBAL_ACTION_BACK); }
            SystemClock.sleep(50);
        }
        android.util.Log.w("StockOSLiteBlueHelper", "Dolphin: Exit not found, back to the Home app. Seen: " + describeWindows());
        performGlobalAction(GLOBAL_ACTION_HOME);
    }

    /** Dolphin's "Exit Emulation" button when its in-game menu is on screen, or null. Found by its inner name, so the language doesn't matter. */
    private AccessibilityNodeInfo dolphinExit(String pkg) {
        List<AccessibilityWindowInfo> ws;
        try { ws = getWindows(); } catch (RuntimeException e) { return null; }
        for (AccessibilityWindowInfo w : ws) {
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null || root.getPackageName() == null || !pkg.contentEquals(root.getPackageName())) continue;
            for (String p : new String[] { pkg, "org.dolphinemu.dolphinemu" })
                for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByViewId(p + ":id/menu_exit")) if (n.isVisibleToUser() && n.isClickable()) return n;
        }
        return null;
    }

    /** Test hook (WallpaperReceiver mode=dolphinclose). */
    static boolean testCloseDolphin() {
        KeyService s = instance;
        if (s == null || s.worker == null) return false;
        s.worker.post(() -> s.closeDolphinGame("org.dolphinemu.dolphinemu"));
        return true;
    }

    /**
     * Runs on the worker thread. Closes the running PS2 game with ARMSX2's own in-game menu: the first Home tap
     * opened that menu (Home = Back, which ARMSX2 turns into its pause menu); this presses its "Close" item.
     * If the menu isn't there (the first tap closed it), Back opens it and we look again. If "Close" still
     * can't be found (ARMSX2's library, another language), it falls back to going to the Home app.
     */
    private void closeArmsx2Game() {
        // ARMSX2's menu items are only reported with "include not important views" on: switch it on for
        // this close (the same reading mode the installer uses), and back off right after.
        uiModeOn();
        try {
            closeArmsx2GameNow();
        } finally {
            worker.removeCallbacks(uiModeOff);
            worker.postDelayed(uiModeOff, 5000);
        }
    }

    private void closeArmsx2GameNow() {
        if (armsx2Text("Library")) {                        // no game running: just go to the Home app
            performGlobalAction(GLOBAL_ACTION_HOME);
            return;
        }
        if (armsx2MenuAtTap) {
            // The first tap closed the open menu: open it again right away.
            armsx2MenuAtTap = false;
            SystemClock.sleep(120);
            if (!armsx2MenuShown()) performGlobalAction(GLOBAL_ACTION_BACK);
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            AccessibilityNodeInfo menu = null;                // ARMSX2's in-game menu (has "Resume")
            int tabTries = 0;
            for (int waited = 0; waited <= 2500 && menu == null; waited += 60) {
                menu = armsx2Menu();
                if (menu != null) break;
                // The menu reopens on the tab used last (Controls, Settings...): go to its first tab, "In-game menu".
                if (tabTries < 8 && armsx2ToMenuTab()) { tabTries++; SystemClock.sleep(250); waited += 250; continue; }
                SystemClock.sleep(60);
            }
            if (menu == null) {
                if (attempt == 0) { performGlobalAction(GLOBAL_ACTION_BACK); continue; }   // open the in-game menu
                break;
            }
            // Compose only creates rows that are on screen. "Close" is near the top since 3.0.6 and was near the end
            // before: look upwards first, then down.
            boolean up = true;
            for (int scroll = 0; scroll < 20 && menu != null; scroll++) {
                AccessibilityNodeInfo close = exactText(menu, "Close");
                while (close != null && !close.isClickable()) close = close.getParent();
                if (close != null) {
                    boolean ok = close.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    android.util.Log.w("StockOSLiteBlueHelper", "ARMSX2: pressed Close (" + ok + ", after " + scroll + " scrolls)");
                    // Started from liteBlue, ARMSX2 then returns to liteBlue by itself; started from ARMSX2's
                    // own library, it shows that library again.
                    if (ok) { armsx2AnswerClose(); return; }
                    break;
                }
                AccessibilityNodeInfo list = firstScrollable(menu);
                boolean scrolled = list != null && list.performAction(up ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                if (!scrolled && up && list != null) { up = false; scrolled = list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD); }
                android.util.Log.i("StockOSLiteBlueHelper", "ARMSX2: menu scroll " + scroll + " -> " + scrolled + (list == null ? " (no list)" : " " + list.getClassName()));
                if (!scrolled) break;
                SystemClock.sleep(250);
                menu = armsx2Root();                          // "Resume" may have scrolled away by now
            }
            break;
        }
        android.util.Log.w("StockOSLiteBlueHelper", "ARMSX2: Close not found, back to the Home app. Seen: " + describeWindows());
        performGlobalAction(GLOBAL_ACTION_HOME);
    }

    /** Since 3.0.6 ARMSX2 asks "Close the game?" (Cancel / Close) in a window of its own: a double tap means yes. */
    private void armsx2AnswerClose() {
        for (int waited = 0; waited <= 1500; waited += 60) {
            SystemClock.sleep(60);
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows == null) continue;
            for (AccessibilityWindowInfo w : windows) {
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null || root.getPackageName() == null || !ARMSX2_PKG.contentEquals(root.getPackageName())) continue;
                if (exactText(root, "Close the game?") == null || exactText(root, "Resume") != null) continue;
                AccessibilityNodeInfo yes = exactText(root, "Close");
                while (yes != null && !yes.isClickable()) yes = yes.getParent();
                if (yes == null) continue;
                boolean ok = yes.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                android.util.Log.w("StockOSLiteBlueHelper", "ARMSX2: answered its question with Close (" + ok + ")");
                if (ok) return;
            }
        }
    }

    /** Diagnostics for the log: each window's package, type, active flag and its first texts. */
    private String describeWindows() {
        StringBuilder sb = new StringBuilder();
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return "no windows";
        for (AccessibilityWindowInfo w : windows) {
            AccessibilityNodeInfo root = w.getRoot();
            sb.append("[").append(root == null ? "?" : root.getPackageName()).append(" t").append(w.getType())
              .append(w.isActive() ? " active" : "").append(w.isFocused() ? " focused" : "").append(":");
            if (root != null) {
                java.util.ArrayDeque<AccessibilityNodeInfo> todo = new java.util.ArrayDeque<>();
                todo.add(root);
                int seen = 0, texts = 0;
                while (!todo.isEmpty() && seen++ < 800 && texts < 8) {
                    AccessibilityNodeInfo n = todo.poll();
                    if (n.getText() != null && n.getText().length() > 0) { sb.append(" '").append(n.getText()).append("'"); texts++; }
                    for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo c = n.getChild(i); if (c != null) todo.add(c); }
                }
                sb.append(" (").append(seen).append(" nodes)");
            }
            sb.append("] ");
        }
        return sb.toString();
    }

    /** Root of ARMSX2's active window, or null. */
    private AccessibilityNodeInfo armsx2Root() {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return null;
        for (AccessibilityWindowInfo w : windows) {
            if (!w.isActive() && !w.isFocused()) continue;
            AccessibilityNodeInfo root = w.getRoot();
            if (root != null && root.getPackageName() != null && ARMSX2_PKG.contentEquals(root.getPackageName())) return root;
        }
        return null;
    }

    /** Root of the ARMSX2 window that shows the in-game menu (one of its rows in it), or null. */
    private AccessibilityNodeInfo armsx2Menu() {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return null;
        for (AccessibilityWindowInfo w : windows) {
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null || root.getPackageName() == null || !ARMSX2_PKG.contentEquals(root.getPackageName())) continue;
            // Any of its rows: opened with the controller, the menu may be scrolled so "Resume" is off screen.
            for (String t : ARMSX2_MENU_ROWS) if (exactText(root, t) != null) return root;
        }
        return null;
    }

    /** True if ARMSX2 shows its menu (any of its tab labels or menu rows). */
    private boolean armsx2MenuShown() {
        AccessibilityNodeInfo root = armsx2Root();
        if (root == null) return false;
        for (String t : ARMSX2_TABS) if (exactText(root, t) != null) return true;
        for (String t : ARMSX2_MENU_ROWS) if (exactText(root, t) != null) return true;
        return false;
    }

    /** ARMSX2's menu is open on another tab: clicks the "In-game menu" tab, or scrolls the tab bar back
     *  towards it when it is off screen. True if it did something. */
    private boolean armsx2ToMenuTab() {
        AccessibilityNodeInfo root = armsx2Root();
        if (root == null) return false;
        boolean otherTab = false;
        for (String t : ARMSX2_TABS) if (exactText(root, t) != null) { otherTab = true; break; }
        if (!otherTab) return false;
        AccessibilityNodeInfo tab = exactText(root, "Game");                    // since 3.0.6
        if (tab == null) tab = exactText(root, "In-game menu");
        while (tab != null && !tab.isClickable()) tab = tab.getParent();
        if (tab != null) {
            boolean ok = tab.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            android.util.Log.i("StockOSLiteBlueHelper", "ARMSX2: In-game menu tab clicked (" + ok + ")");
            return ok;
        }
        // Off screen: the tab bar is the short scrollable row at the top.
        java.util.ArrayDeque<AccessibilityNodeInfo> todo = new java.util.ArrayDeque<>();
        todo.add(root);
        int seen = 0;
        android.graphics.Rect r = new android.graphics.Rect();
        while (!todo.isEmpty() && seen++ < 2000) {
            AccessibilityNodeInfo n = todo.poll();
            if (n.isScrollable()) {
                n.getBoundsInScreen(r);
                if (r.height() > 0 && r.height() < 150) {
                    boolean ok = n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                    android.util.Log.i("StockOSLiteBlueHelper", "ARMSX2: tab bar scrolled back (" + ok + ")");
                    return ok;
                }
            }
            for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo c = n.getChild(i); if (c != null) todo.add(c); }
        }
        return false;
    }

    /** The tallest scrollable node under root (the menu's list, not the sideways tab bar), or null. */
    private static AccessibilityNodeInfo firstScrollable(AccessibilityNodeInfo root) {
        java.util.ArrayDeque<AccessibilityNodeInfo> todo = new java.util.ArrayDeque<>();
        todo.add(root);
        int seen = 0;
        AccessibilityNodeInfo best = null; int bestH = 0;
        android.graphics.Rect r = new android.graphics.Rect();
        while (!todo.isEmpty() && seen++ < 2000) {
            AccessibilityNodeInfo n = todo.poll();
            if (n.isScrollable()) {
                n.getBoundsInScreen(r);
                if (r.height() > bestH) { best = n; bestH = r.height(); }
            }
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) todo.add(c);
            }
        }
        return best;
    }

    /** True if ARMSX2's active window shows a node with exactly this text. */
    private boolean armsx2Text(String text) {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return false;
        for (AccessibilityWindowInfo w : windows) {
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null || root.getPackageName() == null || !ARMSX2_PKG.contentEquals(root.getPackageName())) continue;
            if (exactText(root, text) != null) return true;
        }
        return false;
    }

    /** First node whose text is exactly [text], walking the whole tree (Compose screens, like ARMSX2's,
     *  don't answer findAccessibilityNodeInfosByText). */
    private static AccessibilityNodeInfo exactText(AccessibilityNodeInfo root, String text) {
        java.util.ArrayDeque<AccessibilityNodeInfo> todo = new java.util.ArrayDeque<>();
        todo.add(root);
        int seen = 0;
        while (!todo.isEmpty() && seen++ < 2000) {
            AccessibilityNodeInfo n = todo.poll();
            if (n.getText() != null && text.contentEquals(n.getText())) return n;
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) todo.add(c);
            }
        }
        return null;
    }

    /** Runs on the worker thread HOME_HOLD_MS after Home went down in RetroArch, if still held. */
    private final Runnable homeHoldCheck = () -> {
        if (!homeHeld) return;
        homeHoldFired = true;
        android.util.Log.w("StockOSLiteBlueHelper", "Home held in RetroArch: closing RetroArch");
        if (resume()) quitRetroArch(false); else closeRetroArch();
    };
    /** True if the focused/active window belongs to the given app (only the owner package is checked). */
    private boolean isActiveWindowOf(String pkg) {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return false;
        for (AccessibilityWindowInfo w : windows) {
            if (!w.isActive() && !w.isFocused()) continue;
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null) continue;
            CharSequence p = root.getPackageName();
            if (p != null && pkg.contentEquals(p)) return true;
        }
        return false;
    }

    /** Runs on the worker thread: may block on window queries without stalling input. */
    private void toggleControlCenter() {
        if (isPackageOnScreen(CONTROL_PKG)) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        } else {
            Intent i = new Intent(TOGGLE_ACTION);
            i.setComponent(new ComponentName(CONTROL_PKG, TOGGLE_RECEIVER));
            sendBroadcast(i);
        }
    }

    /** True if any window on screen belongs to the given app (only the owner package is checked). */
    private boolean isPackageOnScreen(String pkg) {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) return false;
        for (AccessibilityWindowInfo w : windows) {
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null) continue;
            CharSequence p = root.getPackageName();
            if (p != null && pkg.contentEquals(p)) return true;
        }
        return false;
    }

    @Override public void onInterrupt() { }
}
