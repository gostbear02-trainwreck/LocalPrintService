package org.localprint.android;

import android.bluetooth.*;
import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;

final class PdA4Transport implements AutoCloseable {
    private static UUID uuid(String n){return UUID.fromString("0000"+n+"-0000-1000-8000-00805f9b34fb");}
    private static final UUID SERVICE=uuid("ff00"), TX=uuid("ff02"), RX=uuid("ff01"), EXTRA_RX=uuid("ff03"), CCCD=uuid("2902");
    private final Context context;
    private final AtomicBoolean cancelled;
    private final LinkedBlockingQueue<Event> events=new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<byte[]> notifications=new LinkedBlockingQueue<>();
    private record DiagnosticReply(String channel,byte[] bytes){}
    private final LinkedBlockingQueue<DiagnosticReply> diagnosticReplies=new LinkedBlockingQueue<>(64);
    private volatile boolean recordingDiagnostics;
    private volatile BluetoothGatt gatt;
    private volatile boolean disconnected;
    private volatile int disconnectStatus=-1;
    private final java.util.concurrent.CountDownLatch disconnectedLatch=new java.util.concurrent.CountDownLatch(1);
    private static volatile long lastClosedAt;
    private static final AtomicBoolean BUSY=new AtomicBoolean();
    private boolean ownsConnection;
    private volatile int battery=-1;
    private int negotiatedMtu;
    private static final UUID BATTERY_SERVICE=uuid("180f"), BATTERY_LEVEL=uuid("2a19");
    private BluetoothGattCharacteristic tx;
    private record Event(String kind,int status,int value){}
    PdA4Transport(Context context, AtomicBoolean cancelled){this.context=context;this.cancelled=cancelled;}
    private final BluetoothGattCallback callback=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){
            if(state==BluetoothProfile.STATE_CONNECTED&&status==BluetoothGatt.GATT_SUCCESS)events.offer(new Event("connect",status,0));
            else if(state==BluetoothProfile.STATE_DISCONNECTED||status!=BluetoothGatt.GATT_SUCCESS){
                disconnectStatus=status;disconnected=true;disconnectedLatch.countDown();events.offer(new Event("disconnect",status,0));
                DiscoveryLog.add(context,"BLE disconnected; GATT status "+status+", state "+state);
            }
        }
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){events.offer(new Event("services",status,0));}
        @Override public void onMtuChanged(BluetoothGatt g,int mtu,int status){events.offer(new Event("mtu",status,mtu));}
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){if(CCCD.equals(d.getUuid()))events.offer(new Event("descriptor",status,0));}
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){if(TX.equals(c.getUuid()))events.offer(new Event("write",status,0));}
        private void batteryResult(BluetoothGattCharacteristic c,byte[] value,int status){if(BATTERY_LEVEL.equals(c.getUuid())){battery=value!=null&&value.length==1?value[0]&255:-1;events.offer(new Event("battery",status,0));}}
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value,int status){batteryResult(c,value,status);}
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,int status){batteryResult(c,c.getValue(),status);}
        private void receive(BluetoothGattCharacteristic c,byte[] value){
            if(value==null)return;
            UUID id=c.getUuid();
            if(RX.equals(id))notifications.offer(value.clone());
            if(recordingDiagnostics&&(RX.equals(id)||EXTRA_RX.equals(id))){
                DiagnosticReply reply=new DiagnosticReply(RX.equals(id)?"FF01":"FF03",value.clone());
                diagnosticReplies.offer(reply);
            }
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){receive(c,value);}
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){receive(c,c.getValue());}
    };
    private void check() throws IOException {
        if(cancelled.get()||Thread.currentThread().isInterrupted())throw new IOException("Cancelled");
        if(disconnected)throw new IOException("Printer disconnected (GATT "+disconnectStatus+")");
    }
    private Event await(String kind,long ms)throws Exception{
        long end=SystemClock.elapsedRealtime()+ms;
        while(SystemClock.elapsedRealtime()<end){check();Event e=events.poll(100,TimeUnit.MILLISECONDS);if(e==null)continue;if(e.kind().equals("disconnect"))throw new IOException("Printer disconnected (GATT "+e.status()+")");if(!e.kind().equals(kind))continue;if(e.status()!=BluetoothGatt.GATT_SUCCESS)throw new IOException(kind+" failed ("+e.status()+")");return e;}
        throw new IOException(kind+" timed out");
    }
    /** Retry only transient connection setup errors, before any raster is sent. */
    static PdA4Transport open(Context context,AtomicBoolean cancel,String address,int packetSize)throws Exception{
        for(int attempt=1;;attempt++){
            PdA4Transport transport=new PdA4Transport(context,cancel);
            try{
                DiscoveryLog.add(context,"BLE connection attempt "+attempt+" of 3");
                transport.connect(address,packetSize);
                return transport;
            }catch(Exception e){
                transport.close();
                String reason=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();
                boolean transientFailure=reason.startsWith("Printer disconnected")||reason.equals("connect timed out")
                    ||reason.equals("mtu timed out")||reason.startsWith("mtu failed")||reason.equals("Could not request Bluetooth MTU")
                    ||reason.equals("services timed out")||reason.startsWith("services failed")||reason.equals("Could not open BLE connection");
                DiscoveryLog.add(context,"BLE attempt "+attempt+" failed: "+reason);
                if(cancel.get()||Thread.currentThread().isInterrupted()||!transientFailure||attempt>=3)throw e;
                long end=SystemClock.elapsedRealtime()+1500L*attempt;
                while(SystemClock.elapsedRealtime()<end){
                    if(cancel.get()||Thread.currentThread().isInterrupted())throw new IOException("Cancelled");
                    Thread.sleep(50);
                }
            }
        }
    }
    private void connect(String address,int packetSize)throws Exception{
        if(!BUSY.compareAndSet(false,true))throw new IOException("Printer busy with another operation");
        ownsConnection=true;
        if(!Prefs.permitted(context))throw new IOException("Nearby devices permission is required");
        BluetoothManager m=context.getSystemService(BluetoothManager.class);
        BluetoothAdapter a=m==null?null:m.getAdapter();
        if(a==null||!a.isEnabled())throw new IOException("Turn Bluetooth on");
        check();
        long remaining=750-(SystemClock.elapsedRealtime()-lastClosedAt);
        if(remaining>0)delay((int)remaining);
        gatt=a.getRemoteDevice(address).connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE);
        if(gatt==null)throw new IOException("Could not open BLE connection");
        await("connect",15000);
        DiscoveryLog.add(context,"BLE connected; preparing MTU negotiation");
        delay(250);
        if(!gatt.requestMtu(247))throw new IOException("Could not request Bluetooth MTU");
        int mtu=await("mtu",10000).value();
        negotiatedMtu=mtu;
        DiscoveryLog.add(context,"BLE negotiated MTU "+mtu);
        if(mtu<packetSize+3)throw new IOException("Bluetooth MTU "+mtu+" is too small for "+packetSize+"-byte packets; adjust transmission settings");
        if(!gatt.discoverServices())throw new IOException("Could not discover services");
        await("services",10000);
        DiscoveryLog.add(context,"BLE services discovered");
        BluetoothGattService s=gatt.getService(SERVICE);
        if(s==null)throw new IOException("PD-A4 FF00 service unavailable");
        tx=s.getCharacteristic(TX);
        BluetoothGattCharacteristic rx=s.getCharacteristic(RX);
        if(tx==null||rx==null||(tx.getProperties()&BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)==0)
            throw new IOException("PD-A4 write/notify characteristics unavailable");
        BluetoothGattDescriptor d=rx.getDescriptor(CCCD);
        if(d==null||!gatt.setCharacteristicNotification(rx,true))throw new IOException("Could not enable printer notifications");
        if(Build.VERSION.SDK_INT>=33){
            if(gatt.writeDescriptor(d,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)!=BluetoothStatusCodes.SUCCESS)throw new IOException("Could not subscribe");
        }else{
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            if(!gatt.writeDescriptor(d))throw new IOException("Could not subscribe");
        }
        await("descriptor",5000);
        notifications.clear();
        write(new byte[]{0x10,(byte)0xff,0x20,(byte)0xf0});
        long end=SystemClock.elapsedRealtime()+5000;
        boolean verified=false;
        while(SystemClock.elapsedRealtime()<end){
            check();byte[] n=notifications.poll(100,TimeUnit.MILLISECONDS);
            if(n!=null&&new String(n,java.nio.charset.StandardCharsets.US_ASCII).replace("\u0000","").trim().equals("PD-A4")){verified=true;break;}
        }
        if(!verified)throw new IOException("Printer did not identify itself as PD-A4");
    }
    int mtu(){return negotiatedMtu;}
    // Standard Bluetooth Battery Service, if exposed by the device.
    int readBattery()throws Exception{
        BluetoothGattService s=gatt.getService(BATTERY_SERVICE);
        BluetoothGattCharacteristic c=s==null?null:s.getCharacteristic(BATTERY_LEVEL);
        if(c==null||(c.getProperties()&BluetoothGattCharacteristic.PROPERTY_READ)==0)return -1;
        battery=-1;
        if(!gatt.readCharacteristic(c))return -1;
        await("battery",5000);
        return battery>=0&&battery<=100?battery:-1;
    }
    /**
     * Read-only vendor queries from the Fichero reference. Deliberately
     * experimental until we have verified the PD-A4 response format.
     * Never interleave these commands with raster transmission.
     */
    record VendorReport(String raw,int percent,boolean corroborated,int status){}
    VendorReport probeVendorStatus()throws Exception{
        StringBuilder report=new StringBuilder();
        recordingDiagnostics=true;
        try{
            subscribeExtraDiagnostics();
            int direct=decodeBattery(probe("Battery",new byte[]{0x10,(byte)0xff,0x50,(byte)0xf1},report));
            int status=decodeStatus(probe("Status",new byte[]{0x10,(byte)0xff,0x40},report));
            DiscoveryLog.add(context,"Decoded status: "+statusDescription(status));
            int combined=decodeInfoBattery(probe("Device info",new byte[]{0x10,(byte)0xff,0x70},report));
            boolean corroborated=direct>=0&&direct==combined;
            int value=direct>=0&&combined>=0&&direct!=combined?-1:direct;
            DiscoveryLog.add(context,"Decoded vendor battery: "+(direct<0?"unknown":direct+"%")+"; device info field: "+(combined<0?"unknown":combined+"%")+(corroborated?"; readings agree":value<0?"; unavailable or conflicting":"; not cross-checked"));
            return new VendorReport(report.toString().trim(),value,corroborated,status);
        }finally{recordingDiagnostics=false;diagnosticReplies.clear();notifications.clear();}
    }
    private void subscribeExtraDiagnostics()throws Exception{
            BluetoothGattService service=gatt.getService(SERVICE);
            BluetoothGattCharacteristic extra=service==null?null:service.getCharacteristic(EXTRA_RX);
            if(extra!=null){
                try{
                    BluetoothGattDescriptor d=extra.getDescriptor(CCCD);
                    int props=extra.getProperties();
                    byte[] enable=(props&BluetoothGattCharacteristic.PROPERTY_NOTIFY)!=0?BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE:(props&BluetoothGattCharacteristic.PROPERTY_INDICATE)!=0?BluetoothGattDescriptor.ENABLE_INDICATION_VALUE:null;
                    if(d==null||enable==null||!gatt.setCharacteristicNotification(extra,true))throw new IOException("not subscribable");
                    if(Build.VERSION.SDK_INT>=33){
                        if(gatt.writeDescriptor(d,enable)!=BluetoothStatusCodes.SUCCESS)throw new IOException("descriptor rejected");
                    }else{
                        d.setValue(enable);if(!gatt.writeDescriptor(d))throw new IOException("descriptor rejected");
                    }
                    await("descriptor",5000);
                    DiscoveryLog.add(context,"Diagnostics: FF03 subscribed");
                }catch(Exception e){DiscoveryLog.add(context,"Diagnostics: FF03 unavailable ("+e.getMessage()+")");check();if(e.getMessage()!=null&&e.getMessage().contains("timed out"))throw e;}
            }else DiscoveryLog.add(context,"Diagnostics: FF03 not exposed");

    }
    record BatteryReading(int percent,boolean verified){}
    /** Only called before raster transmission; a timeout is not a print failure. */
    BatteryReading checkBatteryForPrint()throws Exception{
        int standard=readBattery();
        if(standard>=0){
            DiscoveryLog.add(context,"Pre-print battery: "+standard+"% (standard Bluetooth)");
            return new BatteryReading(standard,true);
        }
        DiscoveryLog.add(context,"Pre-print battery: standard service unavailable; testing vendor query");
        recordingDiagnostics=true;
        try{
            subscribeExtraDiagnostics();
            java.util.List<DiagnosticReply> replies=probe("Battery",new byte[]{0x10,(byte)0xff,0x50,(byte)0xf1},new StringBuilder());
            int candidate=decodeBattery(replies);
            if(candidate>=0){
                DiscoveryLog.add(context,"Pre-print battery: "+candidate+"% (PD-A4 vendor reply; charge scale still being tested)");
                return new BatteryReading(candidate,false);
            }
            DiscoveryLog.add(context,"Pre-print battery: unavailable or ambiguous; raw replies retained");
            return new BatteryReading(-1,false);
        }finally{recordingDiagnostics=false;diagnosticReplies.clear();notifications.clear();}
    }
    // FF01 single-byte reply to 10 FF 40. 00, 06 and 04 were
    // observed respectively with ready, cover open and paper removed.
    // Other flags follow the A4 vendor mapping; not yet physically tested.
    private static int decodeStatus(java.util.List<DiagnosticReply> replies){
        int value=-1;
        for(DiagnosticReply reply:replies){
            byte[] d=reply.bytes();
            if(!"FF01".equals(reply.channel())||d.length!=1)continue;
            int n=d[0]&255;
            if(value>=0&&value!=n)return -1;
            value=n;
        }
        return value;
    }
    static String statusDescription(int status){
        if(status<0)return "Unavailable or ambiguous";
        if(status==0)return "Ready";
        java.util.List<String> flags=new java.util.ArrayList<>();
        if((status&1)!=0)flags.add("Printer busy");
        if((status&2)!=0)flags.add("Cover open");
        if((status&4)!=0)flags.add("Out of paper");
        if((status&8)!=0)flags.add("Low battery voltage");
        if((status&16)!=0)flags.add("Print head overheating");
        if((status&~31)!=0)flags.add(String.format(java.util.Locale.ROOT,"Unknown flags 0x%02X",status&~31));
        return String.join("; ",flags);
    }
    int checkStatusForPrint()throws Exception{
        recordingDiagnostics=true;
        try{
            int status=decodeStatus(probe("Status",new byte[]{0x10,(byte)0xff,0x40},new StringBuilder()));
            DiscoveryLog.add(context,"Pre-print status: "+statusDescription(status));
            return status;
        }finally{recordingDiagnostics=false;diagnosticReplies.clear();notifications.clear();}
    }
    // Observed PD-A4 response to 10 FF 50 F1 on FF01: 00 <0..100>.
    // Do not mistake unrelated FF03 status notifications for charge values.
    private static int decodeBattery(java.util.List<DiagnosticReply> replies){
        int value=-1;
        for(DiagnosticReply reply:replies){
            byte[] d=reply.bytes();
            if(!"FF01".equals(reply.channel())||d.length!=2||d[0]!=0)continue;
            int n=d[1]&255;
            if(n>100||(value>=0&&n!=value))return -1;
            value=n;
        }
        return value;
    }
    // Observed 7-field ASCII record: model | address | address | firmware |
    // serial | apparent battery percent | unknown final field.
    private static int decodeInfoBattery(java.util.List<DiagnosticReply> replies){
        int value=-1;
        for(DiagnosticReply reply:replies){
            if(!"FF01".equals(reply.channel()))continue;
            String s=new String(reply.bytes(),java.nio.charset.StandardCharsets.US_ASCII).trim();
            String[] fields=s.split("\\|",-1);
            if(fields.length!=7||!fields[0].startsWith("PD-A4_")||!fields[3].startsWith("V")||!fields[5].matches("[0-9]{1,3}"))continue;
            int n=Integer.parseInt(fields[5]);
            if(n>100||(value>=0&&n!=value))return -1;
            value=n;
        }
        return value;
    }
    private java.util.List<DiagnosticReply> probe(String name,byte[] command,StringBuilder report)throws Exception{
        java.util.List<DiagnosticReply> replies=new java.util.ArrayList<>();
        delay(250);diagnosticReplies.clear();notifications.clear();
        DiscoveryLog.add(context,"TX "+name+": "+hex(command));
        write(command);
        long end=SystemClock.elapsedRealtime()+1800;
        int count=0;
        while(SystemClock.elapsedRealtime()<end){
            check();
            DiagnosticReply reply=diagnosticReplies.poll(100,TimeUnit.MILLISECONDS);
            if(reply==null)continue;
            if(count++>=8)continue;
            replies.add(reply);
            String line="RX "+reply.channel()+" "+name+": "+hex(reply.bytes());
            DiscoveryLog.add(context,line);report.append(line).append('\n');
        }
        if(count==0){
            String line=name+": no response";
            DiscoveryLog.add(context,line);report.append(line).append('\n');
        }else if(count>8){DiscoveryLog.add(context,name+": additional responses omitted");replies.clear();}
        return replies;
    }
    private static String hex(byte[] data){
        StringBuilder out=new StringBuilder();int n=Math.min(data.length,128);
        for(int i=0;i<n;i++){if(i>0)out.append(' ');int b=data[i]&255;out.append("0123456789ABCDEF".charAt(b>>4)).append("0123456789ABCDEF".charAt(b&15));}
        if(data.length>n)out.append(" … (").append(data.length).append(" bytes)");
        return out.toString();
    }
    // Keep the established BLE connection open and honor job cancellation
    // while the user separates pages. No extra commands or paper feed.
    void pauseBetweenPages(int seconds)throws Exception{
        if(seconds>0)delay(seconds*1000);
        check();
    }
    private void delay(int ms)throws Exception{
        long end=SystemClock.elapsedRealtime()+ms;
        while(SystemClock.elapsedRealtime()<end){check();Thread.sleep(Math.min(50,Math.max(1,end-SystemClock.elapsedRealtime())));}
    }
    @SuppressWarnings("deprecation")
    private void write(byte[] bytes)throws Exception{
        check();
        if(Build.VERSION.SDK_INT>=33){
            int result=gatt.writeCharacteristic(tx,bytes,BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            if(result!=BluetoothStatusCodes.SUCCESS)throw new IOException("Bluetooth write rejected ("+result+")");
        }else{
            tx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);tx.setValue(bytes);
            if(!gatt.writeCharacteristic(tx))throw new IOException("Bluetooth write rejected");
        }
        // Serialize native GATT operations. This callback is local stack completion,
        // not an acknowledgment from the printer.
        await("write",5000);
    }
    private void command(byte[] bytes)throws Exception{write(bytes);delay(80);}
    void print(byte[] raster,int density,int packetSize,int packetDelay,IntConsumer progress)throws Exception{
        if(density!=5&&density!=10&&density!=15)density=15;
        if(raster.length<8||raster[0]!=0x1d||raster[1]!=0x76||raster[2]!=0x30||raster[3]!=0)throw new IOException("Invalid raster");
        int stride=(raster[4]&255)|((raster[5]&255)<<8), rows=(raster[6]&255)|((raster[7]&255)<<8);
        if(stride!=PdA4Raster.STRIDE||rows<1||rows>4240||raster.length!=8+stride*rows)throw new IOException("Invalid raster length");
        notifications.clear();
        command(new byte[]{0x10,(byte)0xff,0x10,0,(byte)density});
        command(new byte[]{0x10,(byte)0xff,(byte)0xfe,1});
        command(new byte[12]);
        command(new byte[]{0x1b,0x61,1});
        if(packetSize+3>negotiatedMtu)throw new IOException("Packet exceeds negotiated MTU");
        for(int offset=0;offset<raster.length;offset+=packetSize){
            write(Arrays.copyOfRange(raster,offset,Math.min(offset+packetSize,raster.length)));
            delay(packetDelay);
            if(offset==0||offset/4000!=(offset+packetSize)/4000)progress.accept((int)(100L*Math.min(offset+packetSize,raster.length)/raster.length));
        }
        delay(500);
        command(new byte[]{0x10,(byte)0xff,(byte)0xfe,0x45});
        delay(3000);
        progress.accept(100);
    }
    @Override public void close(){
        BluetoothGatt g=gatt;gatt=null;
        try{
            if(g!=null){
                try{
                    g.disconnect();
                    // Give Android a chance to finish tearing down the old link
                    // before releasing our connection lock.
                    disconnectedLatch.await(1000,TimeUnit.MILLISECONDS);
                }catch(InterruptedException e){Thread.currentThread().interrupt();}
                catch(Exception ignored){}
                finally{try{g.close();}catch(Exception ignored){}lastClosedAt=SystemClock.elapsedRealtime();}
            }
        }finally{if(ownsConnection){ownsConnection=false;BUSY.set(false);}}
    }
}
