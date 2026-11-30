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
    static int packetSize(Context c){int n=of(c).getInt("packetSize",200);return n==64||n==128||n==200||n==244?n:200;}
    static int packetDelay(Context c){return Math.max(5,Math.min(80,of(c).getInt("packetDelay",5)));}
    static boolean batteryWarnings(Context c){return of(c).getBoolean("batteryWarnings",true);}
    static int batteryThreshold(Context c){int n=of(c).getInt("batteryThreshold",20);return n>=10&&n<=30&&n%5==0?n:20;}
    static int margin(Context c) { return Math.max(0,Math.min(30,of(c).getInt("margin",5))); }
}
