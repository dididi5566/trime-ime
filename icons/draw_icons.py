from PIL import Image, ImageDraw, ImageFont
import math, pathlib, os
# 顶栏图标：按原图4969实测字形尺寸反推画布单位（显示缩放见主题padding）
# grid/translate/keyboard/chevron 显示56px，emoji 61px，scissors 66px；线宽显示约4-5px
C=(106,108,113,255); S=8; N=144*S
def u(v): return v*S
def canvas():
    im=Image.new('RGBA',(N,N),(0,0,0,0)); return im,ImageDraw.Draw(im)
def finish(im): return im.resize((144,144),Image.LANCZOS)
icons={}
# grid 四宫格：原图39x40圆角细框 -> 100单位，线宽11(显示4.3px)，圆角14
im,d=canvas(); sq=40; gap=15; x0=(144-2*sq-gap)/2
for i in range(2):
 for j in range(2):
  x=x0+i*(sq+gap); y=x0+j*(sq+gap)
  d.rounded_rectangle((u(x),u(y),u(x+sq),u(y+sq)),radius=u(14),outline=C,width=int(u(11)))
icons['grid']=finish(im)
# emoji：原图42x42细环大嘴 -> 直径99单位，线宽10，嘴宽56
im,d=canvas(); cx=cy=72; r=47
d.ellipse((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),outline=C,width=int(u(10)))
for dx in (-17,17): d.ellipse((u(cx+dx-5.5),u(cy-17),u(cx+dx+5.5),u(cy-6)),fill=C)
d.arc((u(cx-28),u(cy-18),u(cx+28),u(cy+36)),25,155,fill=C,width=int(u(10)))
icons['emoji']=finish(im)
# keyboard：原图39x29 -> 100x74单位，圆点大、底线长
im,d=canvas(); w,h=18,18; gx,gy=9.3,11; x0=(144-(4*w+3*gx))/2; y0=33
for r_ in range(2):
 for c_ in range(4):
  x=x0+c_*(w+gx); y=y0+r_*(h+gy)
  d.rounded_rectangle((u(x),u(y),u(x+w),u(y+h)),radius=u(5),fill=C)
d.rounded_rectangle((u(x0),u(y0+2*(h+gy)),u(x0+4*w+3*gx),u(y0+2*(h+gy)+13)),radius=u(5.5),fill=C)
icons['keyboard']=finish(im)
# translate：原图44x44 -> 113单位，译字放大、箭头细
im,d=canvas(); cx=cy=72; r=50
d.arc((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),195,340,fill=C,width=int(u(10)))
d.arc((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),15,160,fill=C,width=int(u(10)))
def arrow(cx,cy,r,ang,flip):
 a=math.radians(ang); px=cx+r*math.cos(a); py=cy+r*math.sin(a)
 tx,ty=(-math.sin(a),math.cos(a))
 if flip: tx,ty=-tx,-ty
 nx,ny=math.cos(a),math.sin(a)
 tip=(px+tx*13,py+ty*13); b1=(px-tx*2+nx*9,py-ty*2+ny*9); b2=(px-tx*2-nx*9,py-ty*2-ny*9)
 d.polygon([(u(tip[0]),u(tip[1])),(u(b1[0]),u(b1[1])),(u(b2[0]),u(b2[1]))],fill=C)
arrow(cx,cy,r,338,False); arrow(cx,cy,r,158,True)
fontpath=str(pathlib.Path.home()/'workspace/input-method/sogou-mi/fonts/MiSans-Regular.ttf')
f=ImageFont.truetype(fontpath,int(u(62)))
b=d.textbbox((0,0),'译',font=f)
d.text((u(cx)-(b[2]-b[0])/2-b[0],u(cy)-(b[3]-b[1])/2-b[1]),'译',font=f,fill=C)
icons['translate']=finish(im)
# scissors：原图43x39圆形手柄、短刃、低交叉 -> 94x85单位
im,d=canvas(); cx=72
for sx,tx in [(-1,1),(1,-1)]:
    x0,y0=cx+sx*24,90; x1,y1=cx+tx*33,46
    d.line((u(x0),u(y0),u(x1),u(y1)),fill=C,width=int(u(9)))
    for x,y in [(x1,y1)]:
        r=5; d.ellipse((u(x-r),u(y-r),u(x+r),u(y+r)),fill=C)
for dx in (-25,25):
    d.ellipse((u(cx+dx-19),u(80),u(cx+dx+19),u(118)),outline=C,width=int(u(8))) # 指环孔加大、刃缩短
icons['scissors']=finish(im)
# chevron：原图37x18 -> 95x46单位
im,d=canvas()
pts=[(32,56),(72,88),(112,56)]
d.line([(u(x),u(y)) for x,y in pts],fill=C,width=int(u(11)),joint='curve')
for x,y in pts[::2]:
 r=5.5; d.ellipse((u(x-r),u(y-r),u(x+r),u(y+r)),fill=C)
icons['chevron']=finish(im)
out=os.path.join(os.path.dirname(os.path.abspath(__file__)))
for k,v in icons.items():
    v.save(os.path.join(out,k+'.png')); print(k,v.getbbox())
