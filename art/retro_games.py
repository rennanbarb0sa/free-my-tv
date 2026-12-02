# RClean TV: draws app/res/drawable-nodpi/retro_games.png, the Games card (Anton, SIL OFL; python3 art/retro_games.py).
import random, math
from PIL import Image, ImageDraw, ImageFont, ImageFilter, ImageChops
W,H=768,432
S=2
w,h=W*S,H*S
bg=Image.new('RGB',(w,h),(18,19,24))
# radial vignette light
glow=Image.new('L',(w,h),0); d=ImageDraw.Draw(glow)
d.ellipse((w*0.12,h*0.05,w*0.88,h*0.95),fill=255)
glow=glow.filter(ImageFilter.GaussianBlur(220))
bg=Image.composite(Image.new('RGB',(w,h),(44,48,60)),bg,glow)
# light streaks
st=Image.new('L',(w,h),0); d=ImageDraw.Draw(st)
d.polygon([(w*0.55,0),(w*0.62,0),(w*0.42,h),(w*0.35,h)],fill=40)
st=st.filter(ImageFilter.GaussianBlur(40))
bg=Image.composite(Image.new('RGB',(w,h),(120,130,150)),bg,st)
font=ImageFont.truetype('/usr/share/fonts/truetype/google-fonts/ofl/anton/Anton-Regular.ttf',int(h*0.40))
def word(txt,cy,top,mid,bot,edge,size):
    f=ImageFont.truetype('/usr/share/fonts/truetype/google-fonts/ofl/anton/Anton-Regular.ttf',size)
    bb=f.getbbox(txt); tw,th=bb[2]-bb[0],bb[3]-bb[1]
    x=(w-tw)//2-bb[0]; y=cy-th//2-bb[1]
    mask=Image.new('L',(w,h),0); ImageDraw.Draw(mask).text((x,y),txt,font=f,fill=255)
    # shadow
    sh=mask.filter(ImageFilter.GaussianBlur(18)).point(lambda v:int(v*0.8))
    bg.paste((0,0,0),(0,14),sh)
    # outer dark edge (extrusion)
    for dy in range(1,16):
        bg.paste(edge,(0,dy),mask)
    # stroke
    st=mask.filter(ImageFilter.MaxFilter(13))
    bg.paste((30,30,34),(0,0),st)
    st2=mask.filter(ImageFilter.MaxFilter(7))
    bg.paste(edge,(0,0),st2)
    # vertical metallic gradient
    grad=Image.new('RGB',(w,h))
    gd=ImageDraw.Draw(grad)
    y0,y1=y+bb[1],y+bb[3]
    for yy in range(h):
        t=min(1,max(0,(yy-y0)/(y1-y0)))
        if t<0.48: a,b,u=top,mid,t/0.48
        else: a,b,u=mid,bot,(t-0.48)/0.52
        c=tuple(int(a[i]+(b[i]-a[i])*u) for i in range(3))
        # band of shine
        if 0.46<t<0.52: c=tuple(min(255,v+40) for v in c)
        gd.line([(0,yy),(w,yy)],fill=c)
    bg.paste(grad,(0,0),mask)
    # top highlight
    hl=ImageChops.subtract(mask,mask.transform(mask.size,Image.AFFINE,(1,0,0,0,1,6)))
    bg.paste((255,255,255),(0,0),hl.point(lambda v:int(v*0.7)))
word('RETRO',int(h*0.31),(250,250,252),(170,174,182),(236,238,242),(90,92,100),int(h*0.40))
word('GAMES',int(h*0.71),(255,236,150),(214,150,30),(255,205,80),(120,72,8),int(h*0.42))
# sparkles
random.seed(7)
sp=Image.new('L',(w,h),0); d=ImageDraw.Draw(sp)
for _ in range(60):
    x,y=random.random()*w,random.random()*h
    r=random.choice([2,3,3,4,6])
    d.ellipse((x-r,y-r,x+r,y+r),fill=random.randint(120,255))
sp=sp.filter(ImageFilter.GaussianBlur(2))
bg=Image.composite(Image.new('RGB',(w,h),(255,190,90)),bg,sp)
# glints
gl=Image.new('L',(w,h),0); d=ImageDraw.Draw(gl)
for gx,gy in [(w*0.70,h*0.12),(w*0.36,h*0.52)]:
    d.polygon([(gx-60,gy),(gx,gy-5),(gx+60,gy),(gx,gy+5)],fill=255)
    d.polygon([(gx,gy-28),(gx+4,gy),(gx,gy+28),(gx-4,gy)],fill=255)
gl=gl.filter(ImageFilter.GaussianBlur(3))
bg=Image.composite(Image.new('RGB',(w,h),(255,250,235)),bg,gl)
bg=bg.resize((W,H),Image.LANCZOS)
bg.save('retro_games.png',optimize=True)
