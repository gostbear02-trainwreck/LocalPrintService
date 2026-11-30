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

public final class SettingsActivity extends Activity {
    private LinearLayout root, results;
    private TextView status;
    private Button scan;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private BluetoothLeScanner scanner;
    private boolean scanning;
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
        root.addView(text("Print darkness",18));
        Spinner darkness=new Spinner(this); ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Light","Medium","Dark"});
        darkness.setAdapter(a); darkness.setSelection(Prefs.density(this)/5-1); root.addView(darkness);
        darkness.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int position,long id){Prefs.of(SettingsActivity.this).edit().putInt("density",(position+1)*5).apply();}
            public void onNothingSelected(AdapterView<?> p){}
        });
        Switch continuous=new Switch(this); continuous.setText("Fit to content (trim blank bottom)");
        continuous.setChecked(Prefs.of(this).getBoolean("continuous",false)); root.addView(continuous);
        continuous.setOnCheckedChangeListener((v,b)->Prefs.of(this).edit().putBoolean("continuous",b).apply());
        TextView margin=text("Continuous-mode tear-off margin: "+Prefs.margin(this)+" mm",16);root.addView(margin);
        SeekBar sb=new SeekBar(this);sb.setMax(30);sb.setProgress(Prefs.margin(this));root.addView(sb);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int n,boolean user){margin.setText("Continuous-mode tear-off margin: "+n+" mm");if(user)Prefs.of(SettingsActivity.this).edit().putInt("margin",n).apply();}
            public void onStartTrackingTouch(SeekBar bar){} public void onStopTrackingTouch(SeekBar bar){}
        });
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
    @Override protected void onStop(){stopScan("");super.onStop();}
}
