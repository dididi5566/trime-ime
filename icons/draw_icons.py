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
# translate: circle r52 line9, arcs, 译 bold via stroke, centered, NO badge
im,d=canvas(); cx=cy=72; r=50
d.arc((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),200,335,fill=C,width=int(u(9)))
d.arc((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),20,155,fill=C,width=int(u(9)))
def arrow(ang,flip):
 a=math.radians(ang); px=cx+r*math.cos(a); py=cy+r*math.sin(a)
 tx,ty=(-math.sin(a),math.cos(a))
 if flip: tx,ty=-tx,-ty
 nx,ny=math.cos(a),math.sin(a)
 tip=(px+tx*15,py+ty*15); b1=(px-tx*3+nx*10,py-ty*3+ny*10); b2=(px-tx*3-nx*10,py-ty*3-ny*10)
 d.polygon([(u(tip[0]),u(tip[1])),(u(b1[0]),u(b1[1])),(u(b2[0]),u(b2[1]))],fill=C)
arrow(335,False); arrow(155,True)
fontpath=str(pathlib.Path.home()/'workspace/input-method/sogou-mi/fonts/MiSans-Regular.ttf')
f=ImageFont.truetype(fontpath,int(u(58)))
b=d.textbbox((0,0),'译',font=f,stroke_width=int(u(1.2)))
d.text((u(cx)-(b[2]-b[0])/2-b[0],u(cy)-(b[3]-b[1])/2-b[1]),'译',font=f,fill=C,stroke_width=int(u(1.2)),stroke_fill=C)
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
