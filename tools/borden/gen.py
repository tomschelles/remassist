import cv2,glob,numpy as np,random,functools
from PIL import Image,ImageDraw,ImageFont
cv2.setNumThreads(1)
TYPES=['none','C43','C45','C46','ZONE','ENDZONE','F1','F3','F5','F7','F9','F11','F12a','F12b','F111','F113']
VALS=[10,20,30,40,50,60,70,80,90,100,110,120]
ff=lambda p:[f for f in glob.glob('/usr/share/fonts/truetype/google-fonts/**/*.ttf',recursive=True) if any(q in f for q in p) and 'Italic' not in f]
FONTS=ff(['Barlow-SemiBold','Barlow-Bold','BarlowSemiCondensed-Bold','BarlowSemiCondensed-SemiBold','Overpass[','RobotoCondensed','Roboto['])+['/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf']
@functools.lru_cache(None)
def font(p,s):
    f=ImageFont.truetype(p,s)
    try: f.set_variation_by_axes([700 if a['name'] in (b'Weight','Weight',b'wght') else a['default'] for a in f.get_variation_axes()])
    except Exception: pass
    return f
TP={n[4:-4]:cv2.cvtColor(cv2.imread(n),cv2.COLOR_BGR2RGB) for n in glob.glob('tpl/*.png')}
def rmask(h,w,r):
    im=Image.new('L',(w,h),0); ImageDraw.Draw(im).rounded_rectangle((0,0,w-1,h-1),r,fill=255); return np.array(im)
def text(d,xy,s,h,fill,maxw):
    p=random.choice(FONTS); f=font(p,int(h*1.38)); b=d.textbbox((0,0),s,font=f)
    sc=min(1,maxw/(b[2]-b[0])); 
    if sc<1: f=font(p,int(h*1.38*sc))
    d.text(xy,s,font=f,fill=fill,anchor='mm')
def disc(v,end=False,plain=False,S=200):
    im=Image.new('RGB',(S,S),(255,255,255)); d=ImageDraw.Draw(im); c=S/2
    km=random.random()<.35 and not end
    if end:
        d.ellipse((1,1,S-2,S-2),outline=(0,0,0),width=random.choice([2,3,5]))
        if v: text(d,(c,c),str(v),S*random.uniform(.36,.48),(random.randint(0,190),)*3,S*.76)
    else:
        w=S*random.uniform(.10,.155); d.ellipse((0,0,S-1,S-1),fill=(255,0,0)); d.ellipse((w,w,S-1-w,S-1-w),fill=(255,255,255))
        text(d,(c,c-(S*.05 if km else 0)),str(v),S*random.uniform(.34,.46),(0,0,0),S-2*w-S*.07)
        if km: text(d,(c,S*.76),'km',S*.09,(0,0,0),S*.3)
    a=np.array(im)
    m=np.zeros((S,S),np.uint8); cv2.circle(m,(S//2,S//2),S//2-1,255,-1,cv2.LINE_AA)
    if end and not plain:
        l=np.zeros((S,S),np.uint8); n=random.choice([1,1,1,4,5]); t=S*(random.uniform(.1,.18) if n==1 else .03)
        for i in range(n):
            o=(i-(n-1)/2)*S*.055; cv2.line(l,(int(S*.05+o),int(S*.95+o)),(int(S*.95+o),int(S*.05+o)),255,max(2,int(t)),cv2.LINE_AA)
        a=np.where((l[...,None]>127)&(m[...,None]>0),0,a).astype(np.uint8)
    return a,m
def zone(v,end):
    W,H=220,int(220*random.choice([1.5,1.5,1.35,1.25])); im=Image.new('RGB',(W,H),(255,255,255)); d=ImageDraw.Draw(im)
    d.rounded_rectangle((5,5,W-6,H-6),14,outline=(0,0,0),width=5)
    dy=H*random.uniform(.42,.54) if H>300 else H*.6; D=int(W*random.uniform(.68,.78)); g=(random.randint(120,190),)*3 if end else (0,0,0)
    top=random.random()<.88; ty=(dy-D/2)/2+4 if top else (dy+D/2+H)/2-3
    text(d,(W/2,ty),'ZONE',min(W*.16,abs(ty if top else H-ty)*1.0),g,W*.75)
    dd,dm=disc(v,end,plain=True,S=D); a=np.array(im); x,y=(W-D)//2,min(H-D-8,max(8,int(dy-D/2)))
    if end: dd=np.where(dd<100,np.uint8(150),dd) if random.random()<.5 else dd
    r=a[y:y+D,x:x+D]; a[y:y+D,x:x+D]=np.where(dm[...,None]>127,dd,r)
    if end: cv2.line(a,(12,H-12),(W-12,12),(0,0,0),random.randint(10,20),cv2.LINE_AA)
    return a,rmask(H,W,16),(x,y,x+D,y+D)
NAMES='HERSELT AARSCHOT Westerlo Geel Arendonk Mol LAAKDAL Tongerlo Hulshout HEIST-OP-DEN-BERG Malle Turnhout Diest Leuven TESSENDERLO Averbode Olen Lier Balen Retie NAMUR Wavre Huy'.split()
def town(end):
    a=TP['F1a'] if random.random()<.65 or not end else TP['F3b']; a=a.copy(); H,W=a.shape[:2]
    if a.shape==TP['F1a'].shape and not np.array_equal(a,TP['F3b']):
        im=Image.fromarray(a); d=ImageDraw.Draw(im); d.rectangle((40,22,W-40,88),fill=(255,255,255))
        if random.random()<.85: text(d,(W/2,56),random.choice(NAMES),H*random.uniform(.14,.2),(0,0,0),W*.8)
        a=np.array(im)
    if random.random()<.4: # zonder naam
        c=TP['F3b'].copy(); red=(c[...,0].astype(int)-c[...,1])>60
        if not end: a=TP['F1a'].copy(); a[28:85,45:W-45]=255
    if end and not ((a[...,0].astype(int)-a[...,1])>90).sum()>500: cv2.line(a,(12,H-12),(W-12,12),(255,0,0),random.randint(12,22),cv2.LINE_AA)
    if random.random()<.25: a=cv2.resize(a,(W,int(H*random.uniform(.75,1.4))))
    return a,rmask(a.shape[0],a.shape[1],26)
def recolor(a):
    f=a.astype(np.float32)/255; r,g,b=f[...,0:1],f[...,1:2],f[...,2:3]
    red=np.clip(r-np.maximum(g,b),0,1); blue=np.clip(b-np.maximum(r,g),0,1); w=np.minimum(np.minimum(r,g),b)
    R=np.array([random.uniform(.6,.95),random.uniform(.03,.2),random.uniform(.05,.2)]); B=np.array([random.uniform(0,.15),random.uniform(.18,.42),random.uniform(.45,.8)])
    k=random.uniform(.0,.12); Wt=np.array([random.uniform(.85,1)]*3)*np.array([1,1,random.uniform(.85,1)])
    return np.clip(red*R+blue*B+w*(Wt-k)+k*(1-red-blue),0,1).astype(np.float32)
def sign(t,v=None):
    inner=None
    if t in('C43','C45'): a,m=disc(v,t=='C45')
    elif t=='C46': a,m=disc(None,True)
    elif t in('ZONE','ENDZONE'): a,m,inner=zone(v,t=='ENDZONE')
    elif t in('F1','F3'): a,m=town(t=='F3')
    else:
        a=TP[t]; r={'F5':32,'F7':32,'F9':20,'F11':20,'F12a':24,'F12b':24,'F111':32,'F113':32}[t]; m=rmask(a.shape[0],a.shape[1],r)
    return recolor(a),m.astype(np.float32)/255,inner
def paste(bg,t,v,size,cx,cy):
    """bg float RGB; plakt een bord met lange zijde size rond (cx,cy). Geeft kader en binnencirkel."""
    a,m,inner=sign(t,v); h,w=a.shape[:2]; s=size/max(h,w)
    q=max(1,int(1/s/1.5)); 
    if q>1: a=cv2.blur(a,(q,q)); m=cv2.blur(m,(q,q))
    j=.07; asp=random.uniform(.72,1.0); rot=np.deg2rad(random.gauss(0,4)); c,sn=np.cos(rot),np.sin(rot)
    P=np.float32([[0,0],[w,0],[w,h],[0,h]]); D=[]
    for x,y in P:
        X=((x-w/2)*asp+random.uniform(-j,j)*w*.5)*s; Y=((y-h/2)+random.uniform(-j,j)*h*.5)*s; D.append([cx+c*X-sn*Y,cy+sn*X+c*Y])
    D=np.float32(D); H=cv2.getPerspectiveTransform(P,D); BH,BW=bg.shape[:2]
    A=cv2.warpPerspective(a,H,(BW,BH),flags=cv2.INTER_LINEAR); Mk=cv2.warpPerspective(m,H,(BW,BH),flags=cv2.INTER_LINEAR)[...,None]
    lum=random.choice([random.uniform(.25,.6),random.uniform(.5,1.0),random.uniform(.7,1.15)]); tint=np.float32([random.uniform(.9,1.08),1,random.uniform(.88,1.12)])
    if random.random()<.12: # schaduw
        g=np.linspace(random.uniform(.4,1),random.uniform(.6,1.1),BW,dtype=np.float32)[None,:,None]; A=A*g
    out=bg*(1-Mk)+np.clip(A*lum*tint,0,1)*Mk
    box=(D[:,0].min(),D[:,1].min(),D[:,0].max(),D[:,1].max()); ib=None
    if inner:
        q=cv2.perspectiveTransform(np.float32([[[inner[0],inner[1]],[inner[2],inner[1]],[inner[2],inner[3]],[inner[0],inner[3]]]]),H)[0]; ib=(q[:,0].min(),q[:,1].min(),q[:,0].max(),q[:,1].max())
    return out,box,ib
def degrade(x):
    if random.random()<.7: x=cv2.GaussianBlur(x,(0,0),random.uniform(.3,1.3))
    if random.random()<.2:
        n=random.randint(2,5); k=np.zeros((n,n),np.float32); k[n//2]=1/n; x=cv2.filter2D(x,-1,k if random.random()<.6 else k.T)
    x=(x-.5)*random.uniform(.75,1.15)+.5+random.uniform(-.1,.08)
    x=x+np.random.normal(0,random.uniform(.003,.03),x.shape).astype(np.float32)
    x=np.clip(x,0,1)
    if random.random()<.4:
        _,b=cv2.imencode('.jpg',(x*255).astype(np.uint8),[1,random.randint(45,92)]); x=cv2.imdecode(b,1).astype(np.float32)/255
    return x
def rv(): return random.choice([10,20,30,30,40,50,50,50,60,70,70,70,80,90,90,100,110,120])
def bgs():
    L=[]
    for f,n,k in(('/home/claude/dl/project_video.mp4',1260,40),('/home/claude/dl/train.mp4',20400,220)):
        c=cv2.VideoCapture(f)
        for i in range(0,n,k):
            c.set(1,i); ok,x=c.read()
            if ok: L.append(cv2.cvtColor(x,cv2.COLOR_BGR2RGB))
    return L
if __name__=='__main__':
    random.seed(3); np.random.seed(3); B=bgs(); print(len(B),FONTS); rows=[]
    for t in TYPES[1:]:
        r=[]
        for i in range(12):
            b=random.choice(B); y=random.randint(0,b.shape[0]-130); x=random.randint(0,b.shape[1]-130); p=b[y:y+128,x:x+128].astype(np.float32)/255
            o,bx,ib=paste(p,t,rv(),random.choice([24,40,60,90]),64,64); r.append((degrade(o)*255).astype(np.uint8))
        rows.append(np.hstack(r))
    cv2.imwrite('g.png',cv2.cvtColor(cv2.resize(np.vstack(rows),None,fx=.8,fy=.8,interpolation=cv2.INTER_AREA),cv2.COLOR_RGB2BGR))
