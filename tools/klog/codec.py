"""Python 3 + Pillow + FFmpeg with libx264/libx265. Run from FoxyCam."""
from pathlib import Path
import math, random, subprocess, csv, tempfile, base64, re
from PIL import Image, ImageChops, ImageStat

root=Path(__file__).resolve().parents[2]
source=(root/'app/src/main/java/com/example/procam/KBlue.kt').read_text()
tile=base64.b64decode(re.search(r'decode\("([^"]+)',source)[1])
D=.02/.036+math.log(1.016/.036)
def log(x):
    return (x/.036 if x<=.02 else .02/.036+math.log((x+.016)/.036))/D

def frames(w,h,path,dither):
    # Neutral patches, smooth ramp through shadows and midtones, moving detail.
    rng=random.Random(144)
    bars=[0,.005625,.01125,.0225,.045,.09,.18,.36,.72,1]
    def neutral(x, n):
        rgb8 = round(255*log(x)+n)
        return round(16+219*rgb8/255)
    rows=[]
    for y in range(64):
        noise=lambda x: ((tile[y*64+(x&63)]+.5)/256-.5) if dither else 0
        rows.append(bytes(neutral(bars[10*x//w], noise(x)) for x in range(w)))
    head=b''.join(rows[y&63] for y in range(h//4))
    bank=[]
    for y in range(64):
        bank.append(bytes(neutral(.003*2**(7*x/(w+200)),noise(x)) for x in range(w+200)))
    grain=bytes(round(16+219*log(.005+.58*rng.random()**2)) for _ in range(384*192))
    detail=Image.frombytes('L',(384,192),grain).resize((w+250,h//2),Image.Resampling.BICUBIC).point(lambda v:max(16,min(235,v)))
    with path.open('wb') as out:
        for i in range(60):
            out.write(head)
            dx=3*i
            out.write(b''.join(bank[y&63][dx:dx+w] for y in range(h//4)))
            out.write(detail.crop((4*i,0,4*i+w,h//2)).tobytes())
            out.write(bytes([128])*(w*h//2))

def test(folder,w,h,kind,rate):
    src=folder/'src.yuv'
    dest=folder/'enc.mp4'
    ff=['ffmpeg','-hide_banner','-loglevel','error','-y']
    enc=['-c:v','libx'+kind,'-preset','veryfast','-threads','3','-b:v',str(rate)+'M','-g','30']
    if kind=='265': enc+=['-x265-params','pools=3:log-level=error']
    subprocess.run(ff+['-f','rawvideo','-pix_fmt','yuv420p','-s',f'{w}x{h}','-r','30','-color_range','tv','-colorspace','bt709','-color_trc','bt709','-color_primaries','bt709','-i',src]+enc+
                   ['-color_range','tv','-colorspace','bt709','-color_trc','bt709','-color_primaries','bt709',dest],check=True)
    tag=subprocess.check_output(['ffprobe','-v','error','-show_entries','stream=color_range','-of','csv=p=0',dest]).decode().strip()
    dec=subprocess.Popen(ff+['-i',dest,'-c:v','rawvideo','-pix_fmt','yuv420p','-f','rawvideo','-'],stdout=subprocess.PIPE)
    hist=[0]*256
    ramp=0
    levels=[0.,0.,0.]
    outliers=0
    with src.open('rb') as ref:
        for i in range(60):
            a,b=[Image.frombytes('L',(w,h),f.read(w*h*3//2)[:w*h]) for f in (ref,dec.stdout)]
            diff=ImageChops.difference(a,b)
            hist=[s+n for s,n in zip(hist,diff.histogram())]
            ramp+=ImageStat.Stat(diff.crop((0,h//4+8,w,h//2-8))).mean[0]/60
            for j,col in enumerate([0,5,9]):
                x=w*(2*col+1)//20
                levels[j]+=ImageStat.Stat(b.crop((x-20,20,x+20,h//4-20))).mean[0]/60
            bins=b.histogram()
            outliers+=sum(bins[:16])+sum(bins[236:])
    assert dec.stdout.read()==b'' and dec.wait()==0 and tag=='tv'
    assert all(abs(x-y)<2 for x,y in zip(levels,[16,108,235]))
    count=sum(hist)
    p95=next(k for k in range(256) if sum(hist[:k+1])>=.95*count)
    return [kind,rate,round(dest.stat().st_size*4/1e6,3),tag,*map(lambda x: round(x,3),levels),
        round(sum(k*n for k,n in enumerate(hist))/count,4),p95,round(ramp,4),round(100*outliers/count,5)]

if __name__=='__main__':
    with tempfile.TemporaryDirectory() as folder, (root/'luts/codec.csv').open('w',newline='') as csvfile:
        out=csv.writer(csvfile)
        out.writerow('height,dither,codec,target_Mbps,file_Mbps,range,black,gray,white,mae,p95,ramp_mae,outside_percent'.split(','))
        for w,h in [(1280,720),(1920,1080)]:
            for yes in [True,False]:
                frames(w,h,Path(folder)/'src.yuv',yes)
                for kind in ['264','265']:
                    mid=(10 if h==720 else 20) if kind=='264' else (8 if h==720 else 14)
                    for rate in ([mid//2,mid,mid*3//2] if yes else [mid]):
                        result=[h,int(yes)]+test(Path(folder),w,h,kind,rate)
                        print(*result,flush=True)
                        out.writerow(result)
                        csvfile.flush()
