from PIL import Image, ImageDraw, ImageFont
import os, math, shutil
S=4; N=144*S; C=(106,108,113,255)
FONT='theme/fonts/MiSans-Regular.ttf'
def canvas():
    im=Image.new('RGBA',(N,N),(0,0,0,0)); return im, ImageDraw.Draw(im)
def u(v): return v*S  # design units in 144 space
icons={}

# 1 grid: 2x2 rounded squares, glyph ~92 wide centered
im,d=canvas(); sq=44; gap=10; x0=(144-2*sq-gap)/2; y0=x0
for i in range(2):
    for j in range(2):
        x=x0+i*(sq+gap); y=y0+j*(sq+gap)
        d.rounded_rectangle((u(x),u(y),u(x+sq),u(y+sq)),radius=u(14),outline=C,width=int(u(10)))
icons['grid']=im

# 2 smile
im,d=canvas(); cx=cy=72; r=46
d.ellipse((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),outline=C,width=int(u(9)))
for dx in (-17,17):
    d.ellipse((u(cx+dx-5),u(cy-16),u(cx+dx+5),u(cy-6)),fill=C)
d.arc((u(cx-24),u(cy-14),u(cx+24),u(cy+30)),20,160,fill=C,width=int(u(8)))
icons['emoji']=im

# 3 keyboard dots: 4x3 rounded squares + spacebar
im,d=canvas(); w,h=18,16; gx,gy=8,8; x0=(144-(4*w+3*gx))/2; y0=30
for r_ in range(3):
    for c_ in range(4):
        x=x0+c_*(w+gx); y=y0+r_*(h+gy)
        d.rounded_rectangle((u(x),u(y),u(x+w),u(y+h)),radius=u(4),fill=C)
d.rounded_rectangle((u(x0),u(y0+3*(h+gy)+2),u(x0+4*w+3*gx),u(y0+3*(h+gy)+2+9)),radius=u(4),fill=C)
icons['keyboard']=im

# 4 translate: two arc arrows + yi
im,d=canvas(); cx=cy=72; r=48
# top arc from left-up around top to right, arrowhead at right pointing down-left
d.arc((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),185,350,fill=C,width=int(u(9)))
# bottom arc
d.arc((u(cx-r),u(cy-r),u(cx+r),u(cy+r)),5,170,fill=C,width=int(u(9)))
# arrowheads: top-right (end of top arc at 350deg -> right slightly up), pointing clockwise/down
def arrow(d,cx,cy,r,ang_deg,flip):
    a=math.radians(ang_deg); px=cx+r*math.cos(a); py=cy+r*math.sin(a)
    # tangent direction (clockwise motion): (-sin, cos); flip for bottom
    tx,ty=(-math.sin(a),math.cos(a))
    if flip: tx,ty=-tx,-ty
    nx,ny=math.cos(a),math.sin(a)
    tip=(px+tx*14,py+ty*14)
    b1=(px-tx*4+nx*11,py-ty*4+ny*11); b2=(px-tx*4-nx*11,py-ty*4-ny*11)
    d.polygon([(u(tip[0]),u(tip[1])),(u(b1[0]),u(b1[1])),(u(b2[0]),u(b2[1]))],fill=C)
arrow(d,cx,cy,r,348,False)
arrow(d,cx,cy,r,168,True)
f=ImageFont.truetype(FONT,int(u(58)))
b=d.textbbox((0,0),'译',font=f)
d.text((u(cx)-(b[2]-b[0])/2-b[0],u(cy)-(b[3]-b[1])/2-b[1]),'译',font=f,fill=C)
icons['translate']=im

# 5 scissors
im,d=canvas(); cx=72
# blades crossing
d.line((u(cx-27),u(98),u(cx+29),u(32)),fill=C,width=int(u(8)))
d.line((u(cx+27),u(98),u(cx-29),u(32)),fill=C,width=int(u(8)))
for dx in (-27,27):
    d.ellipse((u(cx+dx-19),u(86),u(cx+dx+19),u(124)),outline=C,width=int(u(9)))
icons['scissors']=im

# 6 chevron down
im,d=canvas()
d.line((u(30),u(56),u(72),u(94)),fill=C,width=int(u(9)),joint='curve')
d.line((u(72),u(94),u(114),u(56)),fill=C,width=int(u(9)),joint='curve')
icons['chevron']=im

out='theme/icons'
out2='theme/backgrounds/icons'
os.makedirs(out,exist_ok=True); os.makedirs(out2,exist_ok=True)
for name,im in icons.items():
    small=im.resize((144,144),Image.LANCZOS)
    small.save(f'{out}/{name}.png'); small.save(f'{out2}/{name}.png')
    print(name, small.size, os.path.getsize(f'{out}/{name}.png'))
# preview sheet on theme bg, icons at ~40px and 72px
sheet=Image.new('RGB',(6*120,170),(238,239,243))
for i,(name,im) in enumerate(icons.items()):
    sheet.paste(im.resize((72,72),Image.LANCZOS),(i*120+24,20),im.resize((72,72),Image.LANCZOS))
    sheet.paste(im.resize((40,40),Image.LANCZOS),(i*120+40,115),im.resize((40,40),Image.LANCZOS))
sheet.save('/tmp/icons_preview.png')
