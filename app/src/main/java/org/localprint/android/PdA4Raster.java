package org.localprint.android;

import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import java.io.IOException;

final class PdA4Raster {
    static final int HEAD=1632, STRIDE=HEAD/8, DOTS_PER_MM=8;
    static byte[] page(PdfRenderer.Page page, int widthMils, int heightMils, boolean trim, int margin) throws IOException {
        if(widthMils<=0||heightMils<=0)throw new IOException("Invalid page dimensions");
        int rows=(int)Math.round(heightMils*25.4*DOTS_PER_MM/1000.0);
        int width=Math.min(HEAD,(int)Math.round(widthMils*25.4*DOTS_PER_MM/1000.0));
        if(rows<1||rows>4000||width<1)throw new IOException("Unsupported page dimensions");
        Bitmap bmp=Bitmap.createBitmap(HEAD,rows,Bitmap.Config.ARGB_8888);
        try{
            bmp.eraseColor(Color.WHITE);
            float scale=Math.min((float)width/page.getWidth(),(float)rows/page.getHeight());
            Matrix matrix=new Matrix();matrix.setScale(scale,scale);
            matrix.postTranslate((HEAD-page.getWidth()*scale)/2f,0);
            page.render(bmp,null,matrix,PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
            byte[] data=new byte[STRIDE*rows];int[] pixels=new int[HEAD];int last=-1;
            for(int y=0;y<rows;y++){
                bmp.getPixels(pixels,0,HEAD,0,y,HEAD,1);
                for(int x=0;x<HEAD;x++){
                    int c=pixels[x];
                    int luminance=(77*Color.red(c)+150*Color.green(c)+29*Color.blue(c))>>8;
                    if(luminance<128){data[y*STRIDE+x/8]|=(byte)(0x80>>(x%8));last=y;}
                }
            }
            int outputRows=trim?Math.max(1,last+1+margin*DOTS_PER_MM):rows;
            outputRows=Math.min(4240,outputRows);
            byte[] packet=new byte[8+STRIDE*outputRows];
            packet[0]=0x1d;packet[1]=0x76;packet[2]=0x30;packet[3]=0;
            packet[4]=(byte)STRIDE;packet[5]=(byte)(STRIDE>>8);
            packet[6]=(byte)outputRows;packet[7]=(byte)(outputRows>>8);
            System.arraycopy(data,0,packet,8,Math.min(data.length,STRIDE*outputRows));
            return packet;
        }finally{bmp.recycle();}
    }
}
