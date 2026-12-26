package com.example.procam;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;
import static java.lang.Math.*;

// Host-side ABI check. Run outside Android with the desktop libfoxycore.
final class NativeCore {
    static { System.loadLibrary("foxycore"); }
    static native int steadyVersion();
    static native boolean steadyStep(ByteBuffer a,ByteBuffer b,float[] s,float aspect,float dt,int level,float shake,float spin);
}
public final class SteadyCheck {
    static final int W=90,H=160;
    static void check(boolean value){if(!value)throw new AssertionError();}
    static int sample(BufferedImage image,double x,double y){
        if(image==null)return (int)(128+41*sin(x*.63+y*.23)+37*cos(y*.86-x*.33)+27*sin(x*.15-y*.34)+20*cos(x*1.1+y*.82));
        int rgb=image.getRGB((int)round(image.getWidth()/2.+x*image.getHeight()/190.),(int)round(image.getHeight()/2.+y*image.getHeight()/190.));
        return (54*(rgb>>16&255)+183*(rgb>>8&255)+19*(rgb&255))>>8;
    }
    static void run(BufferedImage image,int taps,String name){
        ByteBuffer a=ByteBuffer.allocateDirect(4*W*H),b=ByteBuffer.allocateDirect(4*W*H);
        float[] state=new float[16];
        double total=0,residual=0,quality=0;
        long ns=0;
        for(int i=0;i<100;i++){
            double dx=1.25*sin(i*.93),dy=.92*cos(i*1.23);
            b.clear();
            for(int y=0;y<H;y++)for(int x=0;x<W;x++){
                int gray=0;
                for(int j=0;j<taps;j++){
                    double sx=taps==1?0:((j&1)-.5)*.5;
                    double sy=taps==1?0:((j>>1)-.5)*.5;
                    gray+=sample(image,x-44.5-dx+sx,y-79.5-dy+sy);
                }
                byte v=(byte)(gray/taps);
                b.put(v).put(v).put(v).put((byte)255);
            }
            long start=System.nanoTime();
            check(NativeCore.steadyStep(a,b,state,.5625f,i==0?0:1f/30,2,0,0));
            ns+=System.nanoTime()-start;
            for(float v:state)check(Float.isFinite(v));
            if(i>9){
                double rx=dx-W*state[14],ry=dy-H*state[15];
                residual+=rx*rx+ry*ry;total+=dx*dx+dy*dy;quality+=state[9];
            }
            ByteBuffer t=a;a=b;b=t;
        }
        System.out.printf(java.util.Locale.ROOT,"%s taps=%d residual=%.3f confidence=%.3f JNI=%.3fms%n",name,taps,sqrt(residual/total),quality/90,ns/1e8);
        if(image==null)check(residual/total<.25);
    }
    public static void main(String[] args)throws Exception{
        check(NativeCore.steadyVersion()==2);
        ByteBuffer small=ByteBuffer.allocateDirect(8);
        check(!NativeCore.steadyStep(small,small,new float[16],1,0,1,0,0));
        run(null,4,"analytic");
        for(String arg:args){
            File f=new File(arg);
            BufferedImage img=ImageIO.read(f);
            for(int taps:new int[]{1,4})run(img,taps,f.getName());
        }
    }
}
