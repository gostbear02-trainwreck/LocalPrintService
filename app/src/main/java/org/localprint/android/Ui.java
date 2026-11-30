package org.localprint.android;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.*;

/** Shared native Android styling; no external UI dependencies. */
final class Ui {
    static final int BG=0xfff3f5f8, WHITE=Color.WHITE, TEXT=0xff172332, MUTED=0xff536173,
        ACCENT=0xff24528b, BORDER=0xffd5dde7, TRACK=0xffe6ebf2, SELECTED=0xffdce9fa;
    static int dp(Context c,float n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    static GradientDrawable shape(Context c,int fill,int stroke,float radius){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(c,radius));
        if(stroke!=0)d.setStroke(dp(c,1),stroke);return d;
    }
    static RippleDrawable ripple(Context c,int fill,int stroke,float radius){
        return new RippleDrawable(ColorStateList.valueOf(0x2242526a),shape(c,fill,stroke,radius),shape(c,WHITE,0,radius));
    }
    static LinearLayout column(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
    static LinearLayout screen(Activity a){
        a.getWindow().setDecorFitsSystemWindows(false);
        ScrollView scroll=new ScrollView(a);scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        LinearLayout root=column(a);int p=dp(a,16);root.setPadding(p,p,p,p);
        scroll.addView(root,new ScrollView.LayoutParams(-1,-2));a.setContentView(scroll);
        scroll.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            android.graphics.Insets ime=insets.getInsets(WindowInsets.Type.ime());
            v.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,ime.bottom));
            return insets;
        });
        WindowInsetsController controller=a.getWindow().getInsetsController();
        if(controller!=null)controller.setSystemBarsAppearance(WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        a.getWindow().setStatusBarColor(BG);a.getWindow().setNavigationBarColor(BG);scroll.requestApplyInsets();return root;
    }
    static void add(LinearLayout parent,View child,int top){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(parent.getContext(),top);parent.addView(child,lp);
    }
    static TextView text(Context c,String value,int size,int color,boolean bold){
        TextView t=new TextView(c);t.setText(value);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;
    }
    static TextView title(LinearLayout parent,String value){
        TextView t=text(parent.getContext(),value,24,TEXT,true);add(parent,t,0);return t;
    }
    static TextView label(LinearLayout parent,String value,int size){
        TextView t=text(parent.getContext(),value,size,size<=14?MUTED:TEXT,size>=16);add(parent,t,10);return t;
    }
    static LinearLayout card(LinearLayout parent,String title){
        Context c=parent.getContext();LinearLayout l=column(c);int p=dp(c,14);
        l.setPadding(p,p,p,p);l.setBackground(shape(c,WHITE,BORDER,16));add(parent,l,12);
        if(!title.isEmpty()){TextView t=text(c,title,18,TEXT,true);add(l,t,0);}return l;
    }
    static Button button(Context c,String title,boolean primary){
        Button b=new Button(c);b.setText(title);b.setAllCaps(false);b.setTextSize(15);b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xff8793a2,primary?WHITE:ACCENT}));b.setMinHeight(dp(c,48));b.setMinimumHeight(dp(c,48));b.setPadding(dp(c,12),dp(c,8),dp(c,12),dp(c,8));
        b.setStateListAnimator(null);b.setBackground(ripple(c,primary?ACCENT:WHITE,primary?0:BORDER,12));return b;
    }
    static Button button(LinearLayout parent,String title,boolean primary){Button b=button(parent.getContext(),title,primary);add(parent,b,8);return b;}
    static void slider(SeekBar s){ColorStateList tint=new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xffa7b2c0,ACCENT});s.setProgressTintList(tint);s.setThumbTintList(tint);s.setProgressBackgroundTintList(ColorStateList.valueOf(TRACK));s.setMinHeight(dp(s.getContext(),40));}
    static void input(EditText e){Context c=e.getContext();e.setBackground(shape(c,WHITE,BORDER,12));e.setTextColor(TEXT);e.setPadding(dp(c,12),dp(c,10),dp(c,12),dp(c,10));e.setMinHeight(dp(c,48));}
    static final class Segments extends RadioGroup {
        private final RadioButton[] choices;
        private Runnable changed;
        Segments(Context c,String... labels){
            super(c);setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);setBackground(shape(c,TRACK,0,14));int p=dp(c,3);setPadding(p,p,p,p);
            choices=new RadioButton[labels.length];
            for(int i=0;i<labels.length;i++){
                RadioButton b=new RadioButton(c);choices[i]=b;b.setId(View.generateViewId());b.setText(labels[i]);b.setButtonDrawable((android.graphics.drawable.Drawable)null);b.setGravity(Gravity.CENTER);
                b.setTextSize(14);b.setMinWidth(0);b.setMinimumWidth(0);b.setMinHeight(dp(c,46));b.setMinimumHeight(dp(c,46));b.setPadding(dp(c,4),dp(c,6),dp(c,4),dp(c,6));b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
                StateListDrawable state=new StateListDrawable();state.addState(new int[]{android.R.attr.state_checked},ripple(c,WHITE,BORDER,11));state.addState(new int[]{},ripple(c,TRACK,0,11));b.setBackground(state);
                b.setTextColor(new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{ACCENT,MUTED}));
                RadioGroup.LayoutParams lp=new RadioGroup.LayoutParams(0,-2,1);lp.leftMargin=dp(c,1);lp.rightMargin=dp(c,1);addView(b,lp);
            }
            setOnCheckedChangeListener((g,id)->{if(changed!=null)changed.run();});setSelection(0);
        }
        int getSelectedItemPosition(){int id=getCheckedRadioButtonId();for(int i=0;i<choices.length;i++)if(choices[i].getId()==id)return i;return 0;}
        void setSelection(int i){check(choices[Math.max(0,Math.min(choices.length-1,i))].getId());}
        void onChange(Runnable r){changed=r;}
    }
    static final class Choice extends Button {
        private final String[] items;private int selected;private Runnable changed;
        Choice(Context c,String... options){
            super(c);items=options.clone();setAllCaps(false);setTextSize(15);setTextColor(TEXT);setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
            setPadding(dp(c,12),dp(c,10),dp(c,12),dp(c,10));setMinHeight(dp(c,48));setMinimumHeight(dp(c,48));setStateListAnimator(null);setBackground(ripple(c,WHITE,BORDER,12));setSelection(0);
            setOnClickListener(v->{
                ListPopupWindow popup=new ListPopupWindow(c);popup.setAnchorView(this);popup.setModal(true);popup.setWidth(getWidth());popup.setHeight(ListPopupWindow.WRAP_CONTENT);popup.setBackgroundDrawable(shape(c,WHITE,BORDER,12));
                ArrayAdapter<String> adapter=new ArrayAdapter<>(c,android.R.layout.simple_list_item_1,items);popup.setAdapter(adapter);
                popup.setOnItemClickListener((parent,row,pos,id)->{setSelection(pos);popup.dismiss();});popup.show();popup.setSelection(selected);
            });
        }
        int getSelectedItemPosition(){return selected;}
        void setSelection(int i){selected=Math.max(0,Math.min(items.length-1,i));setText(items[selected]+"  ▾");if(changed!=null)changed.run();}
        void onChange(Runnable r){changed=r;}
        @Override public void setEnabled(boolean enabled){super.setEnabled(enabled);setAlpha(enabled?1f:0.45f);}
    }
}
