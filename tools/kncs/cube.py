"""K-Log 2 normalized RGB to SDR, same transform as KLogGl monitor."""
from math import log, expm1
from pathlib import Path
def convert(y):
    x=2*expm1(y*log(45))/44
    h=max(0,x-.90)
    t=min(.9,x)+h/(1+100*h/11)
    return 4.5*t if t<.018 else 1.099*t**.45-.099
def build(n=33):
    out=Path(__file__).resolve().parents[2]/'luts'/f'Kitsu_KLog2_Rec709_{n}.cube'
    ramp=[convert(i/(n-1)) for i in range(n)]
    with out.open('w',encoding='ascii') as f:
        f.write(f'TITLE "Kitsu KNCS K-Log 2 to Rec.709"\nLUT_3D_SIZE {n}\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 1 1 1\n')
        for b in ramp:
            for g in ramp:
                for r in ramp:
                    f.write(f'{r:.8f} {g:.8f} {b:.8f}\n')
    rows=[tuple(map(float,l.split())) for l in out.read_text().splitlines()[4:]]
    assert len(rows)==n**3 and rows[0]==(0,0,0) and rows[-1]==(1,1,1)
    for idx,row in enumerate(rows):
        for c,x in enumerate(row):
            assert 0<=x<=1 and abs(x-ramp[(idx//n**c)%n])<1e-8
    print('entries',len(rows),'gray',log(4.96)/log(45),'converted',convert(log(4.96)/log(45)))
    def error(i):
        x=i/65535
        u=x*(n-1)
        j=min(int(u),n-2)
        return abs(convert(x)-((1-u+j)*ramp[j]+(u-j)*ramp[j+1]))
    print('max 8-bit interpolation error',255*max(map(error,range(65536))))
if __name__=='__main__': build()
