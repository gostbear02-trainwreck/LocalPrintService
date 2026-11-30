package org.localprint.android;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.print.PrintJobInfo;
import android.printservice.PrintService;
import android.view.View;
import android.widget.*;

public final class PrintOptionsActivity extends Activity {
    private Ui.Segments density,mode,alignment,length;
    private Ui.Choice paperSize,loadedWidth,pagePause;
    private static final int[] WIDTHS={2160,2100,1016,762,570,0};
    private EditText customLength,customWidth;
    private TextView sizeLabel,customLabel,marginLabel,customWidthLabel;
    private SeekBar brightness,contrast,threshold,margin;
    private CheckBox remember;
    private LinearLayout root;
    private TextView paperLabel;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        PrintJobInfo job=getIntent().getParcelableExtra(PrintService.EXTRA_PRINT_JOB_INFO);
        boolean defaults=job==null;
        LinearLayout screen=Ui.screen(this);root=screen;
        Ui.title(screen,defaults?"Default print options":"Advanced print options");
        if(job!=null&&job.getAttributes()!=null&&job.getAttributes().getMediaSize()!=null){
            android.print.PrintAttributes.MediaSize m=job.getAttributes().getMediaSize();
            label("Android layout: "+m.getLabel(getPackageManager()),14);
        }else label("Paper settings apply to the printed roll.",14);
        root=Ui.card(screen,"Image settings");
        density=segments("Print darkness","Light","Medium","Dark");
        mode=segments("Image processing","Document","Photo");
        label("Document: sharp black and white. Photo: simulated gray shades.",14);
        brightness=slider("Brightness",-100,100,"");
        contrast=slider("Contrast",-100,100,"");
        threshold=slider("Black threshold",1,254,"");
        root=Ui.card(screen,"Paper settings");
        label("Loaded paper width",16);
        loadedWidth=new Ui.Choice(this,"US Letter / full width — 8.5 in","A4 — 210 mm","4 inches — 101.6 mm","3 inches — 76.2 mm","57 mm","Custom width");
        Ui.add(root,loadedWidth,6);
        customWidthLabel=label("Custom paper width (57–216 mm)",16);
        customWidth=new EditText(this);customWidth.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);customWidth.setHint("Width in mm");Ui.input(customWidth);Ui.add(root,customWidth,6);
        label("Center the paper between the guides. Wider pages shrink proportionally to fit; a safety margin keeps printing inside the paper.",14);
        alignment=segments("Alignment","Left","Center","Right");
        length=segments("Paper length","Fixed size","Fit to content");
        sizeLabel=label("Paper size",16);
        paperSize=new Ui.Choice(this,"Automatic (received document)","US Letter — 8.5 × 11 in","US Legal — 8.5 × 14 in","A4 — 210 × 297 mm","Custom length");
        Ui.add(root,paperSize,6);
        customLabel=label("Custom roll length (50–500 mm)",16);
        customLength=new EditText(this);customLength.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);customLength.setHint("Length in mm");Ui.input(customLength);Ui.add(root,customLength,6);
        margin=slider("Tear-off margin",0,30," mm");
        paperLabel=label("Fixed mode uses the selected page length with no added feed.",15);
        root=Ui.card(screen,"Page separation");
        label("Pause between pages",16);
        pagePause=new Ui.Choice(this,"No additional pause","5 seconds","10 seconds","15 seconds","20 seconds","30 seconds","Wait for confirmation");
        Ui.add(root,pagePause,6);
        label("Allows time to tear off each page before printing the next. Also applies between copies. Manual confirmation uses a notification.",14);
        Ui.button(root,"Enable print notifications",false).setOnClickListener(v->PrintNotifications.request(this));
        root=screen;
        remember=new CheckBox(this);remember.setText("Remember these settings for future prints");remember.setTextColor(Ui.TEXT);remember.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));remember.setChecked(defaults);remember.setVisibility(defaults?View.GONE:View.VISIBLE);Ui.add(root,remember,8);
        Button save=Ui.button(root,defaults?"Save defaults":"Apply to this print",true);
        save.setOnClickListener(v->{
            if(PrintOptions.PAGE_PAUSES[pagePause.getSelectedItemPosition()]==-1&&!PrintNotifications.canConfirm(this)){
                Toast.makeText(this,"Allow page confirmation notifications before saving this mode.",Toast.LENGTH_LONG).show();PrintNotifications.request(this);return;
            }
            int rollWidth=WIDTHS[loadedWidth.getSelectedItemPosition()];
            if(rollWidth==0){
                try{
                    double mm=Double.parseDouble(customWidth.getText().toString().trim().replace(',','.'));
                    if(!Double.isFinite(mm)||mm<57||mm>216)throw new NumberFormatException();
                    rollWidth=(int)Math.round(mm*10);
                }catch(NumberFormatException e){customWidth.setError("Enter 57–216 mm");return;}
            }
            int custom=0;
            String value=customLength.getText().toString().trim();
            boolean requireCustom=length.getSelectedItemPosition()==0&&paperSize.getSelectedItemPosition()==4;
            if(!value.isEmpty()){try{custom=Integer.parseInt(value);}catch(NumberFormatException e){if(requireCustom){customLength.setError("Enter 50–500 mm");return;}}}
            if(requireCustom&&(custom<50||custom>500)){customLength.setError("Enter 50–500 mm");return;}
            if(custom<50||custom>500)custom=0;
            PrintOptions o=PrintOptions.from(new int[]{(density.getSelectedItemPosition()+1)*5,brightness.getProgress()-100,contrast.getProgress()-100,threshold.getProgress()+1,mode.getSelectedItemPosition(),alignment.getSelectedItemPosition(),length.getSelectedItemPosition(),margin.getProgress(),paperSize.getSelectedItemPosition(),custom,rollWidth,PrintOptions.PAGE_PAUSES[pagePause.getSelectedItemPosition()]});
            if(defaults||remember.isChecked())o.save(this);
            if(job!=null){PrintJobInfo.Builder b=new PrintJobInfo.Builder(job);o.apply(b);setResult(RESULT_OK,new Intent().putExtra(PrintService.EXTRA_PRINT_JOB_INFO,b.build()));}
            finish();
        });
        Ui.button(root,"Reset to defaults",false).setOnClickListener(v->fill(PrintOptions.from(PrintOptions.DEFAULTS)));
        Ui.button(root,"Cancel",false).setOnClickListener(v->finish());
        fill(PrintOptions.read(this,job));
        length.onChange(this::refreshPaper);paperSize.onChange(this::refreshPaper);loadedWidth.onChange(this::refreshPaper);
        refreshPaper();
    }
    private void fill(PrintOptions o){density.setSelection(o.density()/5-1);mode.setSelection(o.photo());brightness.setProgress(o.brightness()+100);contrast.setProgress(o.contrast()+100);threshold.setProgress(o.threshold()-1);alignment.setSelection(o.alignment());length.setSelection(o.continuous());margin.setProgress(o.margin());paperSize.setSelection(o.paperSize());customLength.setText(o.customLength()>0?String.valueOf(o.customLength()):"");
        int selected=WIDTHS.length-1;
        for(int i=0;i<WIDTHS.length-1;i++)if(WIDTHS[i]==o.loadedWidthTenths()){selected=i;break;}
        loadedWidth.setSelection(selected);customWidth.setText(java.math.BigDecimal.valueOf(o.loadedWidthTenths(),1).stripTrailingZeros().toPlainString());
        int pauseIndex=2;
        for(int i=0;i<PrintOptions.PAGE_PAUSES.length;i++)if(PrintOptions.PAGE_PAUSES[i]==o.pagePauseSeconds()){pauseIndex=i;break;}
        pagePause.setSelection(pauseIndex);
        refreshPaper();}
    private void refreshPaper(){
        boolean fixed=length.getSelectedItemPosition()==0;
        boolean widthCustom=loadedWidth.getSelectedItemPosition()==WIDTHS.length-1;
        customWidthLabel.setVisibility(widthCustom?View.VISIBLE:View.GONE);customWidth.setVisibility(widthCustom?View.VISIBLE:View.GONE);
        paperSize.setEnabled(fixed);sizeLabel.setAlpha(fixed?1f:0.45f);paperSize.setAlpha(fixed?1f:0.45f);
        boolean custom=paperSize.getSelectedItemPosition()==4;
        customLabel.setVisibility(custom?View.VISIBLE:View.GONE);customLength.setVisibility(custom?View.VISIBLE:View.GONE);
        customLength.setEnabled(fixed&&custom);customLabel.setAlpha(fixed?1f:0.45f);
        margin.setEnabled(!fixed);margin.setAlpha(fixed?0.35f:1f);if(marginLabel!=null)marginLabel.setAlpha(fixed?0.45f:1f);
        paperLabel.setText(!fixed?"Trim blank rows below content and add the tear-off margin. Paper size is ignored.":paperSize.getSelectedItemPosition()==0?"Use the dimensions of each PDF page received from Android. Android may have already resized the original file.":"Scale the page proportionally to fit the loaded width. Custom length remains fixed. Android’s preview may still show its original layout.");
    }
    private TextView label(String s,int size){return Ui.label(root,s,size);}
    private Ui.Segments segments(String name,String... items){label(name,16);Ui.Segments s=new Ui.Segments(this,items);Ui.add(root,s,6);return s;}
    private SeekBar slider(String name,int min,int max,String suffix){
        LinearLayout row=new LinearLayout(this);row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView t=Ui.text(this,name,16,Ui.TEXT,false),value=Ui.text(this,""+min+suffix,15,Ui.MUTED,true);
        row.addView(t,new LinearLayout.LayoutParams(0,-2,1));row.addView(value,new LinearLayout.LayoutParams(-2,-2));Ui.add(root,row,12);
        if(name.equals("Tear-off margin"))marginLabel=t;
        SeekBar s=new SeekBar(this);s.setMax(max-min);Ui.slider(s);s.setContentDescription(name);Ui.add(root,s,0);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int n,boolean user){value.setText(""+(n+min)+suffix);}
            public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}
        });return s;
    }
}
