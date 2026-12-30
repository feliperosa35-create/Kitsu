"""Optional Linux/Mesa smoke test of exported, unmodified GLES shaders and binary reloads.
Run python3 tools/filmperf/check_shared_egl.py "$KITSU_SHADER_EXPORT_DIR".
This validates host drivers only. It does not measure Android camera performance.
"""
from pathlib import Path
from ctypes import CDLL, c_uint as U, c_int as I, c_void_p as P, c_char_p as S, POINTER, byref, create_string_buffer
import sys, os
os.environ.setdefault("EGL_PLATFORM","surfaceless")
egl = CDLL("libEGL.so.1")
gl = CDLL("libGLESv2.so.2")
def f(fn, result, *args):
    fn.restype=result
    fn.argtypes=args
    return fn
def ints(*a):
    return (I*len(a))(*a)
def check(value,stage):
    if not value: raise RuntimeError(stage)

display=f(egl.eglGetDisplay,P,P)(None)
check(f(egl.eglInitialize,U,P,P,P)(display,None,None),"display")
check(f(egl.eglBindAPI,U,U)(0x30A0),"bind ES")
config=P()
n=I()
check(f(egl.eglChooseConfig,U,P,P,P,I,P)(display,ints(0x3033,1,0x3040,0x40,0x3038),byref(config),1,byref(n)) and n.value,"config")
create=f(egl.eglCreateContext,P,P,P,P,P)
make=f(egl.eglMakeCurrent,U,P,P,P,P)
parent=create(display,config,None,ints(0x3098,3,0x3038))
check(parent,"parent")
worker=create(display,config,parent,ints(0x3098,3,0x3038))
check(worker,"shared worker")
surface=f(egl.eglCreatePbufferSurface,P,P,P,P)(display,config,ints(0x3057,1,0x3056,1,0x3038))
check(surface,"pbuffer")
def activate(c):
    check(make(display,surface,surface,c),"make current")
activate(worker)
getstr=f(gl.glGetString,S,U)
print(getstr(0x1F01).decode(),getstr(0x1F02).decode())
root=Path(sys.argv[1])
def pairs():
    for fs in sorted((root/'warmup').glob("*.frag")):
        yield fs.with_suffix('.vert'),fs
    for fs in sorted(root.glob('*.frag')):
        yield root/('reference_volume.vert' if fs.name.endswith('volume.frag') else 'reference_atlas.vert'), fs

def verify(handle,path,program):
    flag=I()
    status=gl.glGetProgramiv if program else gl.glGetShaderiv
    f(status,None,U,U,P)(handle,0x8B82 if program else 0x8B81,byref(flag))
    if not flag.value:
        buff=create_string_buffer(4096)
        log=gl.glGetProgramInfoLog if program else gl.glGetShaderInfoLog
        f(log,None,U,I,P,P)(handle,len(buff),None,buff)
        raise ValueError(str(path)+" "+buff.value.decode(errors='replace'))

def check_binary(vs,fs):
    activate(worker)
    program=f(gl.glCreateProgram,U)()
    try:
        f(gl.glProgramParameteri,None,U,U,I)(program,0x8257,1)
        for kind,path in [(0x8B31,vs),(0x8B30,fs)]:
            shader=f(gl.glCreateShader,U,U)(kind)
            try:
                source=S(path.read_bytes())
                f(gl.glShaderSource,None,U,I,POINTER(S),P)(shader,1,byref(source),None)
                f(gl.glCompileShader,None,U)(shader)
                verify(shader,path,False)
                f(gl.glAttachShader,None,U,U)(program,shader)
            finally:
                f(gl.glDeleteShader,None,U)(shader)
        f(gl.glBindAttribLocation,None,U,U,S)(program,0,b'aPos')
        f(gl.glLinkProgram,None,U)(program)
        verify(program,fs,True)
        size=I()
        f(gl.glGetProgramiv,None,U,U,P)(program,0x8741,byref(size))
        check(0<size.value<=2097152,"binary size")
        data=create_string_buffer(size.value)
        written=I()
        fmt=U()
        f(gl.glGetProgramBinary,None,U,I,P,P,P)(program,len(data),byref(written),byref(fmt),data)
    finally:
        f(gl.glDeleteProgram,None,U)(program)
    activate(parent)
    reload=gl.glCreateProgram()
    try:
        f(gl.glProgramBinary,None,U,U,P,I)(reload,fmt.value,data,written.value)
        verify(reload,fs,True)
        check(f(gl.glGetAttribLocation,I,U,S)(reload,b'aPos')==0,"attribute")
        check(f(gl.glGetError,U)()==0,"GL error")
    finally:
        gl.glDeleteProgram(reload)

bad=[]
total=0
for vs,fs in pairs():
    total+=1
    try: check_binary(vs,fs)
    except (ValueError,RuntimeError) as error: bad.append((fs.name,str(error)))
make(display,None,None,None)
for ctx in [worker,parent]: f(egl.eglDestroyContext,U,P,P)(display,ctx)
f(egl.eglDestroySurface,U,P,P)(display,surface)
f(egl.eglTerminate,U,P)(display)
print(f"{total-len(bad)}/{total} compiled, linked, serialized and reloaded")
for item in bad[:5]: print(item)
if bad or total!=216: sys.exit(1)
