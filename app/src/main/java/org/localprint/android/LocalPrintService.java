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
import java.io.File;
import java.io.FileOutputStream;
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
        private PrinterInfo published;
        private boolean destroyed;
        private boolean listening;
        private final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{
            // Ignore unrelated defaults, diagnostics and connection settings.
            if("address".equals(k)||"name".equals(k)||"customLength".equals(k)){
                main.post(()->{if(!destroyed)publish("configuration changed");});
            }
        };
        private void note(String s){DiscoveryLog.add(LocalPrintService.this,s);}
        private void listen(){
            if(!listening){Prefs.of(LocalPrintService.this).registerOnSharedPreferenceChangeListener(listener);listening=true;}
        }
        private void publish(String reason){
            if(destroyed)return;
            try{
                String address=Prefs.of(LocalPrintService.this).getString("address",null);
                if(address==null||address.isEmpty()){
                    if(published!=null){removePrinters(Collections.singletonList(published.getId()));published=null;}
                    note(reason+": no saved printer; open plugin settings and add one");return;
                }
                // The print framework requires a stable printer identity and
                // capabilities throughout a discovery session. BLE permission and
                // connection checks belong to the actual connection/print stage.
                PrinterId id=generatePrinterId(address);
                PrinterCapabilitiesInfo.Builder caps=new PrinterCapabilitiesInfo.Builder(id)
                    .addMediaSize(PrintAttributes.MediaSize.NA_LETTER,true)
                    .addMediaSize(PrintAttributes.MediaSize.ISO_A4,false)
                    .addMediaSize(PrintAttributes.MediaSize.NA_LEGAL,false)
                    .addMediaSize(TestPage.MEDIA,false)
                    .addResolution(new PrintAttributes.Resolution("thermal203","203 dpi",203,203),true)
                    .setMinMargins(new PrintAttributes.Margins(0,0,0,0))
                    .setColorModes(PrintAttributes.COLOR_MODE_MONOCHROME,PrintAttributes.COLOR_MODE_MONOCHROME)
                    .setDuplexModes(PrintAttributes.DUPLEX_MODE_NONE,PrintAttributes.DUPLEX_MODE_NONE);
                int custom=Prefs.of(LocalPrintService.this).getInt("customLength",0);
                if(custom>=50&&custom<=500)caps.addMediaSize(new PrintAttributes.MediaSize("custom-roll","Custom roll "+custom+" mm",8500,(int)Math.round(custom/25.4*1000)),false);
                PrinterInfo info=new PrinterInfo.Builder(id,"Local PD-A4",PrinterInfo.STATUS_IDLE)
                    .setDescription("Saved Bluetooth printer • connects when printing")
                    .setCapabilities(caps.build()).build();
                if(published!=null&&!published.getId().equals(id)){
                    removePrinters(Collections.singletonList(published.getId()));published=null;
                }
                if(!info.equals(published)){
                    addPrinters(Collections.singletonList(info));published=info;
                    note(reason+": registered PD-A4 with page sizes and 203 dpi");
                }else note(reason+": keeping existing PD-A4 registration");
                if(!Prefs.permitted(LocalPrintService.this))note("Nearby devices permission missing; connection will require permission");
            }catch(RuntimeException e){
                note(reason+": discovery error "+e.getClass().getSimpleName()+": "+e.getMessage());
                android.util.Log.e("LocalPrintDiscovery","Printer registration failed",e);
            }
        }
        @Override public void onStartPrinterDiscovery(List<PrinterId> priorities){listen();publish("start discovery");}
        @Override public void onStopPrinterDiscovery(){note("stop discovery; retaining printer");}
        @Override public void onValidatePrinters(List<PrinterId> ids){listen();publish("validate printer");}
        @Override public void onStartPrinterStateTracking(PrinterId id){listen();publish("start tracking");}
        @Override public void onStopPrinterStateTracking(PrinterId id){note("stop tracking");}
        @Override public void onDestroy(){
            destroyed=true;
            if(listening)Prefs.of(LocalPrintService.this).unregisterOnSharedPreferenceChangeListener(listener);
            listening=false;note("discovery session closed");
        }
    }
    @Override protected void onPrintJobQueued(PrintJob job){
        DiscoveryLog.add(this,"Print job queued");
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
            String failure=null;boolean sent=false,transmissionStarted=false;
            File temporary=null;
            String stage="Receiving PDF";
            try{
                // PrintDocument.getData() may return a pipe, not a seekable
                // file. PdfRenderer requires random access. Spool locally
                // using a bounded buffer; never store documents externally.
                try(ParcelFileDescriptor.AutoCloseInputStream input=new ParcelFileDescriptor.AutoCloseInputStream(fd)){
                    if(cancel.get())throw new IOException("Cancelled");
                    temporary=File.createTempFile("print-job-", ".pdf", getCacheDir());
                    try(FileOutputStream out=new FileOutputStream(temporary)){
                        byte[] buffer=new byte[65536];
                        int n;
                        while((n=input.read(buffer))!=-1){
                            if(cancel.get())throw new IOException("Cancelled");
                            out.write(buffer,0,n);
                        }
                    }
                }
                DiscoveryLog.add(this,"PDF received: "+temporary.length()+" bytes");
                if(cancel.get())throw new IOException("Cancelled");
                stage="Opening PDF";
                ParcelFileDescriptor seekable=ParcelFileDescriptor.open(temporary,ParcelFileDescriptor.MODE_READ_ONLY);
                // On Android/Linux, an open file descriptor remains readable
                // after unlink. Remove the pathname as soon as possible.
                if(temporary.delete())temporary=null;
                PdfRenderer renderer;
                try{renderer=new PdfRenderer(seekable);}catch(Exception e){try{seekable.close();}catch(Exception ignored){}throw e;}
                try(renderer){
                    int pages=renderer.getPageCount();
                    if(pages==0)throw new IOException("Empty PDF");
                    if(options.pagePauseSeconds()==-1&&(pages>1||copies>1)&&!PrintNotifications.canConfirm(this))throw new IOException("Enable page confirmation notifications in plugin settings, then retry");
                    DiscoveryLog.add(this,"PDF opened: "+pages+" page(s)");
                    if(cancel.get())throw new IOException("Cancelled");
                    stage="Connecting to printer";
                    DiscoveryLog.add(this,"Connecting via Bluetooth");
                    PdA4Transport transport=connectForPrint(address,packetSize,cancel);
                    try{
                    DiscoveryLog.add(this,"Printer verified; MTU "+transport.mtu()+"; packet "+packetSize+" bytes / "+packetDelay+" ms");
                    DiscoveryLog.add(this,"Loaded paper width: "+(options.loadedWidthTenths()/10.0)+" mm; "+(options.continuous()==1?"fit to content":"fixed / automatic length"));
                    for(int copy=0;copy<copies;copy++){
                        for(int p=0;p<pages;p++){
                            if(cancel.get())throw new IOException("Cancelled");
                            stage="Rendering page "+(p+1);
                            byte[] raster;
                            try(PdfRenderer.Page page=renderer.openPage(p)){
                                DiscoveryLog.add(this,"PDF page "+(p+1)+": "+page.getWidth()+" × "+page.getHeight()+" pt; Android media "+width+" × "+height+" mils");
                                raster=PdA4Raster.page(page,width,height,options);
                            }
                            int rasterRows=(raster[6]&255)|((raster[7]&255)<<8);
                            DiscoveryLog.add(this,"Page "+(p+1)+" rendered: "+raster.length+" raster bytes; length "+(rasterRows/8.0)+" mm");
                            final int done=copy*pages+p,total=pages*copies;
                            stage="Transmitting page "+(p+1);
                            transmissionStarted=true;
                            DiscoveryLog.add(this,stage);
                            transport.print(raster,options.density(),packetSize,packetDelay,percent->main.post(()->{
                                if(!cancel.get()&&job.isStarted())job.setProgress(Math.min(0.99f,(done+percent/100f)/total));
                            }));
                            DiscoveryLog.add(this,"Page "+(p+1)+" transmission finished");
                            if(done+1<total&&options.pagePauseSeconds()==-1){
                                stage="Waiting for page confirmation";
                                // Close the connection during an open-ended wait. Reconnect
                                // and recheck readiness only after explicit confirmation.
                                transport.close();
                                PrintNotifications.awaitContinue(this,cancel,done+1,total);
                                stage="Reconnecting for next page";
                                transport=connectForPrint(address,packetSize,cancel);
                            }else if(done+1<total&&options.pagePauseSeconds()>0){
                                stage="Waiting between pages";
                                DiscoveryLog.add(this,"Inter-page pause: "+options.pagePauseSeconds()+" seconds before sheet "+(done+2)+" of "+total);
                                transport.pauseBetweenPages(options.pagePauseSeconds());
                                DiscoveryLog.add(this,"Inter-page pause finished");
                            }
                        }
                    }
                    }finally{transport.close();}
                    sent=true;
                    DiscoveryLog.add(this,"All print data transmitted");
                }
            }catch(Exception e){
                failure=stage+": "+(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());
                DiscoveryLog.add(this,"Print failed: "+failure);
            }finally{
                if(temporary!=null&&!temporary.delete())DiscoveryLog.add(this,"Temporary cache cleanup deferred");
            }
            final String error=failure;final boolean success=sent,possiblyPartial=transmissionStarted;
            main.post(()->{pending.remove(id);if(cancel.get()){if(!job.isCancelled())job.cancel();}else if(success){if(job.isStarted()){job.setProgress(1f);job.complete();}}else if(job.isStarted()){job.fail(error+(possiblyPartial?". Check for partial output; power-cycle before retrying.":"."));}});
        });
    }
    private PdA4Transport connectForPrint(String address,int packetSize,AtomicBoolean cancel)throws Exception{
        PdA4Transport transport=PdA4Transport.open(this,cancel,address,packetSize);
        try{
            if(Prefs.batteryWarnings(this)){
                try{
                    PdA4Transport.BatteryReading reading=transport.checkBatteryForPrint();
                    if(reading.percent()>=0&&reading.percent()<=Prefs.batteryThreshold(this)){
                        String warning=reading.verified()?"Printer battery low: "+reading.percent()+"%. Printing will continue.":"Possible low printer battery: "+reading.percent()+"% (experimental).";
                        DiscoveryLog.add(this,"Battery warning: "+warning);
                        main.post(()->{if(!cancel.get()&&!PrintNotifications.battery(this,warning))android.widget.Toast.makeText(getApplicationContext(),warning,android.widget.Toast.LENGTH_LONG).show();});
                    }else if(reading.percent()>=0)DiscoveryLog.add(this,"Battery above warning threshold");
                }catch(Exception e){
                    if(cancel.get())throw e;
                    DiscoveryLog.add(this,"Pre-print battery check failed: "+e.getMessage()+"; reconnecting without battery query");
                    transport.close();
                    transport=PdA4Transport.open(this,cancel,address,packetSize);
                }
            }else DiscoveryLog.add(this,"Pre-print battery monitoring disabled");
            int status;
            try{
                status=transport.checkStatusForPrint();
            }catch(Exception e){
                if(cancel.get())throw e;
                DiscoveryLog.add(this,"Pre-print status query failed: "+e.getMessage()+"; reconnecting without query");
                transport.close();
                transport=PdA4Transport.open(this,cancel,address,packetSize);
                status=-1;
            }
            // A confirmed hardware fault is different from a user-configured
            // low charge percentage warning. Stop before sending raster data.
            if(status>=0&&(status&31)!=0){
                String reason=PdA4Transport.statusDescription(status);
                DiscoveryLog.add(this,"Print prevented before transmission: "+reason);
                throw new IOException(reason+". Correct the printer condition and retry");
            }
            if(status<0||(status&~31)!=0)DiscoveryLog.add(this,"Printer readiness not fully known; continuing without a confirmed fault");
            return transport;
        }catch(Exception e){transport.close();throw e;}
    }
    @Override protected void onRequestCancelPrintJob(PrintJob job){AtomicBoolean c=pending.get(job.getId());if(c!=null)c.set(true);else job.cancel();}
    @Override protected void onDisconnected(){DiscoveryLog.add(this,"Print service disconnected");for(AtomicBoolean c:pending.values())c.set(true);super.onDisconnected();}
    @Override public void onDestroy(){for(AtomicBoolean c:pending.values())c.set(true);worker.shutdown();super.onDestroy();}
}
