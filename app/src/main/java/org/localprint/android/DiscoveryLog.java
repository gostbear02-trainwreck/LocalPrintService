package org.localprint.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Small, local-only diagnostic history. Never records document content. */
final class DiscoveryLog {
    private static final String KEY="discoveryLog";
    static synchronized void add(Context c,String s){
        Log.i("LocalPrintDiscovery",s);
        SharedPreferences p=Prefs.of(c);
        String old=p.getString(KEY,"");
        String line=new SimpleDateFormat("HH:mm:ss",Locale.US).format(new Date())+" "+s+"\n";
        String all=old+line;
        if(all.length()>6000){int i=all.indexOf('\n',all.length()-6000);all=i>=0?all.substring(i+1):all.substring(all.length()-6000);}
        p.edit().putString(KEY,all).apply();
    }
    static String read(Context c){return Prefs.of(c).getString(KEY,"");}
    static synchronized void clear(Context c){Prefs.of(c).edit().remove(KEY).apply();}
}
