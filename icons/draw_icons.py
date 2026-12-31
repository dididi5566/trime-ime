from PIL import Image, ImageDraw, ImageFont
import math, pathlib, os
C=(100,102,107,255); S=8; N=144*S
def u(v): return v*S
def canvas():
    im=Image.new('RGBA',(N,N),(0,0,0,0)); return im,ImageDraw.Draw(im)
def finish(im): return im.resize((144,144),Image.LANCZOS)
icons={}
# grid: outer 100, each sq 44, gap12, line 9, radius13 (hole 26)
im,d=canvas(); sq=41; gap=11; x0=(144-2*sq-gap)/2
for i in range(2):
 for j in range(2):
  x=x0+i*(sq+gap); y=x0+j*(sq+gap)
  d.rounded_rectangle((u(x),u(y),u(x+sq),u(y+sq)),radius=u(13),outline=C,width=int(u(9)))
icons['grid']=finish(im)
# emoji diameter100 line9 eyes r6.5 mouth wide
im,d=canvas(); cx=cy=72; r=47
d.ellipse((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),outline=C,width=int(u(9)))
for dx in (-18,18): d.ellipse((u(cx+dx-6.5),u(cy-20),u(cx+dx+6.5),u(cy-7)),fill=C)
d.arc((u(cx-30),u(cy-22),u(cx+30),u(cy+38)),20,160,fill=C,width=int(u(9)))
icons['emoji']=finish(im)
# keyboard dots 20x19 gap8/10 bar h11
im,d=canvas(); w,h=18,18; gx,gy=8,10; x0=(144-(4*w+3*gx))/2; y0=32
for r_ in range(2):
 for c_ in range(4):
  x=x0+c_*(w+gx); y=y0+r_*(h+gy)
  d.rounded_rectangle((u(x),u(y),u(x+w),u(y+h)),radius=u(5),fill=C)
d.rounded_rectangle((u(x0),u(y0+2*(h+gy)),u(x0+4*w+3*gx),u(y0+2*(h+gy)+11)),radius=u(5),fill=C)
icons['keyboard']=finish(im)
# translate v40: big thick arcs, large arrowheads, bold large glyph like original
im,d=canvas(); cx=cy=72; r=56; w=10
d.arc((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),198,338,fill=C,width=int(u(w)))
d.arc((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),18,158,fill=C,width=int(u(w)))
for _ang in (198,18):
    _a=math.radians(_ang); _x=cx+51.5*math.cos(_a); _y=cy+51.5*math.sin(_a)
    d.ellipse((u(_x-w/2),u(_y-w/2),u(_x+w/2),u(_y+w/2)),fill=C)
def _hook(sign):
    pts=[(42,-34),(56,-28),(52,-8),(44,-16)]
    pts=[(cx+sign*x,cy+sign*y) for x,y in pts]
    d.polygon([(u(x),u(y)) for x,y in pts],fill=C)
_hook(1); _hook(-1)
def _line(pts,lw=8):
    d.line([(u(x),u(y)) for x,y in pts],fill=C,width=int(u(lw)),joint='curve')
    for x,y in [pts[0],pts[-1]]:
        d.ellipse((u(x-lw/2),u(y-lw/2),u(x+lw/2),u(y+lw/2)),fill=C)
d.ellipse((u(40),u(42),u(52),u(54)),fill=C)
_line([(36,64),(50,64),(50,98),(58,98)])
_line([(64,46),(104,46)]); _line([(68,46),(100,64)],7.5); _line([(100,46),(68,64)],7.5)
_line([(62,66),(106,66)]); _line([(64,80),(104,80)])
_line([(84,72),(84,104)]); _line([(62,92),(106,92)])
icons['translate']=finish(im)
# scissors long blades, oval handles big hole, line8
im,d=canvas(); cx=72
for sx,tx in [(-1,1),(1,-1)]:
    x0,y0=cx+sx*20,86; x1,y1=cx+tx*32,42
    d.line((u(x0),u(y0),u(x1),u(y1)),fill=C,width=int(u(8)))
    r=4.5; d.ellipse((u(x1-r),u(y1-r),u(x1+r),u(y1+r)),fill=C)
for dx in (-24,24):
    d.ellipse((u(cx+dx-22),u(76),u(cx+dx+22),u(122)),outline=C,width=int(u(8)))
icons['scissors']=finish(im)
# chevron wider 88x40 line10
im,d=canvas()
pts=[(34,56),(72,88),(110,56)]
d.line([(u(x),u(y)) for x,y in pts],fill=C,width=int(u(10)),joint='curve')
for x,y in pts[::2]:
 r=5; d.ellipse((u(x-r),u(y-r),u(x+r),u(y+r)),fill=C)
icons['chevron']=finish(im)
out="/home/hatch/workspace/input-method/repo/icons"
for k,v in icons.items():
    v.save(os.path.join(out,k+'.png')); print(k,v.getbbox())
