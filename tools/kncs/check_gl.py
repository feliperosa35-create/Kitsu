"""Run in the project root on Linux with NumPy and Mesa (surfaceless EGL)."""
import os, re, ctypes as C
from pathlib import Path
import numpy as np
os.environ['EGL_PLATFORM']='surfaceless'
E=C.CDLL("libEGL.so.1")
G=C.CDLL("libGLESv2.so.2")
I,P,F=C.c_int,C.c_void_p,C.c_float
def egl(name,typ,params,*args):
    f=getattr(E,'egl'+name)
    f.restype=typ
    f.argtypes=params
    x=f(*args)
    assert x,name
    return x
d=egl("GetDisplay",P,[P],None)
egl("Initialize",I,[P,P,P],d,None,None)
cfg=P()
n=I()
egl("ChooseConfig",I,[P,P,P,I,P],d,(I*13)(0x3033,1,0x3040,4,0x3024,8,0x3023,8,0x3022,8,0x3021,8,0x3038),C.byref(cfg),1,C.byref(n))
assert n.value
surf=egl("CreatePbufferSurface",P,[P,P,P],d,cfg,(I*5)(0x3057,256,0x3056,32,0x3038))
ctx=egl("CreateContext",P,[P,P,P,P],d,cfg,None,(I*3)(0x3098,2,0x3038))
egl("MakeCurrent",I,[P,P,P,P],d,surf,surf,ctx)
G.glGetString.restype=C.c_char_p
print(G.glGetString(0x1F01))
k=Path('app/src/main/java/com/example/procam')
def get(file,key):
    return re.search(r'val '+key+r'\s*=\s*(?:BASE \+ )?"""(.*?)"""',(k/(file+'.kt')).read_text(),re.S)[1]
base=get('Kncs','BASE')
display=base+get('Kncs','DISPLAY')
vertex=get('FilmShader','VERTEX')
def shader(t,code):
    sh=G.glCreateShader(t)
    G.glShaderSource(sh,1,C.byref(C.c_char_p(code.encode())),None)
    G.glCompileShader(sh)
    result=I()
    G.glGetShaderiv(sh,0x8B81,C.byref(result))
    if not result.value:
        msg=C.create_string_buffer(8000)
        G.glGetShaderInfoLog(sh,len(msg),None,msg)
        raise AssertionError(msg.value)
    return sh
def link(frag):
    p=G.glCreateProgram()
    for t,src in ((0x8B31,vertex),(0x8B30,frag)):
        G.glAttachShader(p,shader(t,src))
    G.glBindAttribLocation(p,0,b'aPos')
    G.glLinkProgram(p)
    result=I()
    G.glGetProgramiv(p,0x8B82,C.byref(result))
    if not result.value:
        msg=C.create_string_buffer(8000)
        G.glGetProgramInfoLog(p,len(msg),None,msg)
        raise AssertionError(msg.value)
    return p
natural=np.fromfile('app/src/main/res/raw/kncs_natural.bin',np.uint8)
assert natural.size==33**3*4
table=I()
G.glActiveTexture(0x84C4)
G.glGenTextures(1,C.byref(table))
G.glBindTexture(0x0DE1,table)
for param in (0x2800,0x2801): G.glTexParameteri(0x0DE1,param,0x2601)
for param in (0x2802,0x2803): G.glTexParameteri(0x0DE1,param,0x812F)
G.glTexImage2D(0x0DE1,0,0x1908,1089,33,0,0x1908,0x1401,P(natural.ctypes.data))
G.glActiveTexture(0x84C0)
oes='#extension GL_OES_EGL_image_external : require'
copy=get('FilmShader','COPY_EXTERNAL').replace('$'+'{KncsShader.DISPLAY}',display)
log=get('KLogGl','OES').replace('$'+'{KncsShader.BASE}',base)
link(copy)
link(copy.replace(oes,'').replace('samplerExternalOES','sampler2D').replace('mediump','highp'))
link(log)
for ext in (True,False):
    for taps,flags in [(2,'#define LITE 1'),(4,''),(6,'#define LIVE_LUT 1'),(20,''),(2,'#define BAKE_LUT 1\n#define LUT_EDGE 33.0')]:
        header=(oes if ext else '')+'\nprecision highp float;\n#define SAMPLER '+('samplerExternalOES' if ext else 'sampler2D')
        link(header+f'\n#define NTAPS {taps}\n#define STAPS {min(taps,6)}\n'+flags+'\n'+display+get('FilmShader','BODY'))
print('13 shader variants linked')
frag='precision highp float;\nvarying vec2 vUv;\n'+display+"""
uniform float testLog;
void main(){
    vec3 c=vec3((gl_FragCoord.x-0.5)/255.0);
    if(gl_FragCoord.y>1.0) c.gb=vec2(floor((gl_FragCoord.y-0.5)*255.0/31.0+0.5)/255.0,1.0-c.r);
    if(testLog>0.0) c=knLog(c,testLog);
    else c=knOutput(knInput(knDisplay(c)));
    gl_FragColor=vec4(c,1.0);
}"""
p=link(frag)
G.glUseProgram(p)
def u(key): return G.glGetUniformLocation(p,key.encode())
quad=(F*8)(-1,-1,1,-1,-1,1,1,1)
G.glEnableVertexAttribArray(0)
G.glVertexAttribPointer(0,2,0x1406,0,0,C.byref(quad))
G.glUniformMatrix2fv(u('uA'),1,0,(F*4)(1,0,0,1))
G.glUniform1f(u('uFlipY'),F(1))
G.glDisable(0x0BD0)
def read(curve=0,tag=0,faith=0,log=0):
    G.glUniform1i(u("uNaturalTable"),4)
    G.glUniform4f(u('uKncs'),F(curve),F(tag),F(0),F(faith))
    G.glUniform1f(u('testLog'),F(log))
    G.glDrawArrays(5,0,4)
    out=np.empty((32,256,4),np.uint8)
    G.glReadPixels(0,0,256,32,0x1908,0x1401,P(out.ctypes.data))
    assert G.glGetError()==0
    return out[:,:,:3].astype(int)
original=read()
assert np.array_equal(original[0,:,0],np.arange(256))
profiles=[]
for i in range(1,6):
    a=read(i)
    assert np.all(a[0,:,0]==a[0,:,1]) and np.all(a[0,:,0]==a[0,:,2])
    assert np.all(np.diff(a[0,:,0])>=0)
    assert np.array_equal(read(i,1,1),original)
    assert not np.array_equal(a,original)
    profiles.append(a.tobytes())
    print(i,'gray',a[0,::51,0],'mean abs delta',np.abs(a-original).mean().round(2))
assert len(set(profiles))==5
for i in [1,2,3]:
    assert np.max(abs(read(0,i)-original))<=1
x=np.arange(256)/255
for i in [1,2]:
    y=(np.minimum(x,.02)/.036+np.log(np.maximum(x+.016,.036)/.036))/(.02/.036+np.log(1.016/.036)) if i==1 else np.log1p(x*44)/np.log(45)
    print("log",i,abs(read(log=i)[0,:,0]-y*255).max(),read(log=i)[0,:10,0],y[:10]*255)
    assert np.max(abs(read(log=i)[0,:,0]-y*255))<=1.0
print('PASS')

# Blit a non-square JPEG tile with the actual 2D copy shader. The first row
# remains the first row when glReadPixels reads from the lower left.
p=link(copy.replace(oes,'').replace('samplerExternalOES','sampler2D').replace('mediump','highp'))
G.glUseProgram(p)
G.glUniformMatrix2fv(u('uA'),1,0,(F*4)(1,0,0,1))
G.glUniformMatrix4fv(u('uTexMat'),1,0,(F*16)(*np.eye(4).flatten()))
G.glUniform1f(u('uFlipY'),F(1))
G.glUniform1i(u('uTex'),0)
tex=I()
G.glGenTextures(1,C.byref(tex))
G.glBindTexture(0x0DE1,tex)
for param in (0x2800,0x2801): G.glTexParameteri(0x0DE1,param,0x2600)
pix=np.concatenate([original,np.full((32,256,1),255)],axis=2).astype('uint8')
G.glTexImage2D(0x0DE1,0,0x1908,256,32,0,0x1908,0x1401,P(pix.ctypes.data))
assert np.array_equal(read(),original)
for i,expected in enumerate(profiles,1):
    ref=np.frombuffer(expected,dtype=int).reshape(32,256,3)
    res=read(i)
    dif=abs(res-ref)
    y,x,_=np.unravel_index(dif.argmax(),dif.shape)
    print(i,dif.max(),dif.mean(),original[y,x],ref[y,x],res[y,x])
    assert np.abs(read(i)-np.frombuffer(expected,dtype=int).reshape(32,256,3)).max()<=1
print('2D copy, orientation, bypass, 5 SDR profiles PASS')

# Run the actual preview shader with the comparison active and then off.
# A 256-pixel framebuffer has no pixel centre inside the narrow divider.
for i in range(1,6):
    full=read(i)
    G.glUniform1f(u('uKncsSplit'),F(1))
    split=read(i)
    assert np.array_equal(split[:,:128],original[:,:128])
    assert np.array_equal(split[:,128:],full[:,128:])
    G.glUniform1f(u('uKncsSplit'),F(0))
    assert np.array_equal(read(i),full)
G.glViewport(0,0,255,32)
G.glUniform1f(u('uKncsSplit'),F(1))
assert np.all(read(1)[:,127]==245)
print('Split before/after, divider and return to full frame PASS')
G.glViewport(0,0,256,32)
im=egl('CreateImage',P,[P,P,I,P,P],d,ctx,0x30b1,tex.value,None)
p=link(copy)
G.glUseProgram(p)
G.glUniformMatrix2fv(u('uA'),1,0,(F*4)(1,0,0,1))
G.glUniformMatrix4fv(u('uTexMat'),1,0,(F*16)(*np.eye(4).flatten()))
G.glUniform1f(u('uFlipY'),F(1))
G.glUniform1i(u('uTex'),0)
t=I()
G.glGenTextures(1,C.byref(t))
G.glBindTexture(0x8D65,t)
E.eglGetProcAddress.restype=P
load=C.CFUNCTYPE(None,I,P)(E.eglGetProcAddress(b'glEGLImageTargetTexture2DOES'))
load(0x8D65,im)
assert G.glGetError()==0
assert np.array_equal(read(),original)
for i in range(1,6):
    full=read(i)
    assert np.max(abs(full-np.frombuffer(profiles[i-1],int).reshape((32,256,3))))<=1
    G.glUniform1f(u('uKncsSplit'),F(1))
    comp=read(i)
    assert np.array_equal(comp[:,:128],original[:,:128])
    assert np.array_equal(comp[:,128:],full[:,128:])
    G.glUniform1f(u('uKncsSplit'),F(0))
    assert np.array_equal(read(i),full)
print('External OES preview with EGLImage PASS')

# Compare with the 1.2 display transform measured on the same synthetic RGB patches.
patch=np.array([[121,85,66],[153,106,78],[225,171,135],[75,123,188],
                [89,149,70],[142,54,69],[244,235,220],[191,35,26]])
previous=np.array([[120,81,59],[157,105,73],[237,177,136],[61,123,204],
                   [83,154,65],[143,40,59],[247,239,224],[190,31,18]])
pix[:len(patch),:,:3]=patch[:,None,:]
G.glBindTexture(0x0DE1,tex)
G.glTexSubImage2D(0x0DE1,0,0,0,256,32,0x1908,0x1401,P(pix.ctypes.data))
assert np.array_equal(read()[:len(patch),0],patch)
current=read(1)[:len(patch),0]
print('source | 1.2 | 1.3',np.column_stack([patch,previous,current]))
# 1.3 is deliberately more restrained: skin and rich colours stay nearer the source.
for rows in (slice(0,3),slice(3,6)):
    assert abs(current[rows]-patch[rows]).mean()<abs(previous[rows]-patch[rows]).mean()
assert abs(current[-1]-patch[-1]).mean()<8
G.glUniform1f(u('uNaturalLight'),F(1))
soft=read(1)[:len(patch),0]
def chroma(a):
    return np.ptp(a,axis=1)
assert np.all(chroma(soft[:6])<=chroma(current[:6]))
assert np.max(abs((soft-current)@np.array([.2126,.7152,.0722])))<1
G.glUniform1f(u('uNaturalLight'),F(0))
assert np.array_equal(read(1)[:len(patch),0],current)
print('K-Natural colour, light response and recovery PASS')
