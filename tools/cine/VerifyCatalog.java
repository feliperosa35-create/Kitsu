import com.example.procam.*;
import java.util.*;
/**
 * Extra JVM check. Compare 100,000 fixed-seed RGB triples in [0,1] on the two grids.
 * Sample by tetrahedral interpolation of FP16 source and destination, report
 * absolute per-channel differences in 0..255 units. Also scan 1024 gray values.
 */
public class VerifyCatalog {
 static double v(Lut lut,int i){return FilmLutKt.channel(lut,i);}
 static double sample(Lut lut,double r,double g,double b,int k){
    int n=lut.getSize();
    r*=n-1;g*=n-1;b*=n-1;
    int x=Math.min(n-2,(int)r),y=Math.min(n-2,(int)g),z=Math.min(n-2,(int)b);
    r-=x;g-=y;b-=z;
    int sr=4,sg=4*n*n,sb=4*n;
    if(r<g){double t=r;r=g;g=t; int s=sr;sr=sg;sg=s;}
    if(g<b){double t=g;g=b;b=t; int s=sg;sg=sb;sb=s;}
    if(r<g){double t=r;r=g;g=t; int s=sr;sr=sg;sg=s;}
    int i=((y*n+z)*n+x)*4+k;
    return (1-r)*v(lut,i)+(r-g)*v(lut,i+sr)+(g-b)*v(lut,i+sr+sg)+b*v(lut,i+sr+sg+sb);
 }
 static void evaluate(Lut original,Lut larger){
   double[] diff=new double[300000];
   double sum=0, worst=0;int o=0;Random rng=new Random(342);
   for(int i=0;i<100000;i++){
     double r=rng.nextDouble(),g=rng.nextDouble(),b=rng.nextDouble();
     for(int k=0;k<3;k++){
       double d=255*Math.abs(sample(original,r,g,b,k)-sample(larger,r,g,b,k));
       worst=Math.max(worst,d);sum+=d;diff[o++]=d;
     }
   }
   Arrays.sort(diff);System.out.printf("mean %.6f   p99 %.6f   worst %.5f%n",sum/o,diff[297000],worst);
 }
 public static void main(String[] argv) throws Exception {
   int mono=0;double worst=0;
   for (FilmStock stock:FilmCatalog.INSTANCE.getFilms()){
     Grade grade=stock.getGrade();
     Lut a=FilmGrades.INSTANCE.build(grade,49);
     double prev=-1;
     boolean ok=true;
     for(int j=0;j<=1023;j++){
       double p=j/1023.0;
       double l=0.2126*sample(a,p,p,p,0)+0.7152*sample(a,p,p,p,1)+0.0722*sample(a,p,p,p,2);
       if(l<prev-1e-6)ok=false;worst=Math.max(worst,prev-l);prev=l;
     }
     if(ok)mono++;else System.out.println("LUMA: "+a.getName());
     if(grade.getFixedTable()!=null){
       Lut orig=FilmGrades.INSTANCE.build(grade,33);
       System.out.println(a.getName()+" / 33 vs 49, FP16");
       evaluate(orig,a);
     }
   }
   if(mono != 48) throw new AssertionError("gray ramp");
   System.out.printf("mono %d, worst drop %.6f/255%n",mono,worst*255);
 }
}
