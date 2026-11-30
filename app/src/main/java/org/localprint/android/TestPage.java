package org.localprint.android;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.print.pdf.PrintedPdfDocument;

/** A one-page, locally generated test using the ordinary Android print spooler. */
final class TestPage extends PrintDocumentAdapter {
    static final PrintAttributes.MediaSize MEDIA=new PrintAttributes.MediaSize(
        "pd-a4-short-test","Short test (8.5 × 2 in)",8500,2000);
    private final Activity activity;
    private PrintAttributes attributes;
    private TestPage(Activity activity){this.activity=activity;}

    static void open(Activity activity){
        PrintManager manager=activity.getSystemService(PrintManager.class);
        if(manager==null)throw new IllegalStateException("Android printing is unavailable");
        PrintAttributes requested=new PrintAttributes.Builder()
            .setMediaSize(MEDIA)
            .setResolution(new PrintAttributes.Resolution("thermal203","203 dpi",203,203))
            .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME)
            .setMinMargins(new PrintAttributes.Margins(0,0,0,0)).build();
        manager.print("Local PD-A4 test page",new TestPage(activity),requested);
    }

    @Override public void onLayout(PrintAttributes oldAttributes,PrintAttributes newAttributes,
        CancellationSignal cancellation,LayoutResultCallback callback,Bundle extras){
        if(cancellation.isCanceled()){callback.onLayoutCancelled();return;}
        attributes=newAttributes;
        callback.onLayoutFinished(new PrintDocumentInfo.Builder("PD-A4 test page.pdf")
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(1).build(),
            !newAttributes.equals(oldAttributes));
    }

    @Override public void onWrite(PageRange[] pages,ParcelFileDescriptor destination,
        CancellationSignal cancellation,WriteResultCallback callback){
        boolean wanted=false;
        if(pages!=null)for(PageRange range:pages)if(range.getStart()==0){wanted=true;break;}
        PrintedPdfDocument pdf=null;
        try(ParcelFileDescriptor.AutoCloseOutputStream out=new ParcelFileDescriptor.AutoCloseOutputStream(destination)){
            if(cancellation.isCanceled()){callback.onWriteCancelled();return;}
            if(!wanted){callback.onWriteFinished(new PageRange[0]);return;}
            if(attributes==null)throw new IllegalStateException("Missing print layout");
            pdf=new PrintedPdfDocument(activity,attributes);
            PdfDocument.Page page=pdf.startPage(0);
            try{draw(page.getCanvas(),pdf.getPageContentRect());}
            finally{pdf.finishPage(page);}
            if(cancellation.isCanceled()){callback.onWriteCancelled();return;}
            pdf.writeTo(out);out.flush();
            if(cancellation.isCanceled()){callback.onWriteCancelled();return;}
        }catch(Exception e){
            if(cancellation.isCanceled())callback.onWriteCancelled();
            else callback.onWriteFailed("Could not create test page: "+e.getMessage());
            return;
        }finally{if(pdf!=null)pdf.close();}
        callback.onWriteFinished(new PageRange[]{new PageRange(0,0)});
    }

    private static void draw(Canvas canvas,Rect area){
        // Keep the design at the top even if Android substitutes Letter/A4.
        // The 25 mm outline is useful for checking vertical stretching.
        float width=520,height=116;
        float scale=Math.min(1f,Math.min(area.width()/width,area.height()/height));
        if(scale<=0)return;
        canvas.save();
        canvas.translate(area.left+(area.width()-width*scale)/2f,area.top+Math.min(6,Math.max(0,(area.height()-height*scale)/2f)));
        canvas.scale(scale,scale);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.BLACK);p.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));p.setTextSize(17);
        canvas.drawText("LOCAL PD-A4  |  PRINT TEST",8,19,p);
        p.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));p.setTextSize(11);
        canvas.drawText("Fine lines / text / darkness / scale",8,36,p);
        p.setTextSize(9);canvas.drawText("0123456789   ABCDEFGHIJKLMNOPQRSTUVWXYZ",8,52,p);
        p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(0.8f);
        for(int y=0;y<3;y++)canvas.drawLine(8,61+y*4,305,61+y*4,p);
        p.setStyle(Paint.Style.FILL);
        for(int j=0;j<6;j++){int gray=255-j*51;p.setColor(Color.rgb(gray,gray,gray));canvas.drawRect(8+j*28,79,32+j*28,94,p);}
        p.setColor(Color.BLACK);p.setTextSize(9);canvas.drawText("Light to dark",8,107,p);
        float square=25f*72f/25.4f;
        p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(0.8f);
        canvas.drawRect(385,25,385+square,25+square,p);
        p.setStyle(Paint.Style.FILL);canvas.drawText("25 mm square",385,110,p);
        canvas.restore();
    }
}
