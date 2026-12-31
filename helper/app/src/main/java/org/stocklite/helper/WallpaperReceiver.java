package org.stocklite.helper;

import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.util.Log;

/**
 * Sets a plain black wallpaper (home + lock), or restores Android's default.
 * Only callable over adb: the receiver requires android.permission.DUMP, which the shell has
 * and normal apps can't get.
 *
 *   adb shell am broadcast -n org.stocklite.helper/.WallpaperReceiver --es mode black
 *   adb shell am broadcast -n org.stocklite.helper/.WallpaperReceiver --es mode default
 *   adb shell am broadcast -n org.stocklite.helper/.WallpaperReceiver --es mode ui   (installer: screen layout
 *       -> /sdcard/Android/data/org.stocklite.helper/files/ui.xml)
 */
public class WallpaperReceiver extends BroadcastReceiver {
    private static final String TAG = "StockOSLiteBlueHelper";

    @Override
    public void onReceive(Context context, Intent intent) {
        String mode = intent.getStringExtra("mode");
        if ("ui".equals(mode)) {                           // PC installer (adb only): describe the screen
            final PendingResult pr = goAsync();
            final java.io.File out = new java.io.File(context.getExternalFilesDir(null), "ui.xml");
            new Thread(() -> {
                String r;
                try { r = KeyService.dumpUi(out) ? "ok:ui" : "error:service not running"; }
                catch (Throwable t) { Log.w(TAG, "ui dump failed", t); r = "error:" + t.getClass().getSimpleName(); }
                pr.setResultData(r);
                pr.finish();
            }).start();
            return;
        }
        if ("armsx2close".equals(mode)) {                  // test hook (adb only): same as a Home double tap in ARMSX2
            setResultData(KeyService.testArmsx2Close() ? "ok:armsx2close" : "error:service not running");
            return;
        }
        if ("raquit".equals(mode) || "raquithold".equals(mode)) {   // test hook (adb only): Home double tap / hold in RetroArch
            setResultData(KeyService.testQuitRetroArch("raquit".equals(mode)) ? "ok:" + mode : "error:service not running");
            return;
        }
        if ("dolphinclose".equals(mode)) {                 // test hook (adb only): Home double tap in Dolphin
            setResultData(KeyService.testCloseDolphin() ? "ok:dolphinclose" : "error:service not running");
            return;
        }
        if ("clearall".equals(mode)) {                     // test hook (adb only): same as holding the side button
            setResultData(KeyService.testClearAll() ? "ok:clearall" : "error:service not running");
            return;
        }
        WallpaperManager wm = WallpaperManager.getInstance(context);
        int which = WallpaperManager.FLAG_SYSTEM | WallpaperManager.FLAG_LOCK;
        try {
            if ("default".equals(mode)) {
                wm.clear(which);
            } else {
                Bitmap black = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
                black.eraseColor(Color.BLACK);
                wm.setBitmap(black, null, true, which);
            }
            setResultCode(1);
            setResultData("ok:" + (mode == null ? "black" : mode));
        } catch (Exception e) {
            Log.w(TAG, "wallpaper " + mode + " failed", e);
            setResultCode(0);
            setResultData("error:" + e.getClass().getSimpleName());
        }
    }
}
