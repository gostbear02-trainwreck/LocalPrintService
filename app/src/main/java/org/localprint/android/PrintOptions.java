package org.localprint.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.print.PrintJobInfo;

/** Immutable snapshot of printer-specific options for one queued job. */
record PrintOptions(int density,int brightness,int contrast,int threshold,int photo,int alignment,int continuous,int margin,int paperSize,int customLength,int loadedWidthTenths,int pagePauseSeconds) {
    static final String[] KEYS={"density","brightness","contrast","threshold","photo","alignment","continuousMode","margin","paperSize","customLength","loadedWidthTenths","pagePauseSeconds"};
    static final int[] DEFAULTS={15,0,0,128,0,1,0,5,0,0,2160,10};
    static final int[] PAGE_PAUSES={0,5,10,15,20,30,-1};
    static int validPagePause(int seconds){for(int n:PAGE_PAUSES)if(n==seconds)return n;return 10;}
    static int clamp(int n,int min,int max){return Math.max(min,Math.min(max,n));}
    static PrintOptions read(Context c,PrintJobInfo job){
        SharedPreferences p=Prefs.of(c);
        int[] v=DEFAULTS.clone();
        for(int i=0;i<v.length;i++){
            if(i==6)v[i]=p.getInt(KEYS[i],p.getBoolean("continuous",false)?1:0);
            else v[i]=p.getInt(KEYS[i],v[i]);
            if(job!=null&&job.hasAdvancedOption(KEYS[i]))v[i]=job.getAdvancedIntOption(KEYS[i]);
        }
        return from(v);
    }
    static PrintOptions from(int[] v){
        int d=v[0];return new PrintOptions(d==5||d==10||d==15?d:15,clamp(v[1],-100,100),clamp(v[2],-100,100),clamp(v[3],1,254),clamp(v[4],0,1),clamp(v[5],0,2),clamp(v[6],0,1),clamp(v[7],0,30),v[8]==4&&(v[9]<50||v[9]>500)?0:clamp(v[8],0,4),v[9]>=50&&v[9]<=500?v[9]:0,v[10]>=570&&v[10]<=2160?v[10]:2160,validPagePause(v[11]));
    }
    int[] values(){return new int[]{density,brightness,contrast,threshold,photo,alignment,continuous,margin,paperSize,customLength,loadedWidthTenths,pagePauseSeconds};}
    void save(Context c){SharedPreferences.Editor e=Prefs.of(c).edit();int[] v=values();for(int i=0;i<v.length;i++)e.putInt(KEYS[i],v[i]);e.apply();}
    void apply(PrintJobInfo.Builder b){int[] v=values();for(int i=0;i<v.length;i++)b.putAdvancedOption(KEYS[i],v[i]);}
}
