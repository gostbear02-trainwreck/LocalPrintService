package org.localprint.android;

import android.content.SharedPreferences;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PrintAttributes;
import android.print.PrintJobId;
import android.print.PrinterCapabilitiesInfo;
import android.print.PrinterId;
import android.print.PrinterInfo;
import android.printservice.PrintJob;
import android.printservice.PrintService;
import android.printservice.PrinterDiscoverySession;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class LocalPrintService extends PrintService {
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Map<PrintJobId,AtomicBoolean> pending=new HashMap<>();
    @Override protected PrinterDiscoverySession onCreatePrinterDiscoverySession(){return new SavedPrinterSession();}
    private final class SavedPrinterSession extends PrinterDiscoverySession {
        private PrinterId published;
        private boolean discovering;
        private final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{if(discovering)publish();};
        private void publish(){
            String address=Prefs.of(LocalPrintService.this).getString("address",null);
            PrinterId id=address==null||!Prefs.permitted(LocalPrintService.this)?null:generatePrinterId(address);
            if(published!=null&&!published.equals(id)){removePrinters(Collections.singletonList(published));published=null;}
            if(id==null)return;
            PrinterCapabilitiesInfo.Builder caps=new PrinterCapabilitiesInfo.Builder(id)
                .addMediaSize(PrintAttributes.MediaSize.NA_LETTER,true)
                .addMediaSize(PrintAttributes.MediaSize.ISO_A4,false)
                .addMediaSize(PrintAttributes.MediaSize.NA_LEGAL,false)
                .addResolution(new PrintAttributes.Resolution("thermal203","203 dpi",203,203),true)
                .setMinMargins(new PrintAttributes.Margins(0,0,0,0))
                .setColorModes(PrintAttributes.COLOR_MODE_MONOCHROME,PrintAttributes.COLOR_MODE_MONOCHROME)
                .setDuplexModes(PrintAttributes.DUPLEX_MODE_NONE,PrintAttributes.DUPLEX_MODE_NONE);
            int custom=Prefs.of(LocalPrintService.this).getInt("customLength",0);
            if(custom>=50&&custom<=500)caps.addMediaSize(new PrintAttributes.MediaSize("custom-roll","Custom roll "+custom+" mm",8500,(int)Math.round(custom/25.4*1000)),false);
            PrinterInfo info=new PrinterInfo.Builder(id,"Local PD-A4",PrinterInfo.STATUS_IDLE)
                .setDescription("Saved Bluetooth printer • connects when printing")
                .setCapabilities(caps.build()).build();
            addPrinters(Collections.singletonList(info));published=id;
        }
        @Override public void onStartPrinterDiscovery(List<PrinterId> priorities){discovering=true;Prefs.of(LocalPrintService.this).registerOnSharedPreferenceChangeListener(listener);publish();}
        @Override public void onStopPrinterDiscovery(){discovering=false;Prefs.of(LocalPrintService.this).unregisterOnSharedPreferenceChangeListener(listener);}
        @Override public void onValidatePrinters(List<PrinterId> ids){publish();}
        @Override public void onStartPrinterStateTracking(PrinterId id){publish();}
        @Override public void onStopPrinterStateTracking(PrinterId id){}
        @Override public void onDestroy(){onStopPrinterDiscovery();}
    }
    @Override protected void onPrintJobQueued(PrintJob job){
        PrintJobId id=job.getId();
        if(pending.containsKey(id))return;
        String address=Prefs.of(this).getString("address",null);
        if(address==null||!Prefs.permitted(this)||!generatePrinterId(address).equals(job.getInfo().getPrinterId())){job.fail("Configure the PD-A4 printer and grant Nearby devices access first");return;}
        PrintAttributes attrs=job.getInfo().getAttributes();
        PrintAttributes.MediaSize media=attrs==null?null:attrs.getMediaSize();
        if(media==null){job.fail("Missing paper size");return;}
        int width=media.getWidthMils(),height=media.getHeightMils(),copies=Math.max(1,job.getInfo().getCopies());
        PrintOptions options=PrintOptions.read(this,job.getInfo());
        int packetSize=Prefs.packetSize(this),packetDelay=Prefs.packetDelay(this);
        if(copies>20){job.fail("Experimental service supports up to 20 copies");return;}
        AtomicBoolean cancel=new AtomicBoolean(false);
        if(!job.start())return;
        ParcelFileDescriptor fd=job.getDocument().getData();
        if(fd==null){job.fail("Could not read print document");return;}
        pending.put(id,cancel);
        worker.execute(()->{
            String failure=null;boolean sent=false;
            try(PdA4Transport transport=new PdA4Transport(this,cancel)){
                if(cancel.get())throw new IOException("Cancelled");
                PdfRenderer renderer;
                try{renderer=new PdfRenderer(fd);}catch(Exception e){try{fd.close();}catch(Exception ignored){}throw e;}
                try(renderer){
                    int pages=renderer.getPageCount();
                    if(pages==0)throw new IOException("Empty PDF");
                    if(cancel.get())throw new IOException("Cancelled");
                    transport.connect(address,packetSize);
                    for(int copy=0;copy<copies;copy++){
                        for(int p=0;p<pages;p++){
                            if(cancel.get())throw new IOException("Cancelled");
                            byte[] raster;
                            try(PdfRenderer.Page page=renderer.openPage(p)){raster=PdA4Raster.page(page,width,height,options);}
                            final int done=copy*pages+p,total=pages*copies;
                            transport.print(raster,options.density(),packetSize,packetDelay,percent->main.post(()->{
                                if(!cancel.get()&&job.isStarted())job.setProgress(Math.min(0.99f,(done+percent/100f)/total));
                            }));
                        }
                    }
                    sent=true;
                }
            }catch(Exception e){failure=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
            finally{try{fd.close();}catch(Exception ignored){}}
            final String error=failure;final boolean success=sent;
            main.post(()->{pending.remove(id);if(cancel.get()){if(!job.isCancelled())job.cancel();}else if(success){if(job.isStarted()){job.setProgress(1f);job.complete();}}else if(job.isStarted()){job.fail("Print not confirmed: "+error+". Check printer; power-cycle before retrying.");}});
        });
    }
    @Override protected void onRequestCancelPrintJob(PrintJob job){AtomicBoolean c=pending.get(job.getId());if(c!=null)c.set(true);else job.cancel();}
    @Override protected void onDisconnected(){for(AtomicBoolean c:pending.values())c.set(true);super.onDisconnected();}
    @Override public void onDestroy(){for(AtomicBoolean c:pending.values())c.set(true);worker.shutdown();super.onDestroy();}
}
