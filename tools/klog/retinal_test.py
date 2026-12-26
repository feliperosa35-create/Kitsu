from ctypes import *
from pathlib import Path
import sys, os
root=Path(sys.argv[1])
dll=os.add_dll_directory(str(root))
e=CDLL(str(root/'libEGL.dll'))
g=CDLL(str(root/'libGLESv2.dll'))
P=c_void_p
I=c_int
def call(n,*args):
 f=getattr(e,n); f.restype=P
 return P(f(*args))
d=call('eglGetDisplay',0)
assert e.eglInitialize(d,None,None)
config=P()
cnt=I()
def arr(*a):return (I*len(a))(*a)
assert e.eglChooseConfig(d,arr(0x3033,1,0x3040,4,0x3024,8,0x3023,8,0x3022,8,0x3038),byref(config),1,byref(cnt)) and cnt.value
ctx=call('eglCreateContext',d,config,None,arr(0x3098,2,0x3038))
surf=call('eglCreatePbufferSurface',d,config,arr(0x3057,256,0x3056,1,0x3038))
assert e.eglMakeCurrent(d,surf,surf,ctx)
source=next(Path('app/src/main/java').rglob('RetinalShader.kt')).read_text(encoding='utf8').split('"""')[1]
def shader(kind,src):
 h=g.glCreateShader(kind)
 g.glShaderSource(h,1,byref(c_char_p(src.encode())),None)
 g.glCompileShader(h)
 ok=I()
 g.glGetShaderiv(h,0x8b81,byref(ok))
 err=create_string_buffer(4096)
 g.glGetShaderInfoLog(h,4096,None,err)
 assert ok.value,err.value
 return h
shader(0x8b30,source)
print('OES shader compiled')
v=shader(0x8b31,'attribute vec2 pos; varying vec2 vUv; void main(){vUv=pos*0.5+0.5;gl_Position=vec4(pos,0.,1.);}')
f=shader(0x8b30,source.replace('texture2D(uTex, uv).rgb','vec3((gl_FragCoord.x-0.5)/255.0)'))
p=g.glCreateProgram()
g.glAttachShader(p,v); g.glAttachShader(p,f); g.glLinkProgram(p)
ok=I();g.glGetProgramiv(p,0x8b82,byref(ok)); assert ok.value
g.glUseProgram(p)
idx=g.glGetAttribLocation(p,b'pos')
g.glEnableVertexAttribArray(idx)
pts=(c_float*6)(-1,-1,3,-1,-1,3)
g.glVertexAttribPointer(idx,2,0x1406,0,0,pts)
g.glDisable(0xbd0)
g.glViewport(0,0,256,1)
styles=[(.72,.35,.18,.08,.03),(.65,.50,.28,.18,.14),(.58,.65,.35,.30,.25)]
def tune(program,i,intensity=1.,skin=.7,compare=0.):
 a,b,c,d,e=styles[i]
 g.glUniform4f(g.glGetUniformLocation(program,b'uStyle'),*map(c_float,(a,b,c,d)))
 g.glUniform4f(g.glGetUniformLocation(program,b'uTune'),*map(c_float,(intensity,e,skin,compare)))
for i in range(3):
 for mode in [0,1]:
  tune(p,i)

  g.glUniform1f(g.glGetUniformLocation(p,b'uRow'),c_float(mode))
  g.glDrawArrays(4,0,3)
  pixels=(c_ubyte*1024)()
  g.glReadPixels(0,0,256,1,0x1908,0x1401,pixels)
  ramp=pixels[::4]
  print(mode,ramp[0],ramp[128],ramp[-1],len(set(ramp)))
  assert ramp==sorted(ramp) and ramp[0]==0 and ramp[-1]==255
  assert max(max(pixels[i:i+3])-min(pixels[i:i+3]) for i in range(0,1024,4))<=1
  assert g.glGetError()==0
 

def render(program,i,**kw):
 g.glUseProgram(program)
 tune(program,i,**kw)
 g.glDrawArrays(4,0,3)
 g.glReadPixels(0,0,256,1,0x1908,0x1401,pixels)
 assert not g.glGetError()
 return bytes(pixels)
original=render(p,1,intensity=0)
assert list(original[::4])==list(range(256))
normal=render(p,1)
split=render(p,1,compare=1)
assert split[:512]==original[:512] and split[512:]==normal[512:]
assert render(p,1,compare=2)!=normal and render(p,1)==normal
print('Intensity 0, split, diagnostic and normal restoration OK')
# Synthetic chromatic strips, replacing only the OES sample.
for col in ['vec3(0.02,0.0,0.01)','vec3(0.98,0.94,0.91)','vec3(1.,0.,0.)','vec3(0.,0.,1.)']:
 frag=shader(0x8b30,source.replace('texture2D(uTex, uv).rgb',col))
 prog=g.glCreateProgram()
 g.glAttachShader(prog,v);g.glAttachShader(prog,frag);g.glLinkProgram(prog)
 g.glGetProgramiv(prog,0x8b82,byref(ok));assert ok.value
 g.glUseProgram(prog)
 tune(prog,0)
 g.glUniform1f(g.glGetUniformLocation(prog,b'uRow'),c_float(1))
 g.glDrawArrays(4,0,3)
 g.glReadPixels(0,0,256,1,0x1908,0x1401,pixels)
 rgb=pixels[:3]
 print(col,rgb)
 assert g.glGetError()==0
 if '0.02' in col: assert max(rgb)-min(rgb)<5
 if '0.98' in col: assert 0<max(rgb)-min(rgb)<18
 if '1.,0.,0.' in col: assert rgb[0]>rgb[1] and rgb[0]>rgb[2]
 if '0.,0.,1.' in col: assert rgb[2]>rgb[1] and rgb[2]>rgb[0]
t=.72
def f(x):
 u=max((x-t)/(1-t),0)
 return x+.35*(1-t)*u*u*(1-u)
assert f(0)==0 and f(1)==1
assert abs((f(t+1e-6)-f(t))/1e-6-1)<2e-6
assert all(f(i/100000)<f((i+1)/100000) for i in range(100000))
print('Shoulder OK')


for color in ['0.28,0.50,0.72','0.72,0.48,0.36']:
 fs=shader(0x8b30,source.replace('texture2D(uTex, uv).rgb','vec3('+color+')'))
 c=g.glCreateProgram()
 g.glAttachShader(c,v);g.glAttachShader(c,fs);g.glLinkProgram(c)
 g.glUseProgram(c)
 g.glUniform1f(g.glGetUniformLocation(c,b'uRow'),c_float(1))
 outputs=[tuple(render(c,i)[:3]) for i in range(3)]
 print(color,outputs)
 assert len(set(outputs))==3
 if color.startswith('0.72'):
  ref=render(c,2,intensity=0)[:3]
  def error(skin):return sum(abs(a-b) for a,b in zip(ref,render(c,2,skin=skin)[:3]))
  print('warm patch error',error(0),error(1))
  assert error(1)<error(0)

# Optional desktop MP4 round trip, independent of Android MediaCodec.
if '--mp4' in sys.argv:
 import tempfile,subprocess
 with tempfile.TemporaryDirectory() as tmp:
  for codec in ['libx264','libx265']:
   for level in range(3):
    row=render(p,level)
    path=str(Path(tmp)/'test.mp4')
    subprocess.run(['ffmpeg','-loglevel','error','-y','-f','rawvideo','-pix_fmt','rgba','-s','256x64','-r','24','-i','pipe:0','-vf','scale=out_color_matrix=bt709:out_range=tv,format=yuv420p','-c:v',codec,'-preset','ultrafast','-crf','12','-bf','0','-colorspace','bt709','-color_trc','bt709','-color_primaries','bt709','-color_range','tv',path],input=row*64*8,check=True,stderr=subprocess.PIPE)
    data=subprocess.check_output(['ffmpeg','-loglevel','error','-i',path,'-frames:v','1','-pix_fmt','yuv420p','-f','rawvideo','pipe:1'])
    gray=data[32*256+128]
    print(codec,level,'Y',gray)
    assert abs(gray-(16+row[512]*219/255))<=3
