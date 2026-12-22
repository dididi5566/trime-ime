from PIL import Image,ImageDraw,ImageFont
W,H=921,720; bg=(238,239,243); white=(255,255,255); gray=(221,226,232); ink=(22,22,22); sub=(185,188,195); iconc=(106,108,113)
misans='/tmp/MiSans/ttf/MiSans-Regular.ttf'; wenkai='/tmp/LXGWWenKaiLite-Regular.ttf'; icon='/tmp/MaterialSymbolsOutlined.ttf'
def F(p,s): return ImageFont.truetype(p,s)
def make():
    img=Image.new('RGB',(W,H),bg); return img,ImageDraw.Draw(img)
def center(d,x,y,w,h,t,f,c=ink):
    b=d.textbbox((0,0),t,font=f); d.text((x+(w-(b[2]-b[0]))/2-b[0],y+(h-(b[3]-b[1]))/2-b[1]),t,font=f,fill=c)
def key(d,x,y,w,h,fill=white):
    d.rounded_rectangle((x,y+3,x+w,y+h+3),radius=14,fill=(211,214,220))
    d.rounded_rectangle((x,y,x+w,y+h),radius=14,fill=fill)
def keyboard(d):
    rows=[('QWERTYUIOP','1234567890',48),('ASDFGHJKL','~!@#%"\'*?',90)]; y=133
    for letters,subs,x0 in rows:
        for i,(ch,s) in enumerate(zip(letters,subs)):
            x=x0+i*85; key(d,x,y,73,112); center(d,x,y+6,73,34,s,F(misans,22),sub); center(d,x,y+36,73,62,ch,F(misans,48))
        y+=145
    key(d,48,y,96,112,gray); d.polygon([(96,y+32),(120,y+56),(107,y+56),(107,y+80),(85,y+80),(85,y+56),(72,y+56)],outline=ink,width=4)
    for i,(ch,s) in enumerate(zip('ZXCVBNM','()--:;`')):
        x=171+i*84; key(d,x,y,72,112); center(d,x,y+6,72,34,s,F(misans,22),sub); center(d,x,y+36,72,62,ch,F(misans,48))
    key(d,764,y,108,112,gray); d.polygon([(800,y+56),(820,y+38),(852,y+38),(852,y+74),(820,y+74)],outline=ink,width=4)
    d.line((828,y+48,842,y+64),fill=ink,width=4); d.line((842,y+48,828,y+64),fill=ink,width=4); y+=140
    for x,w,t,fill,fs in [(48,112,'符',gray,38),(176,80,'123',gray,36),(272,72,',',white,44),(360,200,'',white,44),(576,72,'。',white,34),(664,80,'中英',gray,30),(760,112,'',gray,44)]:
        key(d,x,y,w,112,fill)
        if t=='中英':
            center(d,x+2,y,44,112,'中',F(misans,38)); center(d,x+42,y+14,38,98,'/英',F(misans,22),(165,170,178))
        elif t: center(d,x,y,w,112,t,F(misans,fs))
        elif x==360:
            center(d,x,y+2,w,52,chr(0xe029),F(icon,38),(165,170,180)); cx=x+w//2
            d.line((cx-34,y+68,cx-34,y+76),fill=ink,width=4); d.line((cx-34,y+76,cx+34,y+76),fill=ink,width=4); d.line((cx+34,y+68,cx+34,y+76),fill=ink,width=4)
        else: center(d,x,y,w,112,chr(0xe31b),F(icon,44))
# --- candidate bar ---
img,d=make()
# composing pinyin + candidates; first highlighted like Sogou
center(d,36,18,80,44,'ta',F(misans,34),iconc)
cands=[('他',misans),('她',misans),('它',misans),('𲰼',wenkai),('踏',misans),('塔',misans),('塌',misans),('榻',misans)]
x=128
for i,(ch,fp) in enumerate(cands):
    w=88
    if i==0: d.rounded_rectangle((x,22,x+w,98),radius=14,fill=gray)
    center(d,x,22,w,76,ch,F(fp,46))
    x+=w+6
# expand chevron right
d.line((862,52,878,68),fill=iconc,width=5); d.line((878,68,894,52),fill=iconc,width=5)
keyboard(d)
img.save('/home/hatch/workspace/your_files/keyboard-preview-candidate.png')
# --- symbol panel ---
img,d=make()
tabs=['中文','英文','数字','数学','特殊','单位']
x=48
for i,t in enumerate(tabs):
    w=118
    if i==0: d.rounded_rectangle((x,24,x+w,92),radius=14,fill=white)
    center(d,x,24,w,68,t,F(misans,32),ink if i==0 else iconc); x+=w+14
d.line((862,52,878,68),fill=iconc,width=5); d.line((878,68,894,52),fill=iconc,width=5)
syms=list('，。？！：；、…—·')+list('“”‘’（）【】《》')+list('～·￥％＠＃＆＊＋')+list('＝＜＞／＼｜＾＿｀')
syms=(syms+list('§¶©®°'))[:40]
y=118
for r in range(4):
    for c in range(10):
        x=48+c*85; key(d,x,y,73,96); center(d,x,y,73,96,syms[r*10+c],F(misans,38))
    y+=112
# bottom row like main: 返回 / 空格 / 退格 / 回车
for x,w,t,fill in [(48,160,'返回',gray),(224,360,'空格',white),(600,160,'退格',gray),(776,97,'',gray)]:
    key(d,x,y,w,96,fill)
    if t: center(d,x,y,w,96,t,F(misans,34))
    else: center(d,x,y,w,96,chr(0xe31b),F(icon,44))
img.save('/home/hatch/workspace/your_files/keyboard-preview-symbols.png')
print('saved panels')
