import com.example.procam.*;
import java.util.*;
public class VerifyKitsu6 {
 public static void main(String[] args) {
   if(!NativeCore.available) throw new Error("no JNI");
   LutCompiler jni=new LutCompiler(true), kotlin=new LutCompiler(false);
   for(int n:new int[]{17,33,49}){
    for(LutRecipe recipe:new LutRecipe[]{new LutRecipe(),new LutRecipe().set("contrast",16).set("ev",32).set("h1s",-27)}){
     Lut a=jni.build(recipe,n), b=kotlin.build(recipe,n);
     if(!jni.getNativeUsed()) throw new Error("fallback");
     int mx=0, hm=0;
     for(int i=0;i<a.getRgba().length;i++) {
       mx=Math.max(mx,Math.abs((a.getRgba()[i]&255)-(b.getRgba()[i]&255)));
       if(n>17) hm=Math.max(hm,Math.abs(a.getHalf()[i]-b.getHalf()[i]));
     }
     if(mx>1 || hm>1) throw new Error("difference "+mx+" / "+hm);
     System.out.println(n+" JNI, max 8bit diff="+mx+", max FP16 code diff="+hm);
    }
   }
 }
}
