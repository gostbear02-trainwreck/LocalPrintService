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
        ScrollView scroll=new ScrollView(this);
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(24,24,24,24);
        scroll.addView(root); scroll.setFitsSystemWindows(true); setContentView(scroll);
        TextView title=text("Local Print Service",24); root.addView(title);
        root.addView(text("Experimental • PD-A4 • Offline only",16));
        status=text(savedLabel(),16); root.addView(status);
        scan=new Button(this); scan.setText("Find nearby PD-A4 printers"); root.addView(scan);
        scan.setOnClickListener(v->beginScan());
        results=new LinearLayout(this); results.setOrientation(LinearLayout.VERTICAL); root.addView(results);
        Button forget=new Button(this); forget.setText("Forget saved printer"); root.addView(forget);
        forget.setOnClickListener(v->{stopScan(""); Prefs.of(this).edit().remove("address").remove("name").apply(); status.setText(savedLabel());});
        Button printDefaults=new Button(this);printDefaults.setText("Default print options");root.addView(printDefaults);
        printDefaults.setOnClickListener(v->startActivity(new android.content.Intent(this,PrintOptionsActivity.class)));
        root.addView(text("Printer status",18));
        TextView batteryStatus=text("Battery: not checked",16);root.addView(batteryStatus);
        Button check=new Button(this);check.setText("Check connection and battery");root.addView(check);
        check.setOnClickListener(v->checkPrinter(check,batteryStatus));
        Button advanced=new Button(this);advanced.setText("Advanced Bluetooth settings");root.addView(advanced);
        advanced.setOnClickListener(v->showBluetoothSettings());
        Button discovery=new Button(this);discovery.setText("View printer discovery log");root.addView(discovery);
        discovery.setOnClickListener(v->showDiscoveryLog());
        root.addView(text("Optional custom paper length (50–500 mm)",18));
        EditText custom=new EditText(this);custom.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        custom.setHint("Blank = disabled");int saved=Prefs.of(this).getInt("customLength",0);
        if(saved>0)custom.setText(String.valueOf(saved));root.addView(custom);
        Button saveLength=new Button(this);saveLength.setText("Save custom paper length");root.addView(saveLength);
        saveLength.setOnClickListener(v->{
            try{String s=custom.getText().toString().trim();int n=s.isEmpty()?0:Integer.parseInt(s);
                if(n!=0&&(n<50||n>500)){custom.setError("Enter 50–500 mm, or blank");return;}
                Prefs.of(this).edit().putInt("customLength",n).apply();Toast.makeText(this,"Saved",Toast.LENGTH_SHORT).show();
            }catch(NumberFormatException e){custom.setError("Invalid length");}
        });
        root.addView(text("Fixed mode prints the native page size without extra feed. Continuous mode trims blank bottom rows. The printer will connect automatically when you print. Physical completion is not yet verified by the driver.",16));
        Button done=new Button(this);done.setText("Done");root.addView(done);done.setOnClickListener(v->finish());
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
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(24,12,24,12);
        panel.addView(text("Packet size (bytes)",16));
        int[] sizes={64,128,200,244};Spinner packet=new Spinner(this);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"64","128","200 (verified)","244"});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);packet.setAdapter(adapter);
        for(int i=0;i<sizes.length;i++)if(sizes[i]==Prefs.packetSize(this))packet.setSelection(i);
        panel.addView(packet);
        TextView delayLabel=text("Packet delay: "+Prefs.packetDelay(this)+" ms",16);panel.addView(delayLabel);
        SeekBar delay=new SeekBar(this);delay.setMax(75);delay.setProgress(Prefs.packetDelay(this)-5);panel.addView(delay);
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
            try(PdA4Transport transport=new PdA4Transport(getApplicationContext(),cancel)){
                transport.connect(address,size);
                String battery;
                try{int n=transport.readBattery();battery=n<0?"Not reported by standard Bluetooth battery service":n+"%";}catch(Exception e){battery="Unavailable ("+e.getMessage()+")";}
                result="Model: PD-A4 verified\nNegotiated MTU: "+transport.mtu()+" bytes\nBattery: "+battery;
            }catch(Exception e){result="Connection check failed: "+e.getMessage();}
            final String message=result;
            runOnUiThread(()->{diagnosticCancel=null;if(!isFinishing()&&!isDestroyed()){button.setEnabled(true);scan.setEnabled(true);output.setText(cancel.get()?"Check cancelled":message);}});
        },"printer-diagnostics").start();
    }
    private TextView text(String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setPadding(0,12,0,8);return t;}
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
                Button b=new Button(SettingsActivity.this);b.setText(name+"\n"+address);results.addView(b);
                b.setOnClickListener(v->{stopScan("");Prefs.of(SettingsActivity.this).edit().putString("address",address).putString("name",selected).apply();status.setText(savedLabel());});
            }catch(SecurityException ignored){}
        });}
        @Override public void onScanFailed(int code){runOnUiThread(()->stopScan("Scan failed: "+code));}
    };
    private void stopScan(String message){handler.removeCallbacks(stopTask);if(scanning&&scanner!=null){try{scanner.stopScan(callback);}catch(Exception ignored){}}scanning=false;if(scan!=null)scan.setText("Find nearby PD-A4 printers");if(status!=null&&!message.isEmpty())status.setText(message);}
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] results){super.onRequestPermissionsResult(code,p,results);if(code==1){if(Prefs.permitted(this))beginScan();else status.setText("Nearby devices permission is required.");}}
    @Override protected void onStop(){stopScan("");if(diagnosticCancel!=null)diagnosticCancel.set(true);super.onStop();}
}
