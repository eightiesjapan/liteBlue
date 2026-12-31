package org.stocklite.helper;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

/** frontBlue's Settings > Screen and lights asks here for the stick lights. Only apps signed with our own key get an answer. */
public class LightsProvider extends ContentProvider {
    @Override public Bundle call(String method, String arg, Bundle extras) {
        int uid = Binder.getCallingUid();
        if (uid != Process.myUid() && getContext().getPackageManager().checkSignatures(uid, Process.myUid()) != PackageManager.SIGNATURE_MATCH)
            throw new SecurityException("not for this app");
        if ("set".equals(method)) {
            Bundle b = new Bundle();
            b.putBoolean("started", extras != null && KeyService.setLights(extras));
            return b;
        }
        if ("state".equals(method)) { Bundle b = new Bundle(Lights.state); b.putBoolean("ready", KeyService.running()); return b; }
        if ("resume".equals(method)) { KeyService.setResume(getContext(), extras != null && extras.getBoolean("on")); return new Bundle(); }
        if ("hz".equals(method)) { KeyService.setSteady(arg); return new Bundle(); }
        return null;
    }
    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}