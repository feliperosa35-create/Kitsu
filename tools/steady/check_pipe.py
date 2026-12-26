from ctypes import *
from pathlib import Path
import os
d=Path(os.environ['ANDROID_HOME'])/'emulator/lib64/gles_swiftshader'
lib=os.add_dll_directory(str(d))
g=WinDLL(str(d/'libGLESv2.dll'))
e=WinDLL(str(d/'libEGL.dll'))
P=c_void_p
I=c_int
def ptr(fn,*args):
 fn.restype=P
 v=fn(*args)
 assert v, hex(e.eglGetError())
 return P(v)
def attr(*a):return (I*(len(a)+1))(*a,0x3038)
display=ptr(e.eglGetDisplay,None)
assert e.eglInitialize(display,None,None)
cfg=P()
count=I()
assert e.eglChooseConfig(display,attr(0x3033,1,0x3040,4),byref(cfg),1,byref(count)) and count.value
surf=ptr(e.eglCreatePbufferSurface,display,cfg,attr(0x3057,8,0x3056,8))
ctx=ptr(e.eglCreateContext,display,cfg,None,attr(0x3098,3))
assert e.eglMakeCurrent(display,surf,surf,ctx)
def shader(typ,source):
 sh=g.glCreateShader(typ)
 b=c_char_p(source.encode())
 g.glShaderSource(sh,1,byref(b),None)
 g.glCompileShader(sh)
 ok=I()
 g.glGetShaderiv(sh,0x8b81,byref(ok))
 buf=create_string_buffer(4096)
 g.glGetShaderInfoLog(sh,4096,None,buf)
 assert ok.value,buf.value
 return sh
s=next(Path('app/src').rglob('FilmShader.kt')).read_text(encoding='utf8').split('"""')
vert=shader(0x8b31,s[1])
for n in [2,3,4,5,20,21,22]:
 ext=n!=20
 head=('#extension GL_OES_EGL_image_external : require\n' if ext else '')+f'precision highp float;\n#define NTAPS {n}\n#define STAPS {min(n,6)}\n#define SAMPLER '+('samplerExternalOES' if ext else 'sampler2D')+'\n'
 frag=shader(0x8b30, s[3].replace('#extension GL_OES_EGL_image_external : require','').replace('samplerExternalOES','sampler2D').replace('mediump','highp') if n==21 else next(Path('app/src').rglob("Steady.kt")).read_text('utf8').split('"""')[1] if n==22 else head+s[5])
 p=g.glCreateProgram()
 g.glAttachShader(p,vert)
 g.glAttachShader(p,frag)
 g.glLinkProgram(p)
 ok=I()
 g.glGetProgramiv(p,0x8b82,byref(ok))
 buf=create_string_buffer(4096)
 g.glGetProgramInfoLog(p,4096,None,buf)
 assert ok.value,buf.value
 print('GLSL OK',n)

g.glGetString.restype=c_char_p
print(g.glGetString(0x1F02))
from time import sleep
g.glMapBufferRange.restype=P
g.glFenceSync.restype=P
g.glClientWaitSync.argtypes=[P,I,c_ulonglong]
g.glDeleteSync.argtypes=[P]
F=0x8D40
B=0x88EB
T=0x0DE1
N=90*160*4
fb=(I*3)()
tex=(I*3)()
pbo=(I*2)()
g.glGenFramebuffers(3,fb)
g.glGenTextures(3,tex)
g.glGenBuffers(2,pbo)
for i in range(3):
 g.glBindTexture(T,tex[i])
 g.glTexStorage2D(T,1,0x8058,1920 if i<2 else 90,1080 if i<2 else 160)
 g.glBindFramebuffer(F,fb[i])
 g.glFramebufferTexture2D(F,0x8CE0,T,tex[i],0)
 assert g.glCheckFramebufferStatus(F)==0x8CD5
 if i<2:
  g.glBindBuffer(B,pbo[i])
  g.glBufferData(B,N,None,0x88E1)
  g.glBindBuffer(B,0)
assert g.glGetError()==0
fence=[None,None]
def paint(i,frame):
 g.glBindFramebuffer(F,fb[i])
 g.glClearColor(c_float(frame/255),c_float(0.),c_float(0.),c_float(1.))
 g.glClear(0x4000)
def check(frame):
 i=frame%2
 status=g.glClientWaitSync(fence[i],0,0)
 assert status in [0x911A,0x911C],hex(status)
 g.glDeleteSync(fence[i])
 g.glBindBuffer(B,pbo[i])
 ptr=g.glMapBufferRange(B,0,N,1)
 assert ptr and string_at(ptr,N)==bytes([frame,0,0,255])*14400
 assert g.glUnmapBuffer(B)
 g.glBindBuffer(B,0)
 g.glBindFramebuffer(F,fb[i])
 out=create_string_buffer(4)
 g.glReadPixels(0,0,1,1,0x1908,0x1401,out)
 assert out.raw==bytes([frame,0,0,255])
 assert g.glGetError()==0
for count in [1,2,3,60]:
 for n in range(count):
  i=n%2
  paint(2,n)
  g.glBindBuffer(B,pbo[i])
  g.glReadPixels(0,0,90,160,0x1908,0x1401,None)
  fence[i]=g.glFenceSync(0x9117,0)
  g.glBindBuffer(B,0)
  paint(i,n)
  g.glFlush()
  if n:check(n-1)
 check(count-1)
 print(count,'frames matched, final frame included')
# Optional regression input from tools/steady/replay.rs. Match each byte across alternating slots.
if os.environ.get('STEADY_INPUT'):
 root=Path(os.environ['STEADY_INPUT'])
 for label in ('near','far','check'):
  count=len((root/(label+'.txt')).read_text().split())
  frames=[]
  for n in range(count):
   y=(root/f'{label}{n}.y').read_bytes()
   assert len(y)==14400
   rgba=bytearray(N)
   rgba[0::4]=rgba[1::4]=rgba[2::4]=y
   rgba[3::4]=b'\xff'*14400
   frames.append(bytes(rgba))
  def consume(n):
   i=n%2
   status=g.glClientWaitSync(fence[i],0,0)
   assert status in [0x911A,0x911C],hex(status)
   g.glDeleteSync(fence[i])
   g.glBindBuffer(B,pbo[i])
   ptr=g.glMapBufferRange(B,0,N,1)
   assert ptr and string_at(ptr,N)==frames[n]
   assert g.glUnmapBuffer(B)
   g.glBindBuffer(B,0)
   g.glBindFramebuffer(F,fb[i])
   output=create_string_buffer(N)
   g.glReadPixels(0,0,90,160,0x1908,0x1401,output)
   assert output.raw==frames[n]
   assert g.glGetError()==0
  for n,data in enumerate(frames):
   i=n%2
   g.glBindTexture(T,tex[2])
   g.glTexSubImage2D(T,0,0,0,90,160,0x1908,0x1401,c_char_p(data))
   g.glBindFramebuffer(F,fb[2])
   g.glBindBuffer(B,pbo[i])
   g.glReadPixels(0,0,90,160,0x1908,0x1401,None)
   fence[i]=g.glFenceSync(0x9117,0)
   g.glBindBuffer(B,0)
   g.glBindTexture(T,tex[i])
   g.glCopyTexSubImage2D(T,0,0,0,0,0,90,160)
   g.glFlush()
   if n:consume(n-1)
  consume(count-1)
  print(label,count,'pairs verified')

