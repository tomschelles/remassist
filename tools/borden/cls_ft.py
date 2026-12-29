import torch,numpy as np,random,cv2,glob,time,torch.nn.functional as F
import gen; from gen import *; from cls_data import crop; from cls_train import Cls
from PIL import Image,ImageDraw
random.seed(77); np.random.seed(77); torch.manual_seed(1); B=gen.bgs()
def weird(S=200):
    im=Image.new('RGB',(S,S),(255,255,255)); d=ImageDraw.Draw(im); c=S/2; w=S*random.uniform(.1,.155); d.ellipse((0,0,S-1,S-1),fill=(255,0,0)); d.ellipse((w,w,S-1-w,S-1-w),fill=(255,255,255))
    a=random.choice('23571'); b=random.choice(['5','0','2','8']); u=random.choice('tttm'); h=S*random.uniform(.36,.5); k=random.random(); K=(0,0,0)
    if k<.6: text(d,(c-S*.11,c),a,h,K,S*.4); text(d,(c+S*.15,c-h*.24),u,h*.42,K,S*.2); text(d,(c+S*.15,c+h*.3),b,h*.46,K,S*.2)
    elif k<.8: text(d,(c,c),random.choice([f'{a},{b}{u}',f'{a}{u}',f'{a},{b} {u}']),h*.8,K,S*.62)
    else: text(d,(c,c),random.choice(['25','35','15','45','P','STOP','7,5','2,1']),h*.9,K,S*.62)
    if random.random()<.25: # pijltjes van breedte/hoogte
        for q in((-1,0),(1,0)) if random.random()<.5 else ((0,-1),(0,1)): x,y=c+q[0]*S*.3,c+q[1]*S*.3; d.ellipse((x-9,y-9,x+9,y+9),fill=K)
    m=np.zeros((S,S),np.uint8); cv2.circle(m,(S//2,S//2),S//2-1,255,-1,cv2.LINE_AA); return recolor(np.array(im)),m.astype(np.float32)/255,None
S0=gen.sign; X=[];Y=[]
gen.sign=lambda t,v=None: weird() if t=='W' else S0(t,v)
for i in range(16000):
    b=random.choice(B); y=random.randint(0,b.shape[0]-168); x=random.randint(0,b.shape[1]-168); p=b[y:y+168,x:x+168].astype(np.float32)/255
    o,bx,_=gen.paste(p,'W',None,random.triangular(18,110,34),84,84); X.append((np.clip(crop(gen.degrade(o),bx),0,1)*255).astype(np.uint8)); Y.append((0,-1))
def aug(f):
    a=cv2.cvtColor(cv2.imread(f),cv2.COLOR_BGR2RGB); h,w=a.shape[:2]; s=max(h,w)*random.uniform(.88,1.2); M=np.float32([[48/s,0,24-(w/2+random.gauss(0,.04)*w)*48/s],[0,48/s,24-(h/2+random.gauss(0,.04)*h)*48/s]])
    return cv2.warpAffine(a if s<90 else cv2.blur(a,(int(s/48),)*2),M,(48,48),borderMode=cv2.BORDER_REPLICATE)
for c in range(62):
    fs=glob.glob(f'bts/Training/{c:05d}/*.ppm'); r={23:20,24:60,25:12,26:60,27:60,32:14,51:25,52:25}.get(c,3)
    for f in fs:
        for _ in range(r): X.append(aug(f)); Y.append(({32:1,51:12,52:13}.get(c,0),-1))
X=np.array(X); Y=np.array(Y,np.int16); print('extra',X.shape,flush=True)
a=np.load('syn.npz'); b=np.load('real.npz'); k=np.random.permutation(100000)[:60000]
X=torch.from_numpy(np.concatenate([X,a['X'][k],b['X']])).permute(0,3,1,2).contiguous(); Y=torch.from_numpy(np.concatenate([Y,a['Y'][k],b['Y']]).astype(np.int64)); n=len(X); E=3; bs=256; print(n,flush=True)
m=Cls(); m.load_state_dict(torch.load('cls.pt')); o=torch.optim.AdamW(m.parameters(),1e-3,weight_decay=.02); sc=torch.optim.lr_scheduler.OneCycleLR(o,1e-3,total_steps=E*(n//bs)+1,pct_start=.1)
for e in range(E):
    p=torch.randperm(n); t0=time.time(); L=0
    for i in range(0,n-bs,bs):
        j=p[i:i+bs]; x=(X[j].float()*(torch.rand(bs,1,1,1)*.6+.6)+(torch.rand(bs,1,1,1)*40-20)).clamp(0,255); y=Y[j]; t,v=m(x)
        l=F.cross_entropy(t,y[:,0],label_smoothing=.03)+F.cross_entropy(v,y[:,1],ignore_index=-1,label_smoothing=.03); o.zero_grad(); l.backward(); o.step(); sc.step(); L+=l.item()
    print(e,L/(n//bs),f'{time.time()-t0:.0f}s',flush=True)
torch.save(m.state_dict(),'cls2.pt'); print('klaar')
