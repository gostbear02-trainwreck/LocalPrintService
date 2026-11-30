package org.localprint.android;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

final class Prefs {
    static SharedPreferences of(Context c) { return c.getSharedPreferences("printer", Context.MODE_PRIVATE); }
    static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED &&
            c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;
    }
    static int density(Context c) { int n=of(c).getInt("density",15); return n==5||n==10||n==15?n:15; }
    static int margin(Context c) { return Math.max(0,Math.min(30,of(c).getInt("margin",5))); }
}
