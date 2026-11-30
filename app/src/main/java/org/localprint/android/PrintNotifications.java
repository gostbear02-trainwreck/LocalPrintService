package org.localprint.android;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Local, optional notifications. No document names or content are included. */
public final class PrintNotifications extends BroadcastReceiver {
    private static final String PAGE="page_confirmation", BATTERY="battery_warning";
    private static final int PAGE_ID=4101,BATTERY_ID=4102;
    private static final long LIMIT=15*60*1000L;
    private record Wait(String token,AtomicReference<String> decision){}
    private static final AtomicReference<Wait> active=new AtomicReference<>();
    static NotificationManager manager(Context c){return c.getSystemService(NotificationManager.class);}
    static void channels(Context c){
        NotificationManager m=manager(c);if(m==null)return;
        m.createNotificationChannel(new NotificationChannel(PAGE,"Page confirmation",NotificationManager.IMPORTANCE_HIGH));
        m.createNotificationChannel(new NotificationChannel(BATTERY,"Printer battery warnings",NotificationManager.IMPORTANCE_DEFAULT));
    }
    static boolean allowed(Context c,String channel){
        channels(c);NotificationManager m=manager(c);
        if(m==null||!m.areNotificationsEnabled())return false;
        if(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return false;
        NotificationChannel ch=m.getNotificationChannel(channel);
        return ch!=null&&ch.getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }
    static boolean canConfirm(Context c){return allowed(c,PAGE);}
    static void request(Activity a){
        channels(a);
        if(Build.VERSION.SDK_INT>=33&&a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},402);
        }else{
            Intent i=new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,a.getPackageName());
            a.startActivity(i);
        }
    }
    private static PendingIntent action(Context c,String token,String choice){
        Intent i=new Intent(c,PrintNotifications.class).setAction("org.localprint.android."+choice)
            .setData(Uri.parse("localprint://page/"+token+"/"+choice)).putExtra("token",token);
        return PendingIntent.getBroadcast(c,0,i,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_ONE_SHOT);
    }
    @Override public void onReceive(Context c,Intent i){
        Wait w=active.get();if(w==null||!w.token().equals(i.getStringExtra("token")))return;
        String a=i.getAction();
        if("org.localprint.android.continue".equals(a))w.decision().compareAndSet(null,"continue");
        else if("org.localprint.android.cancel".equals(a))w.decision().compareAndSet(null,"cancel");
    }
    static void awaitContinue(Context c,AtomicBoolean cancel,int done,int total)throws Exception{
        if(!canConfirm(c))throw new IOException("Page confirmation notifications are disabled; remaining pages not sent");
        Wait w=new Wait(UUID.randomUUID().toString(),new AtomicReference<>());
        if(!active.compareAndSet(null,w))throw new IOException("Another page confirmation is active");
        NotificationManager m=manager(c);
        try{
            Notification n=new Notification.Builder(c,PAGE).setSmallIcon(android.R.drawable.ic_menu_print)
                .setContentTitle("Ready for the next page")
                .setContentText("Sheet "+done+" of "+total+" sent. Tear off the paper, then continue.")
                .setStyle(new Notification.BigTextStyle().bigText("Sheet "+done+" of "+total+" sent. Tear off the paper, then tap Continue."))
                .setOngoing(true).setOnlyAlertOnce(true).setTimeoutAfter(LIMIT)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,"Cancel print",action(c,w.token(),"cancel")).build())
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_play,"Continue",action(c,w.token(),"continue")).build()).build();
            m.notify(PAGE_ID,n);
            DiscoveryLog.add(c,"Manual page confirmation: waiting after sheet "+done+" of "+total);
            long until=SystemClock.elapsedRealtime()+LIMIT;
            while(true){
                if(cancel.get()||Thread.currentThread().isInterrupted())throw new IOException("Cancelled");
                String decision=w.decision().get();
                if("cancel".equals(decision)){cancel.set(true);throw new IOException("Cancelled");}
                if("continue".equals(decision)){DiscoveryLog.add(c,"Manual page confirmation: Continue pressed");return;}
                if(SystemClock.elapsedRealtime()>=until)throw new IOException("Page confirmation expired after 15 minutes; remaining pages not sent");
                if(!canConfirm(c))throw new IOException("Page confirmation notifications disabled; remaining pages not sent");
                Thread.sleep(250);
            }
        }finally{active.compareAndSet(w,null);m.cancel(PAGE_ID);}
    }
    static boolean battery(Context c,String message){
        if(!allowed(c,BATTERY))return false;
        try{
            manager(c).notify(BATTERY_ID,new Notification.Builder(c,BATTERY)
                .setSmallIcon(android.R.drawable.ic_dialog_alert).setContentTitle("Printer battery low")
                .setContentText(message).setStyle(new Notification.BigTextStyle().bigText(message))
                .setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build());
            return true;
        }catch(RuntimeException e){DiscoveryLog.add(c,"Battery notification unavailable: "+e.getMessage());return false;}
    }
}
