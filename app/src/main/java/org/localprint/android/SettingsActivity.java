package org.localprint.android;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.*;
import java.util.HashSet;

public class SettingsActivity extends Activity {
    private LinearLayout root, results;
    private TextView status;
    private Button scan;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private BluetoothLeScanner scanner;
    private boolean scanning;
    private java.util.concurrent.atomic.AtomicBoolean diagnosticCancel;
    private final HashSet<String> seen=new HashSet<>();
    private final Runnable stopTask=()->stopScan("Scan finished. Choose your printer above.");

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        root=Ui.screen(this);
        Ui.title(root,"Local Print Service");
        Ui.label(root,"Experimental • PD-A4 • Offline only",14);
        LinearLayout printer=Ui.card(root,"Printer setup");
        status=Ui.label(printer,savedLabel(),15);
        scan=Ui.button(printer,"Find nearby PD-A4 printers",true);
        scan.setOnClickListener(v->beginScan());
        results=Ui.column(this);Ui.add(printer,results,0);
        Button forget=Ui.button(printer,"Forget saved printer",false);
        forget.setOnClickListener(v->{stopScan("");Prefs.of(this).edit().remove("address").remove("name").apply();status.setText(savedLabel());});
        LinearLayout options=Ui.card(root,"Print options");
        Ui.button(options,"Default print options",false).setOnClickListener(v->startActivity(new android.content.Intent(this,PrintOptionsActivity.class)));
        LinearLayout statusCard=Ui.card(root,"Printer status");
        TextView batteryStatus=Ui.label(statusCard,"Battery: not checked",15);
        Button check=Ui.button(statusCard,"Check connection and battery",false);
        check.setOnClickListener(v->checkPrinter(check,batteryStatus));
        Ui.button(statusCard,"Print test page",false).setOnClickListener(v->{
            if(Prefs.of(this).getString("address",null)==null||!Prefs.permitted(this)){
                Toast.makeText(this,"Save a printer and grant Nearby devices permission first.",Toast.LENGTH_LONG).show();return;
            }
            try{TestPage.open(this);}catch(Exception e){Toast.makeText(this,"Cannot open print menu: "+e.getMessage(),Toast.LENGTH_LONG).show();}
        });
        Ui.label(statusCard,"Short test: choose Short test (8.5 × 2 in) in Android and Automatic in print options, or Fit to content.",14);
        LinearLayout monitoring=Ui.card(root,"Battery monitoring");
        Switch warnings=new Switch(this);warnings.setText("Warn when battery is low");warnings.setTextColor(Ui.TEXT);warnings.setChecked(Prefs.batteryWarnings(this));Ui.add(monitoring,warnings,8);
        TextView thresholdLabel=Ui.label(monitoring,"Low battery warning threshold",16);
        Ui.Choice threshold=new Ui.Choice(this,"10%","15%","20%","25%","30%");threshold.setSelection((Prefs.batteryThreshold(this)-10)/5);Ui.add(monitoring,threshold,6);
        threshold.setEnabled(warnings.isChecked());thresholdLabel.setAlpha(warnings.isChecked()?1f:0.45f);
        warnings.setOnCheckedChangeListener((v,enabled)->{Prefs.of(this).edit().putBoolean("batteryWarnings",enabled).apply();threshold.setEnabled(enabled);thresholdLabel.setAlpha(enabled?1f:0.45f);});
        threshold.onChange(()->Prefs.of(this).edit().putInt("batteryThreshold",10+threshold.getSelectedItemPosition()*5).apply());
        Ui.label(monitoring,"Check once before each print. Vendor readings are experimental; missing readings will not stop printing.",14);
        Ui.button(monitoring,"Enable print notifications",false).setOnClickListener(v->PrintNotifications.request(this));
        Ui.label(monitoring,"Optional notifications for low battery and manual page confirmation. No internet access.",14);
        LinearLayout diagnostics=Ui.card(root,"Advanced settings");
        Ui.button(diagnostics,"Advanced Bluetooth settings",false).setOnClickListener(v->showBluetoothSettings());
        Ui.button(diagnostics,"View printer discovery log",false).setOnClickListener(v->showDiscoveryLog());
        Ui.button(root,"Done",true).setOnClickListener(v->finish());
    }
    private void showDiscoveryLog(){
        String history=DiscoveryLog.read(this);
        String report="Saved printer: "+Prefs.of(this).getString("name","None")+"\nNearby devices permission: "+(Prefs.permitted(this)?"Granted":"Missing")+"\n\n"+(history.isEmpty()?"No discovery events recorded yet.":history);
        ScrollView scroll=new ScrollView(this);TextView text=text(report,14);text.setTextIsSelectable(true);text.setPadding(24,16,24,16);scroll.addView(text);
        new AlertDialog.Builder(this).setTitle("Printer discovery log").setView(scroll)
            .setPositiveButton("Copy",(d,w)->{android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);if(clipboard!=null)clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Printer discovery",report));})
            .setNeutralButton("Clear",(d,w)->DiscoveryLog.clear(this)).setNegativeButton("Close",null).show();
    }
    private void showBluetoothSettings(){
        LinearLayout panel=Ui.column(this);int padding=Ui.dp(this,20);panel.setPadding(padding,Ui.dp(this,8),padding,Ui.dp(this,8));
        Ui.label(panel,"Packet size (bytes)",16);
        int[] sizes={64,128,200,244};Ui.Segments packet=new Ui.Segments(this,"64","128","200","244");
        for(int i=0;i<sizes.length;i++)if(sizes[i]==Prefs.packetSize(this))packet.setSelection(i);
        Ui.add(panel,packet,6);Ui.label(panel,"200 bytes is our tested default.",14);
        TextView delayLabel=Ui.label(panel,"Packet delay: "+Prefs.packetDelay(this)+" ms",16);
        SeekBar delay=new SeekBar(this);delay.setMax(75);delay.setProgress(Prefs.packetDelay(this)-5);Ui.slider(delay);Ui.add(panel,delay,0);
        delay.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int n,boolean user){delayLabel.setText("Packet delay: "+(n+5)+" ms");}
            public void onStartTrackingTouch(SeekBar b){} public void onStopTrackingTouch(SeekBar b){}
        });
        panel.addView(text("Changing these settings can cause stretched images, missing data or failed prints. 200 bytes / 5 ms worked in the browser test. Native Android timing still needs verification.",14));
        new AlertDialog.Builder(this).setTitle("Advanced Bluetooth settings").setView(panel)
            .setPositiveButton("Save",(d,w)->Prefs.of(this).edit().putInt("packetSize",sizes[packet.getSelectedItemPosition()]).putInt("packetDelay",delay.getProgress()+5).apply())
            .setNeutralButton("Restore defaults",(d,w)->{Prefs.of(this).edit().putInt("packetSize",200).putInt("packetDelay",5).apply();Toast.makeText(this,"Restored 200 bytes / 5 ms",Toast.LENGTH_SHORT).show();})
            .setNegativeButton("Cancel",null).show();
    }
    private void checkPrinter(Button button,TextView output){
        String address=Prefs.of(this).getString("address",null);
        if(address==null||!Prefs.permitted(this)){output.setText("Save a printer and grant Nearby devices permission first.");return;}
        if(diagnosticCancel!=null)return;
        stopScan("");button.setEnabled(false);scan.setEnabled(false);output.setText("Connecting and verifying printer...");
        java.util.concurrent.atomic.AtomicBoolean cancel=new java.util.concurrent.atomic.AtomicBoolean();
        diagnosticCancel=cancel;int size=Prefs.packetSize(this);
        new Thread(()->{
            String result;
            try(PdA4Transport transport=PdA4Transport.open(getApplicationContext(),cancel,address,size)){
                String battery;
                try{
                    int n=transport.readBattery();
                    battery=n<0?"Standard battery service unavailable":n+"% (standard Bluetooth)";
                    DiscoveryLog.add(getApplicationContext(),"Battery check: "+battery);
                }catch(Exception e){battery="Unavailable ("+e.getMessage()+")";DiscoveryLog.add(getApplicationContext(),"Standard battery query failed: "+e.getMessage());}
                String vendor;
                String printerState="Unavailable";
                try{
                    PdA4Transport.VendorReport report=transport.probeVendorStatus();
                    vendor=report.raw();
                    printerState=PdA4Transport.statusDescription(report.status());
                    if(report.percent()>=0&&!battery.endsWith("(standard Bluetooth)")){
                        battery=report.percent()+"% (PD-A4"+(report.corroborated()?", matching device info":"; experimental")+")";
                    }
                }
                catch(Exception e){vendor="Vendor query stopped: "+e.getMessage();DiscoveryLog.add(getApplicationContext(),vendor);}
                result="Model: PD-A4 verified\nNegotiated MTU: "+transport.mtu()+" bytes\nBattery: "+battery+"\nStatus: "+printerState+"\n\nRaw vendor responses:\n"+vendor+"\n\nCopy the printer discovery log for analysis.";
            }catch(Exception e){result="Connection check failed: "+e.getMessage();}
            final String message=result;
            runOnUiThread(()->{diagnosticCancel=null;if(!isFinishing()&&!isDestroyed()){button.setEnabled(true);scan.setEnabled(true);output.setText(cancel.get()?"Check cancelled":message);}});
        },"printer-diagnostics").start();
    }
    private TextView text(String s,int size){TextView t=Ui.text(this,s,size,Ui.MUTED,false);t.setPadding(0,Ui.dp(this,8),0,Ui.dp(this,4));return t;}
    private String savedLabel(){return "Saved printer: "+Prefs.of(this).getString("name","None");}
    private void beginScan(){
        if(scanning){stopScan("Scan stopped.");return;}
        if(!Prefs.permitted(this)){requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT},1);return;}
        try {
            BluetoothManager manager=getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
            if(adapter==null||!adapter.isEnabled()){status.setText("Turn Bluetooth on first.");return;}
            scanner=adapter.getBluetoothLeScanner();
            if(scanner==null){status.setText("BLE scanning unavailable.");return;}
            results.removeAllViews();seen.clear();scanning=true;scan.setText("Stop scan");
            status.setText("Scanning for PD-A4...");
            scanner.startScan(null,new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),callback);
            handler.postDelayed(stopTask,12000);
        }catch(Exception e){stopScan("Scan error: "+e.getMessage());}
    }
    private final ScanCallback callback=new ScanCallback(){
        @Override public void onScanResult(int type,ScanResult result){runOnUiThread(()->{
            if(!scanning||!Prefs.permitted(SettingsActivity.this))return;
            try{
                String name=result.getScanRecord()==null?null:result.getScanRecord().getDeviceName();
                if(name==null)name=result.getDevice().getName();
                if(name==null||!name.startsWith("PD-A4"))return;
                String address=result.getDevice().getAddress();
                if(!seen.add(address))return;
                final String selected=name;
                Button b=Ui.button(results,name+"\n"+address,false);
                b.setOnClickListener(v->{stopScan("");Prefs.of(SettingsActivity.this).edit().putString("address",address).putString("name",selected).apply();status.setText(savedLabel());});
            }catch(SecurityException ignored){}
        });}
        @Override public void onScanFailed(int code){runOnUiThread(()->stopScan("Scan failed: "+code));}
    };
    private void stopScan(String message){handler.removeCallbacks(stopTask);if(scanning&&scanner!=null){try{scanner.stopScan(callback);}catch(Exception ignored){}}scanning=false;if(scan!=null)scan.setText("Find nearby PD-A4 printers");if(status!=null&&!message.isEmpty())status.setText(message);}
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] results){super.onRequestPermissionsResult(code,p,results);if(code==1){if(Prefs.permitted(this))beginScan();else status.setText("Nearby devices permission is required.");}}
    @Override protected void onStop(){stopScan("");if(diagnosticCancel!=null)diagnosticCancel.set(true);super.onStop();}
}
