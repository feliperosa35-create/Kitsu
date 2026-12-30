#!/usr/bin/env python3
"""Compile/link the actual GLSL ES strings from Kotlin on an EGL GLES2 pbuffer.
Linux + Mesa/driver EGL required. This is not a substitute for Android/device tests.
"""
import argparse
import ctypes as C
import ctypes.util
import itertools
import os
from pathlib import Path
import re

parser=argparse.ArgumentParser()
parser.add_argument("--export-dir",type=Path,help="Also export exact validated GLSL sources; does not invoke Malioc.")
args=parser.parse_args()
if args.export_dir: args.export_dir.mkdir(parents=True,exist_ok=True)
os.environ.setdefault("EGL_PLATFORM", "surfaceless")
ROOT = Path(__file__).resolve().parents[2] / "app/src/main/java/com/example/procam"
egl = C.CDLL(ctypes.util.find_library("EGL"))
gl = C.CDLL(ctypes.util.find_library("GLESv2"))
P = C.c_void_p
I = C.c_int
U = C.c_uint

def fn(lib, name, result, *args):
    f = getattr(lib, name)
    f.restype, f.argtypes = result, args
    return f

def attrs(*values):
    return (I * len(values))(*values)

display = fn(egl, "eglGetDisplay", P, P)(None)
major, minor, num = I(), I(), I()
assert fn(egl, "eglInitialize", U, P, C.POINTER(I), C.POINTER(I))(display, C.byref(major), C.byref(minor))
assert fn(egl, "eglBindAPI", U, U)(0x30A0)
config = P()
assert fn(egl, "eglChooseConfig", U, P, C.POINTER(I), C.POINTER(P), I, C.POINTER(I))(
    display, attrs(0x3033,1,0x3040,0x40,0x3024,8,0x3023,8,0x3022,8,0x3038), C.byref(config),1,C.byref(num)) and num.value
surf = fn(egl, "eglCreatePbufferSurface", P, P,P,C.POINTER(I))(display,config,attrs(0x3057,16,0x3056,16,0x3038))
ctx = fn(egl, "eglCreateContext", P, P,P,P,C.POINTER(I))(display,config,None,attrs(0x3098,3,0x3038))
assert surf and ctx and fn(egl,"eglMakeCurrent",U,P,P,P,P)(display,surf,surf,ctx)
get_string = fn(gl,"glGetString",C.c_char_p,U)
print(get_string(0x1F02).decode(),get_string(0x1F01).decode())
external_ok = b"GL_OES_EGL_image_external" in get_string(0x1F03)
external3_ok = b"GL_OES_EGL_image_external_essl3" in get_string(0x1F03)
create_shader = fn(gl,"glCreateShader",U,U)
source_shader = fn(gl,"glShaderSource",None,U,I,C.POINTER(C.c_char_p),C.POINTER(I))
compile_shader = fn(gl,"glCompileShader",None,U)
get_shader = fn(gl,"glGetShaderiv",None,U,U,C.POINTER(I))
shader_log = fn(gl,"glGetShaderInfoLog",None,U,I,C.POINTER(I),P)
create_program = fn(gl,"glCreateProgram",U)
attach = fn(gl,"glAttachShader",None,U,U)
link = fn(gl,"glLinkProgram",None,U)
get_program = fn(gl,"glGetProgramiv",None,U,U,C.POINTER(I))
program_log = fn(gl,"glGetProgramInfoLog",None,U,I,C.POINTER(I),P)
delete_shader=fn(gl,"glDeleteShader",None,U)
delete_program=fn(gl,"glDeleteProgram",None,U)

def compile_one(code, typ):
    shader = create_shader(typ)
    encoded = C.c_char_p(code.encode())
    source_shader(shader,1,C.byref(encoded),None)
    compile_shader(shader)
    ok = I()
    get_shader(shader,0x8B81,C.byref(ok))
    if not ok.value:
        log = C.create_string_buffer(65536)
        shader_log(shader,len(log),None,log)
        raise RuntimeError(log.value.decode())
    return shader

def verify(label, vs, fs):
    v=compile_one(vs,0x8B31)
    f=compile_one(fs,0x8B30)
    program=create_program()
    attach(program,v);attach(program,f);link(program)
    ok=I();get_program(program,0x8B82,C.byref(ok))
    if not ok.value:
        log=C.create_string_buffer(65536)
        program_log(program,len(log),None,log)
        raise RuntimeError(label+": "+log.value.decode())
    delete_program(program);delete_shader(v);delete_shader(f)
    if args.export_dir:
        basename=re.sub(r"[^A-Za-z0-9_.-]+","_",label)
        (args.export_dir/(basename+".vert")).write_text(vs)
        (args.export_dir/(basename+".frag")).write_text(fs)
    print("PASS",label)

def extract(path, name):
    return re.search(r"\b"+name+r'\s*=\s*(?:BASE\s*\+\s*)?"""(.*?)"""',path,re.S).group(1)

full=(ROOT/"FilmShader.kt").read_text()
direct=(ROOT/"DirectLut.kt").read_text()
kncs=(ROOT/"Kncs.kt").read_text()
kn=extract(kncs,"BASE")+extract(kncs,"DISPLAY")
body=extract(full,"BODY")
vs=extract(full,"VERTEX")
frame_fns=body[body.index("float hash12"):body.index("float hash11")]+body[body.index("// ---------- molduras"):body.index("void main()")]
for external in (False,True) if external_ok else (False,):
    ext="#extension GL_OES_EGL_image_external : require\n" if external else ""
    sampler="samplerExternalOES" if external else "sampler2D"
    for lite,live in itertools.product((False,True),repeat=2):
        head=ext+"precision highp float;\n#define NTAPS 4\n#define STAPS 4\n#define SAMPLER "+sampler+"\n"
        head+=("#define LITE 1\n" if lite else "")+("#define LIVE_LUT 1\n" if live else "")
        verify(f"full external={external} lite={lite} live={live}",vs,head+kn+body)
    for quality,lens,frame in itertools.product((False,True),repeat=3):
        combos=itertools.product((False,True),repeat=3) if quality else [(False,False,g) for g in (False,True)]
        for optical,detail,grain in combos:
            for mixed in (False,True):
                head=ext+"#define INPUT "+sampler+"\n"
                head+=("#define LENS 1\n" if lens else "")+("#define QUALITY_LUT 1\n" if quality else "#define LIGHT_GRAIN 1\n")
                head+="#define LUT_EDGE "+("49.0" if quality else "33.0")+"\n"
                head+=("#define OPTICAL 1\n" if optical else "")+("#define DETAIL 1\n" if detail else "")+("#define GRAIN 1\n" if grain else "")
                head+="#define COLORP "+("mediump" if mixed else "highp")+"\n"
                if frame:head+="#define FRAME 1\nprecision highp float;\n"+frame_fns
                verify(f"direct external={external} Q={quality} lens={lens} frame={frame} optics={optical} detail={detail} grain={grain} mixed={mixed}",extract(direct,"VERTEX"),head+extract(direct,"BODY"))
                if not external or external3_ok:
                    # Versioned source generation mirrors DirectLut.fragment()/vertex3d().
                    h3,b3=(head.split("#define FRAME 1",1)+[""])[:2] if frame else (head,"")
                    if frame:b3="#define FRAME 1"+b3
                    if external:h3=h3.replace("GL_OES_EGL_image_external ","GL_OES_EGL_image_external_essl3 ")
                    f3="#version 300 es\n#define VOLUME_LUT 1\n"+h3+"precision highp float;\nout highp vec4 filmColor;\n"+(b3+extract(direct,"BODY")).replace("varying ","in ").replace("texture2D(","texture(").replace("gl_FragColor","filmColor")
                    v3="#version 300 es\n"+extract(direct,"VERTEX").replace("attribute ","in ").replace("varying ","out ")
                    verify(f"volume external={external} Q={quality} lens={lens} frame={frame} optics={optical} detail={detail} grain={grain} mixed={mixed}",v3,f3)
glow=(ROOT/"FilmGlow.kt").read_text()
for external in (False,True) if external_ok else (False,):
    head="#extension GL_OES_EGL_image_external : require\n#define INPUT samplerExternalOES\n" if external else "#define INPUT sampler2D\n"
    verify(f"glow external={external}",extract(glow,"VERTEX"),head+extract(glow,"FRAGMENT"))
    verify(f"clarity external={external}",extract(glow,"VERTEX"),head+"#define CLARITY 1\n"+extract(glow,"FRAGMENT"))
verify("shared frame copy",vs,extract((ROOT/"FilmSharedFrame.kt").read_text(),"FRAGMENT"))
compute_sources={}
for external,clarity,group in itertools.product((False,True),(False,True),(8,16)):
    sampler="samplerExternalOES" if external else "sampler2D"
    cs=extract(glow,"FRAGMENT").replace("varying highp vec2 vPos;","").replace("uniform INPUT uTex;","uniform highp "+sampler+" uTex;").replace("texture2D(","TEX(")
    cs=cs.replace("void main() {","void main() {\n    ivec2 pixel=ivec2(gl_GlobalInvocationID.xy);\n    ivec2 size=imageSize(uOut);\n    if(any(greaterThanEqual(pixel,size))) return;\n    vec2 vPos=(vec2(pixel)+0.5)/vec2(size);")
    cs=re.sub(r"gl_FragColor = (.*);",r"imageStore(uOut,pixel,\1);",cs)
    cs="#version 310 es\n"+("#extension GL_OES_EGL_image_external_essl3 : require\n" if external else "")+("#define CLARITY 1\n" if clarity else "")+"precision highp float;\nlayout(local_size_x="+str(group)+",local_size_y=8) in;\nlayout(rgba8,binding=0) writeonly uniform highp image2D uOut;\n"+("#define TEX(s,p) texture(s,p)\n" if external else "#define TEX(s,p) textureLod(s,p,0.0)\n")+cs
    label=f"compute_external_{external}_clarity_{clarity}_{group}x8"
    if args.export_dir:(args.export_dir/(label+".comp")).write_text(cs)
    try:
        shader=compile_one(cs,0x91B9);program=create_program();attach(program,shader);link(program)
        ok=I();get_program(program,0x8B82,C.byref(ok))
        if not ok.value:
            log=C.create_string_buffer(65536);program_log(program,len(log),None,log);raise RuntimeError(log.value.decode())
        delete_program(program);delete_shader(shader)
        compute_sources[external,clarity,group]=cs
        print("PASS",label)
    except RuntimeError as ex:
        if not external:raise
        print("OPTIONAL OES COMPUTE REJECTED (runtime uses fragment)",label,str(ex).replace("\n"," "))
for edge in (33,49):
    verify(f"bake {edge}",vs,f"#define BAKE_LUT 1\n#define LUT_EDGE {edge}.0\nprecision highp float;\n#define NTAPS 2\n#define STAPS 2\n#define SAMPLER sampler2D\n"+kn+body)
print("All GLSL variants compiled and linked." if external_ok else "All sampler2D GLSL variants compiled and linked; OES not available.")

# Real Mesa GPU-side copies and trilinear sampling; no Android driver/runtime claim.
# Render 256 deterministic, varying RGB coordinates into the EGL pbuffer.
gen_tex=fn(gl,"glGenTextures",None,I,C.POINTER(U))
bind_tex=fn(gl,"glBindTexture",None,U,U)
tex_param=fn(gl,"glTexParameteri",None,U,U,I)
tex_image_2d=fn(gl,"glTexImage2D",None,U,I,I,I,I,I,U,U,P)
tex_storage_3d=fn(gl,"glTexStorage3D",None,U,I,U,I,I,I)
copy_slice=fn(gl,"glCopyTexSubImage3D",None,U,I,I,I,I,I,I,I,I)
gen_fbo=fn(gl,"glGenFramebuffers",None,I,C.POINTER(U))
bind_fbo=fn(gl,"glBindFramebuffer",None,U,U)
attach_tex=fn(gl,"glFramebufferTexture2D",None,U,U,U,U,I)
fbo_status=fn(gl,"glCheckFramebufferStatus",U,U)
get_error=fn(gl,"glGetError",U)
read=fn(gl,"glReadPixels",None,I,I,I,I,U,U,P)
use=fn(gl,"glUseProgram",None,U)
viewport=fn(gl,"glViewport",None,I,I,I,I)
draw=fn(gl,"glDrawArrays",None,U,I,I)
disable=fn(gl,"glDisable",None,U)
delete_tex=fn(gl,"glDeleteTextures",None,I,C.POINTER(U))
delete_fbo=fn(gl,"glDeleteFramebuffers",None,I,C.POINTER(U))
test_vs="""#version 300 es
out highp vec2 uv;
void main(){vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));uv=p;gl_Position=vec4(p*2.0-1.0,0.0,1.0);}
"""
def sample_volume(use_volume,n):
    src="""#version 300 es
precision highp float;
in vec2 uv;
out vec4 color;
uniform highp SAMPLER bake;
void main(){
vec3 rgb=vec3(uv,fract(uv.x*7.31+uv.y*3.11));
float n=EDGE;
vec3 p=clamp(rgb,0.0,1.0)*(n-1.0);
CODE
}"""
    code="color=texture(bake,(p+0.5)/n);" if use_volume else """float b=min(floor(p.b),n-2.0);
vec2 xy=(vec2(b*n+p.r,p.g)+0.5)/vec2(n*n,n);
color=mix(texture(bake,xy),texture(bake,xy+vec2(1.0/n,0.0)),p.b-b);"""
    src=src.replace("SAMPLER","sampler3D" if use_volume else "sampler2D").replace("EDGE",str(n)+".0").replace("CODE",code)
    v=compile_one(test_vs,0x8B31);f=compile_one(src,0x8B30)
    p=create_program();attach(p,v);attach(p,f);link(p)
    ok=I();get_program(p,0x8B82,C.byref(ok));assert ok.value
    use(p);viewport(0,0,16,16);draw(4,0,3)
    out=(C.c_ubyte*(16*16*4))();read(0,0,16,16,0x1908,0x1401,C.cast(out,P))
    assert get_error()==0
    delete_program(p);delete_shader(v);delete_shader(f)
    return list(out)
disable(0x0BD0) # GL_DITHER
for half in (False,True):
    n=5; data=[]
    for g in range(n):
        for b in range(n):
            for r in range(n):
                data.extend(((r*r+2*g+b)/28,(g*g+3*b+r)/32,(b*b+2*r+g)/28,1.0))
    atlas=U();volume=U();fb=U()
    gen_tex(1,C.byref(atlas));bind_tex(0x0DE1,atlas)
    raw=(C.c_float*len(data))(*data) if half else (C.c_ubyte*len(data))(*(round(x*255) for x in data))
    fmt=0x881A if half else 0x8058
    tex_image_2d(0x0DE1,0,fmt,n*n,n,0,0x1908,0x1406 if half else 0x1401,C.cast(raw,P))
    for name,val in ((0x2801,0x2601),(0x2800,0x2601),(0x2802,0x812F),(0x2803,0x812F)):tex_param(0x0DE1,name,val)
    gen_fbo(1,C.byref(fb));bind_fbo(0x8D40,fb);attach_tex(0x8D40,0x8CE0,0x0DE1,atlas,0)
    assert fbo_status(0x8D40)==0x8CD5
    gen_tex(1,C.byref(volume));bind_tex(0x806F,volume);tex_storage_3d(0x806F,1,fmt,n,n,n)
    for name,val in ((0x2801,0x2601),(0x2800,0x2601),(0x2802,0x812F),(0x2803,0x812F),(0x8072,0x812F)):tex_param(0x806F,name,val)
    for z in range(n):copy_slice(0x806F,0,0,0,z,z*n,0,n,n)
    assert get_error()==0,"GPU slice copy failed"
    bind_fbo(0x8D40,0)
    a=sample_volume(False,n);b=sample_volume(True,n)
    assert any(a[i]!=a[0] for i in range(0,len(a),4)) and min(a[3::4])==255 and min(b[3::4])==255
    dif=[abs(x-y) for x,y in zip(a,b)]
    assert max(dif)<=2,(half,max(dif))
    print("VOLUME SAMPLE PASS", "RGBA16F" if half else "RGBA8", "max_8bit_delta",max(dif),"mean",sum(dif)/len(dif))
    delete_fbo(1,C.byref(fb));delete_tex(1,C.byref(atlas));delete_tex(1,C.byref(volume))


# Execute matching raster and compute passes on deterministic, non-multiple-of-eight output.
# Native camera OES is not available in this pbuffer: actual image transport is tested on device.
storage2d=fn(gl,"glTexStorage2D",None,U,I,U,I,I)
bind_image=fn(gl,"glBindImageTexture",None,U,U,I,U,I,U,U)
dispatch=fn(gl,"glDispatchCompute",None,U,U,U)
barrier=fn(gl,"glMemoryBarrier",None,U)
get_uniform=fn(gl,"glGetUniformLocation",I,U,C.c_char_p)
u2=fn(gl,"glUniform2f",None,I,C.c_float,C.c_float)
u1=fn(gl,"glUniform1i",None,I,I)
attrib=fn(gl,"glGetAttribLocation",I,U,C.c_char_p)
enable_array=fn(gl,"glEnableVertexAttribArray",None,U)
disable_array=fn(gl,"glDisableVertexAttribArray",None,U)
pointer=fn(gl,"glVertexAttribPointer",None,U,I,U,U,I,P)
active=fn(gl,"glActiveTexture",None,U)
w,h=19,11
def texture():
    t=U();gen_tex(1,C.byref(t));bind_tex(0x0DE1,t)
    for name,val in ((0x2801,0x2601),(0x2800,0x2601),(0x2802,0x812F),(0x2803,0x812F)):tex_param(0x0DE1,name,val)
    return t
active(0x84C0)
source=texture()
data=(C.c_ubyte*(w*h*4))(*(v for y in range(h) for x in range(w) for v in ((x*29+y*7)%256,(x*3+y*43)%256,(x*31+y*19)%256,255)))
tex_image_2d(0x0DE1,0,0x8058,w,h,0,0x1908,0x1401,C.cast(data,P))
target=texture();storage2d(0x0DE1,1,0x8058,w,h)
fb=U();gen_fbo(1,C.byref(fb));bind_fbo(0x8D40,fb);attach_tex(0x8D40,0x8CE0,0x0DE1,target,0)
assert fbo_status(0x8D40)==0x8CD5
bind_tex(0x0DE1,source)
quad=(C.c_float*8)(-1,-1,1,-1,-1,1,1,1)
def optical_result(clarity,group=0):
    program=create_program();shaders=[]
    if group:
        shaders.append(compile_one(compute_sources[False,clarity,group],0x91B9))
    else:
        shaders.append(compile_one(extract(glow,"VERTEX"),0x8B31))
        shaders.append(compile_one("#define INPUT sampler2D\n"+("#define CLARITY 1\n" if clarity else "")+extract(glow,"FRAGMENT"),0x8B30))
    for sh in shaders:attach(program,sh)
    link(program);ok=I();get_program(program,0x8B82,C.byref(ok));assert ok.value
    use(program)
    u1(get_uniform(program,b"uTex"),0)
    u2(get_uniform(program,b"uDx"),0.018,0.007)
    u2(get_uniform(program,b"uDy"),-0.003,0.023)
    if group:
        bind_fbo(0x8D40,0)
        bind_image(0,target,0,0,0,0x88B9,0x8058)
        dispatch((w+group-1)//group,(h+7)//8,1)
        barrier(0x20|0x8|0x400)
        bind_image(0,0,0,0,0,0x88B9,0x8058)
        bind_fbo(0x8D40,fb)
    else:
        viewport(0,0,w,h)
        a=attrib(program,b"aPos");enable_array(a);pointer(a,2,0x1406,0,0,C.cast(quad,P));draw(5,0,4);disable_array(a)
    out=(C.c_ubyte*(w*h*4))();read(0,0,w,h,0x1908,0x1401,C.cast(out,P))
    assert get_error()==0
    delete_program(program)
    for sh in shaders:delete_shader(sh)
    return list(out)
for clarity in (False,True):
    raster=optical_result(clarity)
    assert any(raster[i]!=raster[0] for i in range(0,len(raster),4))
    prev=None
    for group in (8,16):
        out=optical_result(clarity,group)
        diff=([abs((raster[i]*256+raster[i+1])-(out[i]*256+out[i+1])) for i in range(0,len(out),4)]
              if clarity else [abs(a-b) for a,b in zip(raster,out)])
        assert max(diff)<=(256 if clarity else 2),(clarity,group,max(diff))
        if prev is not None:assert out==prev,"workgroups changed result"
        prev=out
        print("COMPUTE PIXEL PASS","clarity" if clarity else "glow",f"{group}x8","max_delta",max(diff),"of",65535 if clarity else 255)
bind_fbo(0x8D40,0);delete_fbo(1,C.byref(fb));delete_tex(1,C.byref(source));delete_tex(1,C.byref(target))
