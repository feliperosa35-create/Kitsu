"""Rebuild the K-Natural 1.3 signed RGB residual table from the project root.
Uses the D65 OKLab transform by Björn Ottosson. No camera-specific reference data.
"""
from pathlib import Path
import numpy as np

LMS=np.array([[.4122214708,.5363325363,.0514459929],
              [.2119034982,.6806995451,.1073969566],
              [.0883024619,.2817188376,.6299787005]])
LAB=np.array([[.2104542553,.7936177850,-.0040720468],
              [1.9779984951,-2.4285922050,.4505937099],
              [.0259040371,.7827717662,-.8086757660]])
I_LMS=np.linalg.inv(LMS)
I_LAB=np.linalg.inv(LAB)
M=np.array([[1.026,-.018,-.008],[.008,1.004,-.012],[-.009,.021,.988]])

def dec(v):
    return np.where(v<=.04045,v/12.92,((v+.055)/1.055)**2.4)
def enc(v):
    return np.where(v<=.0031308,12.92*v,1.055*np.maximum(v,0)**(1/2.4)-.055)
def tolab(x):
    return np.cbrt(x@LMS.T)@LAB.T
def rgb(x):
    return ((x@I_LAB.T)**3)@I_LMS.T
def smooth(a,b,x):
    t=np.clip((x-a)/(b-a),0,1)
    return t*t*(3-2*t)
def hueweight(h,center,width):
    return np.exp(-.5*(((h-center+180)%360-180)/width)**2)

# Tone curve as (input, output) codes of a neutral grey: open shadows, gentle
# mid contrast and a highlight shoulder. 0 and 255 are fixed.
TONE_X=np.array([0,16,32,64,96,128,160,192,224,240,255])/255
TONE_Y=np.array([0,15.4,30.8,61.5,95,130,165,196,224.2,239.2,255])/255

def pchip(x,xp,fp):
    """Monotone cubic (Fritsch-Carlson), so the curve has no kinks."""
    h=np.diff(xp)
    d=np.diff(fp)/h
    w1,w2=2*h[1:]+h[:-1],h[1:]+2*h[:-1]
    m=np.r_[d[0],(w1+w2)/(w1/d[:-1]+w2/d[1:]),d[-1]]
    i=np.clip(np.searchsorted(xp,x,'right')-1,0,len(h)-1)
    t=(x-xp[i])/h[i]
    return ((2*t**3-3*t**2+1)*fp[i]+(t**3-2*t**2+t)*h[i]*m[i]
            +(-2*t**3+3*t**2)*fp[i+1]+(t**3-t**2)*h[i]*m[i+1])

def natural(src):
    x=dec(src)
    ref=tolab(x)
    L,a,b=ref.T
    C=np.hypot(a,b)
    h=np.degrees(np.arctan2(b,a))
    # Warm hues (skin, wood) by hue and chroma only; no face classification.
    warm=hueweight(h,52,26)*smooth(.009,.035,C)*(1-smooth(.145,.23,C))
    strength=(1-.85*warm)*(1-.8*smooth(.13,.23,C))
    base=tolab(x+strength[:,None]*(x@M.T-x))
    y=enc(L**3)
    tone=pchip(np.clip(y,0,1),TONE_X,TONE_Y)-y
    # Do not darken dark warm colours, and leave intense colours mostly alone.
    tone*=np.where(tone<0,1-.75*warm,1-.35*warm)*(1-.6*smooth(.13,.26,C))
    Lt=np.cbrt(dec(np.clip(y+tone,0,1)))
    rich=smooth(.008,.05,C)*(1-smooth(.09,.22,C))
    rich*=smooth(.05,.30,y)*(1-smooth(.72,.96,y))
    # Restrained richness: less on skin, foliage and reds than on blues.
    boost=.115-.095*warm-.035*hueweight(h,143,30)-.025*hueweight(h,28,20)
    gain=1+rich*boost
    # Colour fades gently into white and into deep shadow.
    gain*=(1-.09*smooth(.80,1,y))*(1-.05*(1-smooth(.02,.20,y)))
    # Follow half of the lightness change so perceived saturation stays put.
    follow=np.sqrt(np.clip(Lt/np.maximum(L,1e-6),.8,1.2))
    ab=base[:,1:]*follow[:,None]
    def project(k):
        return rgb(np.column_stack([Lt,ab*k[:,None]]))
    lo=np.zeros_like(C)
    hi=np.full_like(C,2.)
    for _ in range(18):
        mid=(lo+hi)*.5
        out=project(mid)
        ok=((out>=-1e-7)&(out<=1+1e-7)).all(axis=1)
        lo,hi=np.where(ok,mid,lo),np.where(ok,hi,mid)
    # Only an increase of chroma is compressed, into the room left in gamut.
    room=np.maximum(lo-1,1e-6)
    extra=np.maximum(gain-1,0)
    factor=np.where(gain>1,1+room*(1-np.exp(-extra/room)),gain)
    factor=np.minimum(factor,lo)
    out=enc(np.clip(project(factor),0,1))
    grey=C<1e-6
    out[grey]=enc(Lt[grey,None]**3)
    # Near the gamut cusps OKLab rays fold back: bound the shift and fade it out.
    delta=out-src
    peak=np.max(np.abs(delta),axis=1)
    d=np.maximum(peak-.045,0)
    scale=(np.minimum(peak,.045)+d/(1+d/.035))/np.maximum(peak,1e-12)
    delta*=(scale*(1-.85*smooth(.5,1,np.ptp(src,axis=1))))[:,None]
    # No channel may use more than 60% of its remaining room, so none newly clips.
    room=.6*np.where(delta<0,src,1-src)
    return src+room*np.tanh(delta/np.maximum(room,1e-9))

if __name__=='__main__':
    g,b,r=np.indices((33,33,33))
    src=np.column_stack([r.ravel(),g.ravel(),b.ravel()])/32
    result=natural(src)
    delta=result-src
    print('max delta',np.abs(delta).max())
    ids=np.argsort(abs(delta).max(axis=1))[-6:]
    print(src[ids],result[ids],np.percentile(abs(delta).max(axis=1),[95,99,99.9]))
    table=np.round(128+delta*1020)
    assert ((table>=0)&(table<=255)).all()
    rgba=np.column_stack([table,np.full(len(table),255)]).astype('uint8')
    path=Path('app/src/main/res/raw/kncs_natural.bin')
    path.parent.mkdir(exist_ok=True,parents=True)
    path.write_bytes(rgba.tobytes())
    ramp=np.repeat(np.linspace(0,1,65536)[:,None],3,axis=1)
    z=natural(ramp)
    assert (np.diff(z[:,0])>0).all() and np.all(np.ptp(z,axis=1)==0)
    print('Neutral ramp',np.rint(z[::6553,0]*255))
    patch=np.array([[121,85,66],[153,106,78],[225,171,135],[75,123,188],[89,149,70],[142,54,69],[244,235,220]])
    print('in and out',np.column_stack([patch,np.rint(255*natural(patch/255))]))
