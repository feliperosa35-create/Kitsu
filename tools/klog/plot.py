"""Rebuild the nominal response chart from the CSV written by KLogChecks.kt."""
from pathlib import Path
from PIL import Image, ImageFont, ImageDraw
import csv

out=Path(__file__).resolve().parents[2]/'luts'
with (out/'KLog_stops.csv').open() as f:
    rows=list(csv.reader(f))[1:]
data=[list(map(float,r)) for r in rows]
S=2
im=Image.new('RGB',(1440*S,1000*S),'#f7f9fa')
d=ImageDraw.Draw(im)
ink='#112c3a'
sub='#425c6b'
teal='#007968'
red='#a44121'
grid='#d6e0e4'
def label(x,y,text,sz=21,color=ink,anchor='lm',bold=False):
    try: font=ImageFont.truetype('segoeuib.ttf' if bold else 'segoeui.ttf',sz*S)
    except OSError: font=ImageFont.truetype('DejaVuSans-Bold.ttf' if bold else 'DejaVuSans.ttf',sz*S)
    d.text((x*S,y*S),text,font=font,fill=color,anchor=anchor)
def line(points,c=grid,w=1):
    d.line([(round(x*S),round(y*S)) for x,y in points],fill=c,width=w*S,joint='curve')
def dot(x,y,c):
    d.ellipse(((x-6)*S,(y-6)*S,(x+6)*S,(y+6)*S),c,'white',width=S)
def X(ev): return 115+(ev+6)*1250/9.47
label(70,48,'KITSU     /     K-LOG 1.1     /     REFERÊNCIA SDR',19,teal,bold=True)
label(70,110,'Como a curva distribui os códigos de luminância',42,bold=True)
label(70,163,'Sinal neutro de 8 bits em faixa limitada    •    Cinza de referência em x = 0,09    •    Ganho g = 1',24,sub)
for k,top,bot,lo,hi,ticks,name in [
 (2,264,535,16,235,[16,60,108,150,190,235],'Código de luminância  Y'),
 (3,665,844,0,40,[0,12,20,30,40],'Densidade local  dY/dEV   ·   códigos por stop')]:
    Y=lambda v: bot-(v-lo)*(bot-top)/(hi-lo)
    label(70,top-40,name,25,bold=True)
    d.rectangle((115*S,top*S,1365*S,bot*S),'#ffffff')
    d.rectangle((115*S,top*S,X(-3)*S,bot*S),'#fff1e9')
    for v in ticks:
        line([(115,Y(v)),(1365,Y(v))])
        label(94,Y(v),str(v),19,sub,'rm')
    for v in range(-6,4):
        line([(X(v),top),(X(v),bot)],'#8ca8af' if v==0 else grid)
        label(X(v),bot+24,str(v) if v<=0 else '+'+str(v),20,sub,'mm')
    label(1370,bot+24,'EV',19,sub,'rm',True)
    if k==3:
        for x in range(115,1355,18): line([(x,Y(12)),(x+10,Y(12))],red,2)
        label(1335,Y(12)-19,'Meta de 12',19,red,'rm',True)
    for seg,col in [(data[:301],red),(data[300:],teal)]:
        line([(X(row[0]),Y(row[k])) for row in seg],col,4)
    for v in [-4,-3,0,3]:
        value=data[100*(v+6)][k]
        dot(X(v),Y(value),red if v<-3 else teal)
        text=str(round(value)) if k==2 else ('%.2f'%value).replace('.',',')
        y=Y(value)-36 if k==3 and v==-4 else Y(value)-22 if v<3 else Y(value)+25
        label(X(v)-10,y,text,20,ink,'rm',True)
label(70,923,'De −3 a +3 EV a curva reserva ao menos 12 códigos por stop. Abaixo de −3 EV, a densidade cai.',23,ink,bold=True)
label(70,965,'Curva teórica sem ruído, quantização ou compressão. A faixa útil varia com a câmera.',20,sub)
im.resize((1440,1000),Image.Resampling.LANCZOS).save(out/'KLog_stops.png')
