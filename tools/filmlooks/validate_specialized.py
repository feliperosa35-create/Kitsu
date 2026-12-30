#!/usr/bin/env python3
"""Compile/link exact exported Kotlin GLSL and compare synthetic 2D raster outputs.
Linux EGL/GLES software or hardware driver. No real camera/Android performance claims.
"""
import argparse, ctypes as C, ctypes.util, csv, os
from pathlib import Path
p=argparse.ArgumentParser()
p.add_argument("directory",type=Path,help="Directory exported by FilmSpecializationTest")
a=p.parse_args()
os.environ.setdefault("EGL_PLATFORM","surfaceless")
egl=C.CDLL(ctypes.util.find_library("EGL"));gl=C.CDLL(ctypes.util.find_library("GLESv2"))
I,U,P,F=C.c_int,C.c_uint,C.c_void_p,C.c_float
def fn(lib,name,result,*args):
    f=getattr(lib,name);f.restype=result;f.argtypes=args;return f
def g(name,result,*args):return fn(gl,"gl"+name,result,*args)
def e(name,result,*args):return fn(egl,"egl"+name,result,*args)
def attrs(*v):return (I*len(v))(*v)
W,H=64,48
display=e("GetDisplay",P,P)(None)
major,minor,num=I(),I(),I()
assert e("Initialize",U,P,C.POINTER(I),C.POINTER(I))(display,C.byref(major),C.byref(minor))
assert e("BindAPI",U,U)(0x30A0)
config=P()
assert e("ChooseConfig",U,P,C.POINTER(I),C.POINTER(P),I,C.POINTER(I))(display,attrs(0x3033,1,0x3040,0x40,0x3024,8,0x3023,8,0x3022,8,0x3021,8,0x3038),C.byref(config),1,C.byref(num)) and num.value
surface=e("CreatePbufferSurface",P,P,P,C.POINTER(I))(display,config,attrs(0x3057,W,0x3056,H,0x3038))
ctx=e("CreateContext",P,P,P,P,C.POINTER(I))(display,config,None,attrs(0x3098,3,0x3038))
assert surface and ctx and e("MakeCurrent",U,P,P,P,P)(display,surface,surface,ctx)
get_string=g("GetString",C.c_char_p,U);print(get_string(0x1F02).decode(),get_string(0x1F01).decode())
extensions=get_string(0x1F03).decode()
create_shader=g("CreateShader",U,U);shader_source=g("ShaderSource",None,U,I,C.POINTER(C.c_char_p),C.POINTER(I))
compile_shader=g("CompileShader",None,U);shader_iv=g("GetShaderiv",None,U,U,C.POINTER(I));shader_log=g("GetShaderInfoLog",None,U,I,C.POINTER(I),P)
create_program=g("CreateProgram",U);attach=g("AttachShader",None,U,U);link=g("LinkProgram",None,U)
program_iv=g("GetProgramiv",None,U,U,C.POINTER(I));program_log=g("GetProgramInfoLog",None,U,I,C.POINTER(I),P)
delete_shader=g("DeleteShader",None,U);delete_program=g("DeleteProgram",None,U)
bind_attribute=g("BindAttribLocation",None,U,U,C.c_char_p)
use=g("UseProgram",None,U);uniform=g("GetUniformLocation",I,U,C.c_char_p)
u1=g("Uniform1f",None,I,F);u1i=g("Uniform1i",None,I,I);u2=g("Uniform2f",None,I,F,F);u3=g("Uniform3f",None,I,F,F,F);u4=g("Uniform4f",None,I,F,F,F,F)
um2=g("UniformMatrix2fv",None,I,I,U,C.POINTER(F));um4=g("UniformMatrix4fv",None,I,I,U,C.POINTER(F))
gen_tex=g("GenTextures",None,I,C.POINTER(U));bind_tex=g("BindTexture",None,U,U);active=g("ActiveTexture",None,U)
param=g("TexParameteri",None,U,U,I);image2d=g("TexImage2D",None,U,I,I,I,I,I,U,U,P)
image3d=g("TexImage3D",None,U,I,I,I,I,I,I,U,U,P)
gen_buf=g("GenBuffers",None,I,C.POINTER(U));bind_buf=g("BindBuffer",None,U,U)
data_buf=g("BufferData",None,U,C.c_ssize_t,P,U);block_index=g("GetUniformBlockIndex",U,U,C.c_char_p)
block_binding=g("UniformBlockBinding",None,U,U,U);bind_base=g("BindBufferBase",None,U,U,U)
enable=g("EnableVertexAttribArray",None,U);disable=g("DisableVertexAttribArray",None,U)
pointer=g("VertexAttribPointer",None,U,I,U,U,I,P);viewport=g("Viewport",None,I,I,I,I);draw=g("DrawArrays",None,U,I,I)
read=g("ReadPixels",None,I,I,I,I,U,U,P);error=g("GetError",U);g("Disable",None,U)(0x0BD0)
def shader(text,kind):
    sh=create_shader(kind);code=C.c_char_p(text.encode())
    shader_source(sh,1,C.byref(code),None);compile_shader(sh);ok=I();shader_iv(sh,0x8B81,C.byref(ok))
    if not ok.value:
        msg=C.create_string_buffer(65536);shader_log(sh,len(msg),None,msg);raise RuntimeError(msg.value.decode())
    return sh
def program(vs,fs):
    p=create_program();v=shader(vs,0x8B31);f=shader(fs,0x8B30)
    attach(p,v);attach(p,f);bind_attribute(p,0,b"aPos");link(p);ok=I();program_iv(p,0x8B82,C.byref(ok))
    if not ok.value:
        msg=C.create_string_buffer(65536);program_log(p,len(msg),None,msg);raise RuntimeError(msg.value.decode())
    delete_shader(v);delete_shader(f);return p
def tex(unit,w,h,values,linear=True,repeat=False,depth=0):
    t=U();gen_tex(1,C.byref(t));active(0x84C0+unit);target=0x806F if depth else 0x0DE1;bind_tex(target,t)
    for name,val in ((0x2801,0x2601 if linear else 0x2600),(0x2800,0x2601 if linear else 0x2600),(0x2802,0x2901 if repeat else 0x812F),(0x2803,0x2901 if repeat else 0x812F)):param(target,name,val)
    raw=(C.c_ubyte*len(values))(*values)
    if depth:
        param(target,0x8072,0x812F);image3d(target,0,0x8058,w,h,depth,0,0x1908,0x1401,C.cast(raw,P))
    else:image2d(target,0,0x8058,w,h,0,0x1908,0x1401,C.cast(raw,P))
    assert error()==0
    return t
def flat(w,h,f):return [v for y in range(h) for x in range(w) for v in f(x,y)]
def q(x):return int(max(0,min(255,round(x))))
tex(0,W,H,flat(W,H,lambda x,y:(q(x*255/(W-1)),q(y*255/(H-1)),(x*5+y*9)%256,255)))
tex(1,8,8,flat(8,8,lambda x,y:(24,18,9,180 if (x+y)%3==0 else 0)))
tex(4,32,24,flat(32,24,lambda x,y:((v:=round(65535*(.12+.72*(x+y)/54)))>>8,v&255,0,255)))
tex(5,64,64,flat(64,64,lambda x,y:((v:=(x*79+y*41+x*y*17)%256),v,v,255)),False,True)
tex(6,512,256,flat(512,256,lambda x,y:((x*29+y*37+x*y*3)%256,(v:=round(65535*(x/511)**2))>>8,v&255,255)))
tex(7,32,24,flat(32,24,lambda x,y:(q(x*5),q(y*5),q((x+y)*2),q((x+y)*4))))
luts={}
for n in [33,49]:
    def col(r,g,b):
        return (q(255*(r/(n-1))**.94),q(255*(g/(n-1))**1.03),q(255*(b/(n-1))**1.06),255)
    luts[n,False]=tex(3,n*n,n,[v for g0 in range(n) for b in range(n) for r in range(n) for v in col(r,g0,b)])
    luts[n,True]=tex(3,n,n,[v for b in range(n) for g0 in range(n) for r in range(n) for v in col(r,g0,b)],depth=n)
buf=U();gen_buf(1,C.byref(buf))
quad=(F*8)(-1,-1,1,-1,-1,1,1,1)
identity=(F*16)(1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1)
def yes(r,k):return r[k].lower()=="true"
def raster(p,r,turn,intensity):
    use(p);loc=lambda k:uniform(p,k.encode())
    n=49 if yes(r,"quality") else 33;vol=yes(r,"volume")
    active(0x84C0+3);bind_tex(0x806F if vol else 0x0DE1,luts[n,vol]);active(0x84C0)
    for key,unit in {"uTex":0,"uStamp":1,"uBaked":3,"uClarityTable":4,"uBlueNoise":5,"uFinishTable":6,"uGlow":7}.items():u1i(loc(key),unit)
    if vol:
        block=(F*8)(W/H,intensity,17,.043,1.25,1.0,0,0)
        bi=block_index(p,b"FilmBlock")
        assert bi!=0xffffffff
        bind_buf(0x8A11,buf);data_buf(0x8A11,C.sizeof(block),C.cast(block,P),0x88E8)
        block_binding(p,bi,0);bind_base(0x8A11,0,buf);bind_buf(0x8A11,0)
    else:
        for key,v in {"uAspect":W/H,"uIntensity":intensity,"uSeed":17,"uGrain":.043,"uGrainSize":1.25,"uGrainRes":1}.items():u1(loc(key),v)
    for key,v in {"uCrop":1.0,"uFlipY":1.0,"uSrcAspect":W/H,"uCardK":.82,
                  "uFrameType":int(r["frame"]),"uTurn":turn,"uVig":.20 if yes(r,"lens") else 0,
                  "uDist":.085 if yes(r,"lens") else 0,"uStampOn":1 if yes(r,"lens") else 0,
                  "uFinishReady":yes(r,"finish_ready"),"uBlueReady":yes(r,"blue_ready"),
                  "uGlowReady":yes(r,"glow_ready"),"uClarityReady":yes(r,"clarity_ready")}.items():u1(loc(key),float(v))
    u4(loc("uWin"),.05,.20,.9,.70);u4(loc("uStampRect"),.70,.20,.16,.10)
    u2(loc("uOptics"),.18 if yes(r,"optical") else 0,.12 if yes(r,"optical") else 0)
    u3(loc("uHalColor"),1,.22,.09)
    u2(loc("uLocal"),.23 if yes(r,"detail") else 0,.012 if yes(r,"wide") else .0026)
    um2(loc("uA"),1,0,(F*4)(1,0,0,1));um4(loc("uTexMat"),1,0,identity)
    viewport(0,0,W,H);enable(0);pointer(0,2,0x1406,0,0,C.cast(quad,P));draw(5,0,4);disable(0)
    arr=(C.c_ubyte*(W*H*4))();read(0,0,W,H,0x1908,0x1401,C.cast(arr,P))
    assert error()==0, r
    return bytes(arr)
rows=list(csv.DictReader((a.directory/"pares.csv").open()))
compiled=0;pixels=0;worst=0;worst16=0;mean16=0
for r in rows:
    vol=yes(r,"volume")
    if yes(r,"external") and ("GL_OES_EGL_image_external_essl3" if vol else "GL_OES_EGL_image_external") not in extensions:
        print("SKIP OES extension missing",r["reference"]);continue
    vs=(a.directory/("reference_volume.vert" if vol else "reference_atlas.vert")).read_text()
    programs=[program(vs,(a.directory/r[name]).read_text()) for name in ["reference","specialized","fp16"]]
    compiled+=3
    if not yes(r,"external"):
        for turn,intensity in [(0,.8),(1,1.0),(2,0.0),(3,.65)]:
            ref,optimized,fp16=[raster(p,r,turn,intensity) for p in programs]
            assert len(set(ref))>10 and min(ref[3::4])==255
            d=max(abs(x-y) for x,y in zip(ref,optimized))
            f=max(abs(x-y) for x,y in zip(ref,fp16))
            m=sum(abs(x-y) for x,y in zip(ref,fp16))/len(ref)
            assert d<=1,(r,turn,intensity,d)
            assert f<=2,(r,turn,intensity,f)
            worst=max(worst,d);worst16=max(worst16,f);mean16=max(mean16,m);pixels+=W*H
        print("PIXEL PASS",r["scenario"],"volume" if vol else "atlas")
    else:print("LINK PASS OES",r["scenario"],"volume" if vol else "atlas")
    for p0 in programs:delete_program(p0)
print(f"VALIDATION PASS programs={compiled} compared_pixels={pixels} max_spec_8bit_delta={worst} max_fp16_8bit_delta={worst16} max_frame_mean_fp16_delta={mean16:.4f}")
