package org.stocklite.helper;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;

/**
 * Starts a DS game in melonDS (standalone) for liteBlue.
 *
 * liteBlue hands over the game's normal file path ("--es path /storage/.../ROMs/NDS/game.nds"), but melonDS
 * only starts games it found in its own ROM folder, and it knows them by their folder-picker address
 * (content://com.android.externalstorage.documents/tree/<folder>/document/<file>). The installer gives
 * melonDS the games folder's DS folder (the folder right under ROMs), so the address is built for that folder.
 * Nothing is read or opened here: the address is only passed on to melonDS.
 */
public class MelonLaunchActivity extends Activity {
    static final String MELONDS_PKG = "me.magnum.melonds";
    private static final String AUTHORITY = "com.android.externalstorage.documents";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String path = getIntent().getStringExtra("path");
        Uri uri = path == null ? null : documentUri(path);
        if (uri == null) {
            android.util.Log.w("StockOSLiteBlueHelper", "melonDS launch: can't use path " + path);
            finish();
            return;
        }
        Intent i = new Intent(MELONDS_PKG + ".LAUNCH_ROM");
        i.setComponent(new ComponentName(MELONDS_PKG, "me.magnum.melonds.ui.emulator.EmulatorActivity"));
        i.setData(uri);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            android.util.Log.i("StockOSLiteBlueHelper", "melonDS launch: " + uri);
        } catch (RuntimeException e) {
            android.util.Log.w("StockOSLiteBlueHelper", "melonDS launch failed: " + e);
        }
        finish();
    }

    /** /storage/<volume>/<rel> (or /storage/emulated/0/<rel>) -> tree-based document address. */
    static Uri documentUri(String path) {
        String volume, rel;
        if (path.startsWith("/storage/emulated/0/")) { volume = "primary"; rel = path.substring(20); }
        else if (path.startsWith("/sdcard/")) { volume = "primary"; rel = path.substring(8); }
        else if (path.startsWith("/storage/")) {
            int slash = path.indexOf('/', 9);
            if (slash < 0) return null;
            volume = path.substring(9, slash);
            rel = path.substring(slash + 1);
        } else return null;
        String[] parts = rel.split("/");
        if (parts.length < 2) return null;
        // The folder melonDS was given: the one right under a folder named ROMs (any case), else the game's own folder.
        int end = parts.length - 1;
        for (int k = 0; k < parts.length - 2; k++) {
            if (parts[k].equalsIgnoreCase("roms")) { end = k + 2; break; }
        }
        StringBuilder tree = new StringBuilder();
        for (int k = 0; k < end; k++) { if (k > 0) tree.append('/'); tree.append(parts[k]); }
        Uri treeUri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, volume + ":" + tree);
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, volume + ":" + rel);
    }
}
