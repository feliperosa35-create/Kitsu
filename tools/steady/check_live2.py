"""Offscreen test. From FoxyCam run python tools/steady/check_live2.py on Windows with ANDROID_HOME."""
from pathlib import Path
from ctypes import *
import random
import sys
from zipfile import ZipFile
# Use the same SwiftShader bootstrap as check_pipe.py, without running its other tests.
exec(Path(__file__).with_name("check_pipe.py").read_text("utf8").split("s=next(Path(")[0])
src = Path('app/src/main/java/com/example/procam')
film = (src/'FilmShader.kt').read_text('utf8').split('"""')
direct = (src/'DirectLut.kt').read_text('utf8').split('"""')
def link(vs, fs):
    p = g.glCreateProgram()
    g.glAttachShader(p,shader(0x8b31,vs))
    g.glAttachShader(p,shader(0x8b30,fs))
    g.glBindAttribLocation(p,0,b'aPos')
    g.glLinkProgram(p)
    buf = create_string_buffer(4096)
    ok=I()
    g.glGetProgramiv(p,0x8b82,byref(ok))
    g.glGetProgramInfoLog(p,4096,None,buf)
    assert ok.value,buf.value
    return p
head='precision highp float;\n#define NTAPS 2\n#define STAPS 2\n#define SAMPLER sampler2D\n'
def bake_program(n):
    return link(film[1],f'#define BAKE_LUT 1\n#define LUT_EDGE {n}.0\n'+head+film[5])
baker = bake_program(33)
baker_hq = bake_program(49)
full = link(film[1],head+film[5])
programs={}
quality={}
for ext in [False,True]:
    for lens in [False,True]:
        pre = ('#extension GL_OES_EGL_image_external : require\n#define INPUT samplerExternalOES\n' if ext else '#define INPUT sampler2D\n')
        pre += '#define LENS 1\n' if lens else ''
        programs[ext,lens]=link(direct[1],pre+'#define LUT_EDGE 33.0\n'+direct[3])
        quality[ext,lens]=link(direct[1],pre+'#define QUALITY_LUT 1\n#define LUT_EDGE 49.0\n'+direct[3])
print('Linked 33/49 bakers, film, Leve and Qualidade (OES/2D, with/without lens)')
compare = '--compare-live2' in sys.argv
if compare:
    with ZipFile(sys.argv[sys.argv.index('--compare-live2')+1]) as archive:
        def load_previous(name):
            return archive.read('FoxyCam/'+src.as_posix()+'/'+name+'.kt').decode('utf8').split('"""')
        previous_film=load_previous('FilmShader')
        previous_direct=load_previous('DirectLut')
    old_bake=link(previous_film[1],'#define BAKE_LUT 1\n'+head+previous_film[5])
    old_programs=[link(previous_direct[1],'#define INPUT sampler2D\n'+
                  ('#define LENS 1\n' if lens else '')+previous_direct[3]) for lens in [False,True]]
    samples=0
T,F,RGBA,UB = 0x0de1,0x8d40,0x1908,0x1401
ids = (I*5)()
g.glGenTextures(5,ids)
fb = I()
g.glGenFramebuffers(1,byref(fb))
def texture(unit,w,h,raw=None,linear=False):
    g.glActiveTexture(0x84c0+unit)
    g.glBindTexture(T,ids[unit])
    for key in (0x2800,0x2801):g.glTexParameteri(T,key,0x2601 if linear else 0x2600)
    for key in (0x2802,0x2803):g.glTexParameteri(T,key,0x812f)
    g.glTexImage2D(T,0,RGBA,w,h,0,RGBA,UB,raw)
def bind(p,target,w,h):
    global pid
    pid=p
    g.glUseProgram(p)
    g.glBindFramebuffer(F,fb.value)
    g.glFramebufferTexture2D(F,0x8ce0,T,ids[target],0)
    assert g.glCheckFramebufferStatus(F)==0x8cd5
    g.glViewport(0,0,w,h)
    g.glUniformMatrix2fv(loc('uA'),1,0,(c_float*4)(1,0,0,1))
    g.glUniformMatrix4fv(loc('uTexMat'),1,0,(c_float*16)(1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1))
    for unit,name in enumerate(['uTex','uStamp','uLut','uBaked']):g.glUniform1i(loc(name),unit)
    for name in ['uAspect','uFlipY','uCrop','uSat','uWhite','uContrast','uLutSat','uLutOn','uIntensity']:val(name,1)
    for name,v in [('uZone',(1,1,1)),('uMixR',(1,0,0)),('uMixG',(0,1,0)),('uMixB',(0,0,1)),('uContrastRGB',(1,1,1))]:
        g.glUniform3f(loc(name),*map(c_float,v))
    val('uKnee',.7)
def loc(name):return g.glGetUniformLocation(pid,name.encode())
def val(name,x):g.glUniform1f(loc(name),c_float(x))
quad=(c_float*8)(-1,-1,1,-1,-1,1,1,1)
g.glEnableVertexAttribArray(0)
g.glVertexAttribPointer(0,2,0x1406,0,0,quad)
def draw():
    g.glDrawArrays(5,0,4)
    assert g.glGetError()==0
def image():
    out=create_string_buffer(W*H*4)
    g.glReadPixels(0,0,W,H,RGBA,UB,out)
    assert g.glGetError()==0
    return list(zip(*[iter(out.raw)]*4))
W,H=32,32
rng=random.Random(7)
colors=[(r,k,b) for b in (0,1,127,128,254,255) for k in (0,128,255) for r in (0,1,128,254,255)]
colors += [tuple(rng.randrange(256) for _ in range(3)) for i in range(W*H-len(colors))]
texture(0,W,H,b''.join(bytes((*pixel,255)) for pixel in colors))
texture(1,1,1,bytes(4))
texture(3,1089,33,None,True)
texture(4,W,H)
for n,turn,amount,linear in [(17,False,1,0),(33,True,1,0),(17,True,0,0),(33,True,.65,0),(17,True,1,1)]:
    def transform(r,k,b):
        return (b,r,k) if turn else (r,k,b)
    raw = bytes(round(x*255/(n-1)) for k in range(n) for b in range(n) for r in range(n) for x in (*transform(r,k,b),n-1))
    texture(2,n*n,n,raw)
    def settings():
        val('uLutSize',n)
        val('uIntensity',amount)
        val('uLutLinear',linear)
        if amount==.65:
            val('uExp',.3)
            val('uSkinKeep',.7)
            val('uLutSat',.9)
            g.glUniform3f(loc('uZone'),c_float(.6),c_float(1),c_float(.8))
    if compare:
        bind(old_bake,3,1089,33)
        settings()
        draw()
        old_images=[]
        for view in old_programs:
            bind(view,4,W,H)
            draw()
            old_images.append(image())
    bind(baker,3,1089,33)
    settings()
    draw()
    bind(full,4,W,H)
    settings()
    draw()
    reference=image()
    for lens in [False,True]:
        bind(programs[False,lens],4,W,H)
        draw()
        result=image()
        if compare:
            assert result==old_images[lens], 'Leve diverged from Live 2'
            samples+=len(result)
        delta=[abs(x-y) for a,b in zip(reference,result) for x,y in zip(a[:3],b[:3])]
        mean=sum(delta)/len(delta)
        print('N',n,'rotation',turn,'strength',amount,'linear',linear,'lens',lens,'vs full MAE',round(mean,3),'max',max(delta))
        assert mean<2.0
        if amount in (0,1) and not linear:
            assert max(abs(x-y) for col,a in zip(colors,result) for x,y in zip(transform(*col) if amount else col,a))<=3
        # An axis flip must not change color semantics or sample a different row.
        g.glUniformMatrix2fv(loc('uA'),1,0,(c_float*4)(-1,0,0,1))
        draw()
        assert image()==[result[j*W+W-1-i] for j in range(H) for i in range(W)]
if compare: print('Leve vs Live 2, identical pixels:',samples)
# O modo Qualidade usa o mesmo cubo pré-calculado nos dois destinos.
# Verifica os dois formatos do alvo e exercita grão e detalhe de luminância.
raw = bytes(round(x*255/32) for k in range(33) for b in range(33) for r in range(33) for x in (b,r,k,32))
texture(2,1089,33,raw)
for fp in (False,True):
    texture(3,2401,49,None,True)
    if fp:
        g.glTexImage2D(T,0,0x881a,2401,49,0,RGBA,0x140b,None)
    bind(baker_hq,3,2401,49)
    val('uLutSize',33)
    draw()
    for lens in [False,True]:
        bind(quality[False,lens],4,W,H)
        val('uGrainRes',1)
        val('uGrainSize',.85)
        val('uSeed',7)
        val('uGrain',0)
        g.glUniform2f(loc('uLocal'),c_float(0),c_float(0))
        draw()
        plain=image()
        delta=[abs(x-y) for (r,k,b),a in zip(colors,plain) for x,y in zip((b,r,k),a)]
        print('Qualidade 49', 'FP16' if fp else '8-bit','lens',lens,'MAE',sum(delta)/len(delta),'max',max(delta))
        assert max(delta)<=4 and sum(delta)/len(delta)<1
        val('uGrain',.1)
        draw()
        grain=image()
        assert grain!=plain
        draw()
        assert grain==image()
        val('uSeed',8)
        draw()
        assert grain!=image()
        val('uSeed',7)
        val('uGrain',0)
        g.glUniform2f(loc('uLocal'),c_float(.85),c_float(1/W))
        draw()
        assert image()!=plain
        val('uIntensity',0)
        g.glUniform2f(loc('uLocal'),c_float(0),c_float(1/W))
        draw()
        neutral=image()
        val('uGrain',.8)
        draw()
        assert image()==neutral
# Restaura a textura Leve para o teste de tempo opcional.
texture(3,1089,33,None,True)
print('PASS')

# Optional software-renderer baseline. Does not exercise Android, OES or MediaCodec.
import sys
if '--bench' in sys.argv:
    from time import perf_counter
    from statistics import median
    previous=link(film[1],head.replace('TAPS 2','TAPS 4')+'#define LIVE_LUT 1\n'+film[5])
    n,turn,amount,linear=33,True,1.0,0
    raw=bytes(round(x*255/32) for k in range(n) for b in range(n) for r in range(n) for x in (b,r,k,32))
    texture(2,n*n,n,raw)
    bind(baker,3,1089,33)
    settings()
    draw()
    texture(2,n*n,n,raw,True)
    W,H=640,360
    texture(0,W,H,rng.randbytes(W*H*4),True)
    texture(4,W,H)
    def sample(old):
        bind(previous if old else programs[False,False],4,W,H)
        settings()
        val('uGrain',.1)
        val('uGrainSize',.8)
        val('uGrainRes',1)
        val('uChroma',.1)
        val('uLod',3)
        g.glFinish()
        start=perf_counter()
        for i in range(3):
            val('uSeed',i+1)
            draw()
        g.glFinish()
        return (perf_counter()-start)*1000/3
    sample(True)
    sample(False)
    data={True:[],False:[]}
    for i in range(8):
        for old in ([True,False] if i%2 else [False,True]):
            data[old].append(sample(old))
    for old in [True,False]:
        print(('Previous' if old else 'Direct'), 'SwiftShader, median ms/draw', round(median(data[old]),3), 'runs', [round(x,2) for x in data[old]])
