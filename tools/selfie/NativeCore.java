package com.example.procam;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

/** Host JNI regression: compile foxycore as a host shared library, then execute this fixture. */
public final class NativeCore {
    static { System.loadLibrary("foxycore"); }
    static native ByteBuffer selfieAllocBuffer(int bytes);
    static native boolean selfieReleaseBuffer(ByteBuffer b);
    static native boolean selfiePrepareBuffer(ByteBuffer b,int w,int h);
    static native boolean selfieHdrDirect(ByteBuffer[] b,byte[] out,int w,int h,int iso,float[] face,int flags,int threads,int[] stats);
    static native boolean selfieHdr(byte[][] b,byte[] out,int w,int h,int iso,float[] face,int flags,int threads,int[] stats);
    static void check(boolean condition,String what) { if(!condition) throw new AssertionError(what); }
    public static void main(String[] args) {
        int w=320,h=240,n=w*h*3/2;
        float[] face={.5f,.5f,.48f,.55f};
        Random r=new Random(42);
        byte[][] src=new byte[12][n];
        for(byte[] f:src) {
            for(int y=0;y<h;y++) for(int x=0;x<w;x++)
                f[y*w+x]=(byte)(35+((x/8+y/8)%5)*30+r.nextInt(9));
            Arrays.fill(f,w*h,n,(byte)128);
        }
        byte[] expected=new byte[n]; int[] oldStats=new int[3];
        check(selfieHdr(src,expected,w,h,800,face,1,3,oldStats),"legacy");
        for(int round=0;round<3;round++) {
            ByteBuffer[] b=new ByteBuffer[12];
            try {
                for(int i=0;i<12;i++) {
                    b[i]=selfieAllocBuffer(n);
                    check(b[i]!=null&&b[i].isDirect(),"native allocation "+i);
                    b[i].put(src[i]).clear();
                    if(round!=1||i!=11) check(selfiePrepareBuffer(b[i],w,h),"proxy "+i);
                }
                byte[] result=new byte[n]; int[] stats=new int[3];
                check(selfieHdrDirect(b,result,w,h,800,face,1,3,stats),"direct");
                check(Arrays.equals(expected,result),"exact pixel match");
                check(Arrays.equals(oldStats,stats),"exact stats match");
                check(!selfieHdrDirect(new ByteBuffer[]{b[0],b[0]},result,w,h,800,face,1,3,stats),"duplicate input");
                check(!selfieHdrDirect(new ByteBuffer[]{ByteBuffer.allocateDirect(n)},result,w,h,800,face,1,3,stats),"foreign input");
                check(!selfieHdrDirect(b,result,w+2,h,800,face,1,3,stats),"dimensions");
            } finally {
                for(ByteBuffer buf:b) if(buf!=null) check(selfieReleaseBuffer(buf),"release");
            }
        }
        ByteBuffer[] limits=new ByteBuffer[16];
        for(int i=0;i<16;i++) { limits[i]=selfieAllocBuffer(n);check(limits[i]!=null,"slot "+i); }
        check(selfieAllocBuffer(n)==null,"17th allocation rejected");
        for(ByteBuffer buf:limits) check(selfieReleaseBuffer(buf),"slot release");
        check(selfieAllocBuffer(18_750_001)==null,"oversized allocation rejected");
        System.out.println("PASS: three 12-frame bursts, prepared/unprepared equality, invalid inputs and 16-slot cap; stats="+Arrays.toString(oldStats));
    }
}
