"""Synthetic ES3 check of monitor blit orientation and fence/PBO readback.
Run on Linux with Mesa EGL / GLES. Does not simulate camera or Android drivers.
"""
import ctypes as C
import os
import time

os.environ.setdefault("EGL_PLATFORM", "surfaceless")
E = C.CDLL("libEGL.so.1")
G = C.CDLL("libGLESv2.so.2")
I, P, F = C.c_int, C.c_void_p, C.c_float

def egl(name, typ, params, *args):
    f = getattr(E, "egl" + name)
    f.restype, f.argtypes = typ, params
    result = f(*args)
    assert result, name
    return result

d = egl("GetDisplay", P, [P], None)
egl("Initialize", I, [P,P,P], d,None,None)
cfg, count = P(), I()
attrs = (I*13)(0x3033,1,0x3040,0x40,0x3024,8,0x3023,8,0x3022,8,0x3021,8,0x3038)
egl("ChooseConfig", I, [P,P,P,I,P], d,attrs,C.byref(cfg),1,C.byref(count))
assert count.value
s = egl("CreatePbufferSurface",P,[P,P,P],d,cfg,(I*5)(0x3057,128,0x3056,64,0x3038))
c = egl("CreateContext",P,[P,P,P,P],d,cfg,None,(I*3)(0x3098,3,0x3038))
egl("MakeCurrent",I,[P,P,P,P],d,s,s,c)
G.glGetString.restype=C.c_char_p
print(G.glGetString(0x1F02).decode())
G.glMapBufferRange.restype=P
G.glMapBufferRange.argtypes=[I,C.c_ssize_t,C.c_ssize_t,I]
G.glFenceSync.restype=P
G.glClientWaitSync.argtypes=[P,I,C.c_ulonglong]
G.glDeleteSync.argtypes=[P]
G.glBufferData.argtypes=[I,C.c_ssize_t,P,I]
G.glReadPixels.argtypes=[I,I,I,I,I,I,P]
FBO, TEX, PACK = 0x8D40,0x0DE1,0x88EB
tex, fbo, pbo = I(),I(),I()
G.glGenTextures(1,C.byref(tex))
G.glBindTexture(TEX,tex)
G.glTexImage2D(TEX,0,0x8058,32,16,0,0x1908,0x1401,None)
G.glGenFramebuffers(1,C.byref(fbo))
G.glBindFramebuffer(FBO,fbo)
G.glFramebufferTexture2D(FBO,0x8CE0,TEX,tex,0)
assert G.glCheckFramebufferStatus(FBO)==0x8CD5
G.glGenBuffers(1,C.byref(pbo))
G.glBindBuffer(PACK,pbo)
G.glBufferData(PACK,32*16*4,None,0x88E1)
G.glBindBuffer(PACK,0)
for frame in range(8):
    G.glBindFramebuffer(FBO,0)
    G.glDisable(0x0C11)
    G.glClearColor(F(0),F(0),F(1),F(1))
    G.glClear(0x4000)
    G.glEnable(0x0C11)
    G.glScissor(0,32,128,32)
    G.glClearColor(F(1),F(0),F(0),F(1))
    G.glClear(0x4000)
    G.glDisable(0x0C11)
    G.glBindFramebuffer(0x8CA8,0)
    G.glBindFramebuffer(0x8CA9,fbo)
    G.glBlitFramebuffer(0,64,128,0,0,0,32,16,0x4000,0x2601)
    G.glBindFramebuffer(FBO,fbo)
    G.glBindBuffer(PACK,pbo)
    G.glReadPixels(0,0,32,16,0x1908,0x1401,None)
    sync=G.glFenceSync(0x9117,0)
    assert sync and G.glGetError()==0
    G.glBindBuffer(PACK,0)
    G.glBindFramebuffer(FBO,0)
    egl("SwapBuffers",I,[P,P],d,s)
    G.glFlush()  # ensure progress in a headless pbuffer
    for i in range(200):
        status=G.glClientWaitSync(sync,0,0)
        if status in (0x911A,0x911C): break
        assert status==0x911B
        time.sleep(.001)
    else: raise AssertionError("fence timeout")
    G.glBindBuffer(PACK,pbo)
    data=G.glMapBufferRange(PACK,0,32*16*4,1)
    assert data
    # The top half of the displayed frame is first in Bitmap order.
    assert C.string_at(data,32*16*4)==bytes([255,0,0,255])*(32*8)+bytes([0,0,255,255])*(32*8)
    assert G.glUnmapBuffer(PACK)
    G.glBindBuffer(PACK,0)
    G.glDeleteSync(sync)
    assert G.glGetError()==0
print("PASS: 8 frames; downsampled, vertically corrected, zero-timeout fence polling, exact RGBA data")
