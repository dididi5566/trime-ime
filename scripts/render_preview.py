from PIL import Image,ImageDraw,ImageFont
W,H=921,720; bg=(238,239,243); white=(255,255,255); gray=(221,226,232); ink=(22,22,22); sub=(185,188,195); iconc=(106,108,113)
img=Image.new('RGB',(W,H),bg); d=ImageDraw.Draw(img)
latin='theme/fonts/MiSans-Regular.ttf'; cjk='theme/fonts/MiSans-Regular.ttf'; icon='/tmp/MaterialSymbolsOutlined.ttf'
def F(p,s): return ImageFont.truetype(p,s)
def center(x,y,w,h,t,f,c=ink):
    b=d.textbbox((0,0),t,font=f); d.text((x+(w-(b[2]-b[0]))/2-b[0],y+(h-(b[3]-b[1]))/2-b[1]),t,font=f,fill=c)
def key(x,y,w,h,fill=white):
    d.rounded_rectangle((x,y+3,x+w,y+h+3),radius=14,fill=(211,214,220))
    d.rounded_rectangle((x,y,x+w,y+h),radius=14,fill=fill)

def draw_toolbar():
    c=iconc; wdt=4
    # grid: 4 rounded squares
    cx,cy=108,78
    for dx in (-20,4):
        for dy in (-20,4):
            d.rounded_rectangle((cx+dx,cy+dy,cx+dx+16,cy+dy+16),radius=5,outline=c,width=wdt)
    # smile
    cx=248; d.ellipse((cx-20,cy-20,cx+20,cy+20),outline=c,width=wdt)
    d.ellipse((cx-10,cy-8,cx-5,cy-3),fill=c); d.ellipse((cx+5,cy-8,cx+10,cy-3),fill=c)
    d.arc((cx-11,cy-6,cx+11,cy+13),15,165,fill=c,width=wdt)
    # keyboard dots
    cx=388
    for r in range(3):
        for col in range(4):
            x=cx-20+col*11; y=cy-15+r*12
            d.rounded_rectangle((x,y,x+7,y+6),radius=2,fill=c)
    d.rounded_rectangle((cx-14,cy+15,cx+14,cy+20),radius=2,fill=c)
    # translate circle arrows + yi
    cx=528; d.arc((cx-21,cy-21,cx+21,cy+21),-50,130,fill=c,width=wdt); d.arc((cx-21,cy-21,cx+21,cy+21),130,310,fill=c,width=wdt)
    d.polygon([(cx+15,cy-21),(cx+24,cy-12),(cx+11,cy-11)],fill=c); d.polygon([(cx-15,cy+21),(cx-24,cy+12),(cx-11,cy+11)],fill=c)
    center(cx-21,cy-21,42,42,'译',F(cjk,23),c)
    # scissors
    cx=668
    d.line((cx-16,cy+14,cx+17,cy-19),fill=c,width=wdt); d.line((cx+16,cy+14,cx-17,cy-19),fill=c,width=wdt)
    d.ellipse((cx-22,cy+8,cx-8,cy+22),outline=c,width=wdt); d.ellipse((cx+8,cy+8,cx+22,cy+22),outline=c,width=wdt)
    # chevron
    cx=812; d.line((cx-17,cy-8,cx,cy+9),fill=c,width=5); d.line((cx,cy+9,cx+17,cy-8),fill=c,width=5)
draw_toolbar()
rows=[('QWERTYUIOP','1234567890',48),('ASDFGHJKL','~!@#%"\'*?',90)]
y=133; kw=73; gap=12; kh=112
for letters,subs,x0 in rows:
    for i,(ch,s) in enumerate(zip(letters,subs)):
        x=x0+i*(kw+gap); key(x,y,kw,kh); center(x,y+6,kw,34,s,F(latin,22),sub); center(x,y+36,kw,62,ch,F(latin,48),ink)
    y+=145
# row3
key(48,y,96,kh,gray); d.polygon([(96,y+32),(120,y+56),(107,y+56),(107,y+80),(85,y+80),(85,y+56),(72,y+56)],outline=ink,width=4)
for i,(ch,s) in enumerate(zip('ZXCVBNM','()--:;`')):
    x=171+i*84; key(x,y,72,kh); center(x,y+6,72,34,s,F(latin,22),sub); center(x,y+36,72,62,ch,F(latin,48),ink)
key(764,y,108,kh,gray); d.polygon([(800,y+56),(820,y+38),(852,y+38),(852,y+74),(820,y+74)],outline=ink,width=4); d.line((828,y+48,842,y+64),fill=ink,width=4); d.line((842,y+48,828,y+64),fill=ink,width=4)
y+=140
specs=[(48,112,'符',gray,38,cjk),(176,80,'123',gray,36,latin),(272,72,',',white,44,latin),(360,200,'',white,44,latin),(576,72,'。',white,34,cjk),(664,80,'中英',gray,30,cjk),(760,112,'enter',gray,44,icon)]
for x,w,t,fill,fs,fp in specs:
    key(x,y,w,kh,fill)
    if t=='中英':
        center(x+2,y,44,kh,'中',F(cjk,38),ink); center(x+42,y+14,38,kh-14,'/英',F(cjk,22),(165,170,178))
    elif t=='enter':
        cx,cy=x+w//2,y+kh//2
        d.line((cx+24,cy-14,cx+24,cy+8),fill=ink,width=5)
        d.arc((cx-2,cy-8,cx+24,cy+18),0,90,fill=ink,width=5)
        d.line((cx+11,cy+8,cx-18,cy+8),fill=ink,width=5)
        d.line((cx-18,cy+8,cx-6,cy-4),fill=ink,width=5); d.line((cx-18,cy+8,cx-6,cy+20),fill=ink,width=5)
    elif t: center(x,y,w,kh,t,F(fp,fs),ink)
    else:
        cx=x+w//2; mc=(175,180,188)
        d.rounded_rectangle((cx-7,y+16,cx+7,y+42),radius=7,outline=mc,width=4)
        d.arc((cx-15,y+28,cx+15,y+56),0,180,fill=mc,width=4); d.line((cx,y+54,cx,y+62),fill=mc,width=4)
        d.arc((cx-40,y+58,cx-24,y+80),90,180,fill=ink,width=5); d.line((cx-32,y+80,cx+32,y+80),fill=ink,width=5); d.arc((cx+24,y+58,cx+40,y+80),0,90,fill=ink,width=5)
img.save('/home/hatch/workspace/your_files/keyboard-preview.png')
shot=Image.open('/home/hatch/workspace/user/files/1000144969_36_y4l2.jpg').convert('RGB').crop((0,1230,921,1950))
Image.blend(shot,img,0.5).save('/home/hatch/workspace/your_files/keyboard-overlay.png')
print('saved')
