import re, sys, time, numpy as np, moderngl

def extract(path):
    s = open(path, encoding='utf-8').read()
    m = re.search(r'private const val BODY = """(.*?)"""\s*\n\s*// FILM_BODY_END', s, re.S)
    body = m.group(1).replace('\\$', '$')
    vs = re.search(r'const val VERTEX = """(.*?)"""', s, re.S).group(1)
    return vs, body

def build(path, taps=5, external=False, extra_defs=""):
    vs, body = extract(path)
    head = "#version 120\n#define highp\n#define mediump\n#define lowp\n"
    head += f"#define NTAPS {taps}\n#define STAPS {min(taps,6)}\n#define SAMPLER sampler2D\n" + extra_defs
    return vs, head + body

def vshader(vs):
    return "#version 120\n" + vs.replace("precision highp float;", "")

def make_lut(n=33):
    # LUT sintética: look quente nas sombras / frio nas luzes, curva em S
    out = np.zeros((n, n*n, 4), np.float32)
    for b in range(n):
        for g in range(n):
            for r in range(n):
                c = np.array([r, g, b], np.float32)/(n-1)
                c = c*c*(3-2*c)*0.8 + c*0.2
                c = c + np.array([0.04, 0.0, -0.03])*(1-c.mean()) + np.array([-0.02, 0.0, 0.04])*c.mean()
                out[g, b*n+r, :3] = np.clip(c, 0, 1); out[g, b*n+r, 3] = 1
    return out

def test_image(w, h):
    y, x = np.mgrid[0:h, 0:w].astype(np.float32)
    img = np.zeros((h, w, 4), np.float32); img[..., 3] = 1
    img[..., 0] = 0.15 + 0.7*x/w
    img[..., 1] = 0.1 + 0.8*y/h
    img[..., 2] = 0.5 + 0.4*np.sin(x/37.0)*np.cos(y/23.0)
    # pontos claros (para glow/halation) e uma área de pele
    for (cx, cy) in [(w*0.3, h*0.3), (w*0.7, h*0.6)]:
        d = np.hypot(x-cx, y-cy); img[..., :3] += (d < 14)[..., None]*0.9
    skin = (np.hypot(x-w*0.5, y-h*0.5) < min(w,h)*0.18)
    img[skin, 0] = 0.85; img[skin, 1] = 0.62; img[skin, 2] = 0.5
    return np.clip(img, 0, 1)

DEFAULTS = dict(
    uAspect=16/9, uSrcAspect=16/9, uSeed=37.0, uFrame=3.0, uDustSeed=5.0, uFrameType=0.0, uCardK=0.0, uPad=0.05, uFx=0.0,
    uCrop=1.0, uDist=0.0, uCA=0.0, uSoft=0.0, uGlow=0.0, uStreak=0.0, uVig=0.0, uSharp=0.0, uReadInput=0.0,
    uExp=0.0, uContrast=1.0, uSat=1.0, uFade=0.0, uWhite=1.0, uBW=0.0, uGrain=0.0, uGrainSize=1.0, uChroma=0.0,
    uHal=0.0, uLeak=0.0, uDust=0.0, uIntensity=1.0, uRetinalPreview=0.0, uStampOn=0.0,
    uWeave=0.0, uFlicker=0.0, uGate=0.0, uMotion=0.0, uLutSize=33.0, uLutOn=1.0, uFlipY=1.0)
VEC = dict(uDetail=(0,0), uContrastRGB=(1,1,1), uMixR=(1,0,0), uMixG=(0,1,0), uMixB=(0,0,1),
           uShadowTint=(0.01,0.0,-0.01), uHiTint=(-0.005,0,0.01), uBWW=(0.3,0.59,0.11), uHalColor=(1,0.3,0.12),
           uWin=(0,0,1,1), uStampRect=(0,0,0.2,0.1))

def run(ctx, vs, fs, w, h, img, lut, uniforms, repeat=1, texf='f4'):
    prog = ctx.program(vertex_shader=vs, fragment_shader=fs)
    quad = ctx.buffer(np.array([-1,-1,1,-1,-1,1,1,1], 'f4').tobytes())
    vao = ctx.vertex_array(prog, [(quad, '2f', 'aPos')])
    t0 = ctx.texture((img.shape[1], img.shape[0]), 4, img.tobytes(), dtype='f4'); t0.filter=(moderngl.LINEAR,)*2; t0.repeat_x=t0.repeat_y=False
    t1 = ctx.texture((8,8), 4, np.zeros((8,8,4),'f4').tobytes(), dtype='f4')
    t2 = ctx.texture((lut.shape[1], lut.shape[0]), 4, lut.tobytes(), dtype='f4'); t2.filter=(moderngl.NEAREST,)*2
    t0.use(0); t1.use(1); t2.use(2)
    fbo = ctx.simple_framebuffer((w, h), components=4, dtype='f4')
    fbo.use()
    def setu(name, v):
        if name in prog:
            m = prog[name]
            try: m.value = v
            except Exception: m.write(np.array(v,'f4').tobytes())
    setu('uTex',0); setu('uStamp',1); setu('uLut',2)
    setu('uTexMat', tuple(np.eye(4,dtype='f4').T.flatten().tolist()))
    setu('uA', (1.0,0.0,0.0,1.0))
    for k,v in {**DEFAULTS, **uniforms}.items(): setu(k, v)
    for k,v in {**VEC, **{k:v for k,v in uniforms.items() if isinstance(v,tuple)}}.items(): setu(k, v)
    fbo.clear(0,0,0,1); vao.render(moderngl.TRIANGLE_STRIP); ctx.finish()
    t=time.perf_counter()
    for _ in range(repeat):
        vao.render(moderngl.TRIANGLE_STRIP)
    ctx.finish()
    dt=(time.perf_counter()-t)/max(repeat,1)
    out = np.frombuffer(fbo.read(components=4, dtype='f4'), 'f4').reshape(h, w, 4)
    return out, dt, prog

import math
def spiral(taps):
    S=min(taps,6); rows=[]
    for i in range(8):
        fi=i+0.5
        rows.append((math.cos(fi*2.3999632), math.sin(fi*2.3999632), math.sqrt(fi/max(taps,1)), math.sqrt(fi/max(S,1))))
    return rows
def run2(ctx, vs, fs, w, h, img, lut, uniforms, taps, new=True, repeat=1):
    u=dict(uniforms)
    if new:
        u={**dict(uKnee=0.70,uLutLinear=0.0,uZone=(1.0,1.0,1.0),uSkinKeep=0.0,uLutSat=1.0,uGrainRes=1.0,uLod=0.0),**u}
    prog = ctx.program(vertex_shader=vs, fragment_shader=fs)
    quad = ctx.buffer(np.array([-1,-1,1,-1,-1,1,1,1], 'f4').tobytes())
    vao = ctx.vertex_array(prog, [(quad, '2f', 'aPos')])
    t0 = ctx.texture((img.shape[1], img.shape[0]), 4, img.tobytes(), dtype='f4'); t0.filter=(moderngl.LINEAR,)*2
    t1 = ctx.texture((8,8), 4, np.zeros((8,8,4),'f4').tobytes(), dtype='f4')
    t2 = ctx.texture((lut.shape[1], lut.shape[0]), 4, lut.tobytes(), dtype='f4'); t2.filter=(moderngl.NEAREST,)*2
    t0.use(0); t1.use(1); t2.use(2)
    fbo = ctx.simple_framebuffer((w, h), components=4, dtype='f4'); fbo.use()
    def setu(name, v):
        if name in prog:
            try: prog[name].value = v
            except Exception: prog[name].write(np.array(v,'f4').tobytes())
    setu('uTex',0); setu('uStamp',1); setu('uLut',2)
    setu('uTexMat', tuple(np.eye(4,dtype='f4').T.flatten().tolist())); setu('uA', (1.0,0.0,0.0,1.0))
    for k,v in {**DEFAULTS, **VEC, **u}.items(): setu(k, v)
    if new and 'uSp' in prog: prog['uSp'].write(np.array(spiral(taps)[:prog['uSp'].array_length],'f4').tobytes())
    fbo.clear(0,0,0,1); vao.render(moderngl.TRIANGLE_STRIP); ctx.finish()
    t=time.perf_counter()
    for _ in range(repeat): vao.render(moderngl.TRIANGLE_STRIP)
    ctx.finish(); dt=(time.perf_counter()-t)/max(repeat,1)
    out = np.frombuffer(fbo.read(components=4, dtype='f4'), 'f4').reshape(h, w, 4).copy()
    return out, dt
