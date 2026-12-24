from PIL import Image, ImageDraw, ImageFont
import math, pathlib
C=(106,108,113,255); S=8; N=144*S
def u(v): return v*S
def canvas():
    im=Image.new('RGBA',(N,N),(0,0,0,0)); return im,ImageDraw.Draw(im)
def finish(im): return im.resize((144,144),Image.LANCZOS)
icons={}
# grid 100x100 stroke9
im,d=canvas(); sq=45; gap=10; x0=(144-2*sq-gap)/2
for i in range(2):
 for j in range(2):
  x=x0+i*(sq+gap); y=x0+j*(sq+gap)
  d.rounded_rectangle((u(x),u(y),u(x+sq),u(y+sq)),radius=u(13),outline=C,width=int(u(9)))
icons['grid']=finish(im)
# emoji d100 stroke8.5
im,d=canvas(); cx=cy=72; r=50
d.ellipse((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),outline=C,width=int(u(8.5)))
for dx in (-18,18): d.ellipse((u(cx+dx-5),u(cy-17),u(cx+dx+5),u(cy-7)),fill=C)
d.arc((u(cx-25),u(cy-15),u(cx+25),u(cy+32)),25,155,fill=C,width=int(u(8)))
icons['emoji']=finish(im)
# keyboard dots 100x74
im,d=canvas(); w,h=17,13; gx,gy=10.6,9; x0=(144-(4*w+3*gx))/2; y0=35
for r_ in range(3):
 for c_ in range(4):
  x=x0+c_*(w+gx); y=y0+r_*(h+gy)
  d.rounded_rectangle((u(x),u(y),u(x+w),u(y+h)),radius=u(4),fill=C)
d.rounded_rectangle((u(x0),u(y0+3*(h+gy)+1),u(x0+4*w+3*gx),u(y0+3*(h+gy)+1+9)),radius=u(4.5),fill=C)
icons['keyboard']=finish(im)
# translate d100
im,d=canvas(); cx=cy=72; r=46
d.arc((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),190,345,fill=C,width=int(u(8.5)))
d.arc((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),10,165,fill=C,width=int(u(8.5)))
def arrow(cx,cy,r,ang,flip):
 a=math.radians(ang); px=cx+r*math.cos(a); py=cy+r*math.sin(a)
 tx,ty=(-math.sin(a),math.cos(a))
 if flip: tx,ty=-tx,-ty
 nx,ny=math.cos(a),math.sin(a)
 tip=(px+tx*13,py+ty*13); b1=(px-tx*3+nx*10,py-ty*3+ny*10); b2=(px-tx*3-nx*10,py-ty*3-ny*10)
 d.polygon([(u(tip[0]),u(tip[1])),(u(b1[0]),u(b1[1])),(u(b2[0]),u(b2[1]))],fill=C)
arrow(cx,cy,r,343,False); arrow(cx,cy,r,163,True)
fontpath=str(pathlib.Path.home()/'workspace/input-method/sogou-mi/fonts/MiSans-Regular.ttf')
import os
if not os.path.exists(fontpath):
    # find MiSans in repo/package
    import glob; cands=glob.glob(str(pathlib.Path.home()/'workspace/input-method/**/MiSans-Regular.ttf'),recursive=True); print(cands); fontpath=cands[0]
f=ImageFont.truetype(fontpath,int(u(54)))
b=d.textbbox((0,0),'译',font=f)
d.text((u(cx)-(b[2]-b[0])/2-b[0],u(cy)-(b[3]-b[1])/2-b[1]),'译',font=f,fill=C)
icons['translate']=finish(im)
# scissors keep new
# scissors 照原图43x40: 刃短交叉低指环大, 刃尾停环顶
im,d=canvas(); cx=72
for sx,tx in [(-1,1),(1,-1)]:
    x0,y0=cx+sx*22,87; x1,y1=cx+tx*33,34
    d.line((u(x0),u(y0),u(x1),u(y1)),fill=C,width=int(u(7.5)))
    for x,y in [(x0,y0),(x1,y1)]:
        r=3.75; d.ellipse((u(x-r),u(y-r),u(x+r),u(y+r)),fill=C)
for dx in (-26,26):
    d.ellipse((u(cx+dx-20),u(81),u(cx+dx+20),u(121)),outline=C,width=int(u(8.5)))
icons['scissors']=finish(im)
# chevron 86x42 stroke9 round
im,d=canvas()
pts=[(36,54),(72,90),(108,54)]
d.line([(u(x),u(y)) for x,y in pts],fill=C,width=int(u(9)),joint='curve')
for x,y in pts[::2]:
 r=4.5; d.ellipse((u(x-r),u(y-r),u(x+r),u(y+r)),fill=C)
icons['chevron']=finish(im)
# 统一画风: 同色(106,108,113)、线宽8.5-9、字形约100x100(键盘/箭头为宽扁形)
import os
out=os.path.join(os.path.dirname(os.path.abspath(__file__)))
for k,v in icons.items():
    v.save(os.path.join(out,k+'.png')); print(k,v.getbbox())
