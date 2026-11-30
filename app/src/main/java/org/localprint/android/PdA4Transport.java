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
    private static final UUID SERVICE=uuid("ff00"), TX=uuid("ff02"), RX=uuid("ff01"), CCCD=uuid("2902");
    private final Context context;
    private final AtomicBoolean cancelled;
    private final LinkedBlockingQueue<Event> events=new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<byte[]> notifications=new LinkedBlockingQueue<>();
    private volatile BluetoothGatt gatt;
    private volatile boolean disconnected;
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
            else if(state==BluetoothProfile.STATE_DISCONNECTED||status!=BluetoothGatt.GATT_SUCCESS){disconnected=true;events.offer(new Event("disconnect",status,0));}
        }
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){events.offer(new Event("services",status,0));}
        @Override public void onMtuChanged(BluetoothGatt g,int mtu,int status){events.offer(new Event("mtu",status,mtu));}
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){if(CCCD.equals(d.getUuid()))events.offer(new Event("descriptor",status,0));}
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){if(TX.equals(c.getUuid()))events.offer(new Event("write",status,0));}
        private void batteryResult(BluetoothGattCharacteristic c,byte[] value,int status){if(BATTERY_LEVEL.equals(c.getUuid())){battery=value!=null&&value.length==1?value[0]&255:-1;events.offer(new Event("battery",status,0));}}
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value,int status){batteryResult(c,value,status);}
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,int status){batteryResult(c,c.getValue(),status);}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){if(RX.equals(c.getUuid()))notifications.offer(value.clone());}
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){if(RX.equals(c.getUuid())&&c.getValue()!=null)notifications.offer(c.getValue().clone());}
    };
    private void check() throws IOException {
        if(cancelled.get()||Thread.currentThread().isInterrupted())throw new IOException("Cancelled");
        if(disconnected)throw new IOException("Printer disconnected");
    }
    private Event await(String kind,long ms)throws Exception{
        long end=SystemClock.elapsedRealtime()+ms;
        while(SystemClock.elapsedRealtime()<end){check();Event e=events.poll(100,TimeUnit.MILLISECONDS);if(e==null)continue;if(e.kind().equals("disconnect"))throw new IOException("Printer disconnected");if(!e.kind().equals(kind))continue;if(e.status()!=BluetoothGatt.GATT_SUCCESS)throw new IOException(kind+" failed ("+e.status()+")");return e;}
        throw new IOException(kind+" timed out");
    }
    void connect(String address,int packetSize)throws Exception{
        if(!BUSY.compareAndSet(false,true))throw new IOException("Printer busy with another operation");
        ownsConnection=true;
        if(!Prefs.permitted(context))throw new IOException("Nearby devices permission is required");
        BluetoothManager m=context.getSystemService(BluetoothManager.class);
        BluetoothAdapter a=m==null?null:m.getAdapter();
        if(a==null||!a.isEnabled())throw new IOException("Turn Bluetooth on");
        check();
        gatt=a.getRemoteDevice(address).connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE);
        if(gatt==null)throw new IOException("Could not open BLE connection");
        await("connect",15000);
        if(!gatt.requestMtu(247))throw new IOException("Could not request Bluetooth MTU");
        int mtu=await("mtu",10000).value();
        negotiatedMtu=mtu;
        if(mtu<packetSize+3)throw new IOException("Bluetooth MTU "+mtu+" is too small for "+packetSize+"-byte packets; adjust transmission settings");
        if(!gatt.discoverServices())throw new IOException("Could not discover services");
        await("services",10000);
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
    // Standard Bluetooth Battery Service only; no guessed vendor commands.
    int readBattery()throws Exception{
        BluetoothGattService s=gatt.getService(BATTERY_SERVICE);
        BluetoothGattCharacteristic c=s==null?null:s.getCharacteristic(BATTERY_LEVEL);
        if(c==null||(c.getProperties()&BluetoothGattCharacteristic.PROPERTY_READ)==0)return -1;
        battery=-1;
        if(!gatt.readCharacteristic(c))return -1;
        await("battery",5000);
        return battery>=0&&battery<=100?battery:-1;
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
    @Override public void close(){BluetoothGatt g=gatt;gatt=null;if(g!=null){try{g.disconnect();}catch(Exception ignored){}try{g.close();}catch(Exception ignored){}}if(ownsConnection){ownsConnection=false;BUSY.set(false);}}
}
