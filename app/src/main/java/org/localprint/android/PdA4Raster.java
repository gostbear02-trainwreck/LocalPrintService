package org.localprint.android;

import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import java.io.IOException;

final class PdA4Raster {
    static final int HEAD=1632, STRIDE=HEAD/8, DOTS_PER_MM=8;
    static byte[] page(PdfRenderer.Page page, int widthMils, int heightMils, PrintOptions options) throws IOException {
        // Automatic and fit-to-content use the actual received PDF page
        // dimensions (points, 72/in), not the original file before Android layout.
        if(options.continuous()==1||options.paperSize()==0){
            widthMils=(int)Math.round(page.getWidth()*1000.0/72.0);
            heightMils=(int)Math.round(page.getHeight()*1000.0/72.0);
        }else{
            boolean landscape=widthMils>heightMils;
            switch(options.paperSize()){
                case 1: widthMils=8500;heightMils=11000;break;
                case 2: widthMils=8500;heightMils=14000;break;
                case 3: widthMils=8268;heightMils=11693;break;
                case 4: widthMils=8500;heightMils=(int)Math.round(options.customLength()*1000.0/25.4);break;
                default: break;
            }
            if(landscape&&options.paperSize()!=4){int swap=widthMils;widthMils=heightMils;heightMils=swap;}
        }
        if(widthMils<=0||heightMils<=0)throw new IOException("Invalid page dimensions");
        int rows=(int)Math.round(heightMils*25.4*DOTS_PER_MM/1000.0);
        int nominalWidth=Math.min(HEAD,(int)Math.round(widthMils*25.4*DOTS_PER_MM/1000.0));
        // Preserve the proven 1632-dot full-width wire format. For narrow
        // centered stock reserve 6 mm per side, and restrict all marking
        // to that centered printable region, including image processing.
        int rollDots=Math.min(HEAD,Math.max(1,(int)Math.round((options.loadedWidthTenths()/10.0-12)*DOTS_PER_MM)));
        if(options.loadedWidthTenths()==2160)rollDots=HEAD;
        int left=(HEAD-rollDots)/2,right=left+rollDots;
        int width=Math.min(nominalWidth,rollDots);
        boolean literalCustom=options.continuous()==0&&options.paperSize()==4;
        if(width<nominalWidth&&!literalCustom)rows=Math.max(1,(int)Math.round(rows*(double)width/nominalWidth));
        if(rows<1||rows>4000||width<1)throw new IOException("Unsupported page dimensions");
        Bitmap bmp=Bitmap.createBitmap(HEAD,rows,Bitmap.Config.ARGB_8888);
        try{
            bmp.eraseColor(Color.WHITE);
            float scale=Math.min((float)width/page.getWidth(),(float)rows/page.getHeight());
            Matrix matrix=new Matrix();matrix.setScale(scale,scale);
            float spare=rollDots-page.getWidth()*scale;
            matrix.postTranslate(left+(options.alignment()==0?0:options.alignment()==2?spare:spare/2f),0);
            page.render(bmp,null,matrix,PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
            byte[] data=new byte[STRIDE*rows];int[] pixels=new int[HEAD];int last=-1;
            int[] tones=new int[256];double factor=(100.0+options.contrast())/100.0;
            for(int i=0;i<256;i++)tones[i]=PrintOptions.clamp((int)Math.round((i-128)*factor+128+options.brightness()*2.55),0,255);
            boolean photo=options.photo()==1;
            // Error diffusion uses only two lines of working memory. Document
            // mode instead uses the configured binary threshold.
            float[] current=new float[HEAD+2],next=new float[HEAD+2];
            for(int y=0;y<rows;y++){
                bmp.getPixels(pixels,0,HEAD,0,y,HEAD,1);
                for(int x=left;x<right;x++){
                    int c=pixels[x];
                    int luminance=(77*Color.red(c)+150*Color.green(c)+29*Color.blue(c))>>8;
                    float tone=tones[luminance];
                    if(photo)tone=Math.max(0,Math.min(255,tone+current[x+1]));
                    boolean black=tone<options.threshold();
                    if(black){data[y*STRIDE+x/8]|=(byte)(0x80>>(x%8));last=y;}
                    if(photo){float err=tone-(black?0:255);current[x+2]+=err*7/16;next[x]+=err*3/16;next[x+1]+=err*5/16;next[x+2]+=err/16;}
                }
                if(photo){float[] swap=current;current=next;next=swap;java.util.Arrays.fill(next,0);}
            }
            int outputRows=options.continuous()==1?Math.max(1,last+1+options.margin()*DOTS_PER_MM):rows;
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
