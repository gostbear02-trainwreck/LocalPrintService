package org.localprint.android;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.print.PrintJobInfo;
import android.printservice.PrintService;
import android.view.View;
import android.widget.*;

public final class PrintOptionsActivity extends Activity {
    private Spinner density,mode,alignment,length,paperSize;
    private EditText customLength;
    private TextView sizeLabel,customLabel;
    private SeekBar brightness,contrast,threshold,margin;
    private CheckBox remember;
    private LinearLayout root;
    private TextView paperLabel;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        PrintJobInfo job=getIntent().getParcelableExtra(PrintService.EXTRA_PRINT_JOB_INFO);
        boolean defaults=job==null;
        ScrollView scroll=new ScrollView(this);scroll.setFitsSystemWindows(true);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(24,24,24,24);
        scroll.addView(root);setContentView(scroll);
        label(defaults?"Default print options":"Advanced print options",24);
        if(job!=null&&job.getAttributes()!=null&&job.getAttributes().getMediaSize()!=null){
            android.print.PrintAttributes.MediaSize m=job.getAttributes().getMediaSize();
            label("Android layout: "+m.getLabel(getPackageManager()),15);
        }else label("Paper settings apply to the printed roll.",15);
        density=spinner("Print darkness",new String[]{"Light (5)","Medium (10)","Dark (15)"});
        mode=spinner("Image processing",new String[]{"Document — sharp black and white","Photo — simulated gray shades"});
        brightness=slider("Brightness",-100,100,"");
        contrast=slider("Contrast",-100,100,"");
        threshold=slider("Black threshold",1,254,"");
        alignment=spinner("Paper alignment",new String[]{"Left","Center","Right"});
        length=spinner("Paper length",new String[]{"Selected paper size","Fit to content"});
        sizeLabel=label("Paper size",17);
        paperSize=new Spinner(this);
        ArrayAdapter<String> sizes=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"Automatic (received document)","US Letter — 8.5 × 11 in","US Legal — 8.5 × 14 in","A4 — 210 × 297 mm","Custom length"});
        sizes.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);paperSize.setAdapter(sizes);root.addView(paperSize);
        customLabel=label("Custom roll length (50–500 mm)",16);
        customLength=new EditText(this);customLength.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);customLength.setHint("Length in mm");root.addView(customLength);
        margin=slider("Fit-to-content tear-off margin",0,30," mm");
        paperLabel=label("Fixed mode uses the selected page length with no added feed.",15);
        remember=new CheckBox(this);remember.setText("Remember these settings for future prints");remember.setChecked(defaults);remember.setVisibility(defaults?View.GONE:View.VISIBLE);root.addView(remember);
        Button reset=button("Reset to defaults");reset.setOnClickListener(v->fill(PrintOptions.from(PrintOptions.DEFAULTS)));
        Button save=button(defaults?"Save defaults":"Apply to this print");
        save.setOnClickListener(v->{
            int custom=0;
            String value=customLength.getText().toString().trim();
            boolean requireCustom=length.getSelectedItemPosition()==0&&paperSize.getSelectedItemPosition()==4;
            if(!value.isEmpty()){try{custom=Integer.parseInt(value);}catch(NumberFormatException e){if(requireCustom){customLength.setError("Enter 50–500 mm");return;}}}
            if(requireCustom&&(custom<50||custom>500)){customLength.setError("Enter 50–500 mm");return;}
            if(custom<50||custom>500)custom=0;
            PrintOptions o=PrintOptions.from(new int[]{(density.getSelectedItemPosition()+1)*5,brightness.getProgress()-100,contrast.getProgress()-100,threshold.getProgress()+1,mode.getSelectedItemPosition(),alignment.getSelectedItemPosition(),length.getSelectedItemPosition(),margin.getProgress(),paperSize.getSelectedItemPosition(),custom});
            if(defaults||remember.isChecked())o.save(this);
            if(job!=null){PrintJobInfo.Builder b=new PrintJobInfo.Builder(job);o.apply(b);setResult(RESULT_OK,new Intent().putExtra(PrintService.EXTRA_PRINT_JOB_INFO,b.build()));}
            finish();
        });
        button("Cancel").setOnClickListener(v->finish());
        fill(PrintOptions.read(this,job));
        AdapterView.OnItemSelectedListener paperListener=new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int pos,long id){refreshPaper();}
            public void onNothingSelected(AdapterView<?> p){}
        };
        length.setOnItemSelectedListener(paperListener);paperSize.setOnItemSelectedListener(paperListener);
        refreshPaper();
    }
    private void fill(PrintOptions o){density.setSelection(o.density()/5-1);mode.setSelection(o.photo());brightness.setProgress(o.brightness()+100);contrast.setProgress(o.contrast()+100);threshold.setProgress(o.threshold()-1);alignment.setSelection(o.alignment());length.setSelection(o.continuous());margin.setProgress(o.margin());paperSize.setSelection(o.paperSize());customLength.setText(o.customLength()>0?String.valueOf(o.customLength()):"");refreshPaper();}
    private void refreshPaper(){
        boolean fixed=length.getSelectedItemPosition()==0;
        paperSize.setEnabled(fixed);sizeLabel.setAlpha(fixed?1f:0.45f);paperSize.setAlpha(fixed?1f:0.45f);
        boolean custom=paperSize.getSelectedItemPosition()==4;
        customLabel.setVisibility(custom?View.VISIBLE:View.GONE);customLength.setVisibility(custom?View.VISIBLE:View.GONE);
        customLength.setEnabled(fixed&&custom);customLabel.setAlpha(fixed?1f:0.45f);
        margin.setEnabled(!fixed);
        paperLabel.setText(!fixed?"Trim blank rows below content and add the tear-off margin. Paper size is ignored.":paperSize.getSelectedItemPosition()==0?"Use the dimensions of each PDF page received from Android. Android may have already resized the original file.":"Scale the received page to fit the chosen roll size. Android's preview may still show its original layout.");
    }
    private TextView label(String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setPadding(0,12,0,4);root.addView(t);return t;}
    private Button button(String s){Button b=new Button(this);b.setText(s);root.addView(b);return b;}
    private Spinner spinner(String name,String[] items){label(name,17);Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,items);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);root.addView(s);return s;}
    private SeekBar slider(String name,int min,int max,String suffix){TextView t=label(name,17);SeekBar s=new SeekBar(this);s.setMax(max-min);root.addView(s);s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int n,boolean user){t.setText(name+": "+(n+min)+suffix);}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});t.setText(name+": "+min+suffix);return s;}
}
