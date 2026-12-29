import torch,torch.nn as nn,torch.nn.functional as F,numpy as np,cv2,random,time,sys,glob
import gen
from gen import TYPES
from cls_train import cb
def ds(i,o,s=1,d=1): return nn.Sequential(nn.Conv2d(i,i,3,s,d,d,groups=i,bias=False),nn.BatchNorm2d(i),nn.ReLU(True),nn.Conv2d(i,o,1,bias=False),nn.BatchNorm2d(o),nn.ReLU(True))
class R(nn.Module):
    def __init__(s,c,d): super().__init__(); s.m=ds(c,c,1,d)
    def forward(s,x): return x+s.m(x)
class Det(nn.Module):
    """Uitvoer per vakje van 8 pixels: score (0..1) en afstanden tot links, boven, rechts, onder in pixels."""
    def __init__(s):
        super().__init__()
        s.f=nn.Sequential(cb(3,12,2),ds(12,32,2),R(32,1),ds(32,64,2),R(64,1),R(64,2),R(64,3),R(64,1),R(64,4),R(64,2),R(64,1),R(64,3)); s.o=nn.Conv2d(64,5,1); nn.init.constant_(s.o.bias[0:1],-4.6)
    def forward(s,x):
        y=s.o(s.f(x/127.5-1)); return y[:,:1],torch.exp(y[:,1:].clamp(-3,3))*16
class Exp(nn.Module):
    def __init__(s,m): super().__init__(); s.m=m
    def forward(s,x): a,b=s.m(x); return torch.cat([torch.sigmoid(a),b],1)
S=256; G=S//8
def load_other():
    L=[]
    for c in list(range(0,32))+list(range(33,51))+list(range(53,62)):
        for f in glob.glob(f'bts/Training/{c:05d}/*.ppm')[::6]: L.append(cv2.cvtColor(cv2.imread(f),cv2.COLOR_BGR2RGB))
    return L
def sample(B,O):
    b=random.choice(B); z=random.uniform(.55,1.0) if b.shape[0]>600 else random.uniform(.6,1.0); s=int(S*z) if random.random()<.6 else S
    y=random.randint(0,b.shape[0]-s); x=random.randint(0,b.shape[1]-s); p=cv2.resize(b[y:y+s,x:x+s],(S,S)).astype(np.float32)/255
    if random.random()<.5: p=p[:,::-1].copy()
    p=np.clip(p*random.uniform(.6,1.25),0,1)
    T=np.zeros((5,G,G),np.float32); I=np.ones((G,G),np.float32); used=[]
    def place(sz):
        for _ in range(12):
            cx,cy=random.uniform(sz*.3,S-sz*.3),random.uniform(sz*.3,S-sz*.3)
            if all(abs(cx-a)>(sz+q)*.55 or abs(cy-b)>(sz+q)*.55 for a,b,q in used): used.append((cx,cy,sz)); return cx,cy
    for _ in range(random.choice([0,1,1,2,2])): # andere borden: niet zoeken, maar ook niet bestraffen
        o=random.choice(O); sz=random.triangular(18,110,34); c=place(sz)
        if c:
            k=sz/max(o.shape[:2]); q=cv2.resize(o,None,fx=k,fy=k,interpolation=cv2.INTER_AREA).astype(np.float32)/255; h,w=q.shape[:2]; X,Y=int(c[0]-w/2),int(c[1]-h/2)
            x0,y0=max(0,X),max(0,Y); x1,y1=min(S,X+w),min(S,Y+h); p[y0:y1,x0:x1]=q[y0-Y:y1-Y,x0-X:x1-X]; I[max(0,y0//8-1):y1//8+2,max(0,x0//8-1):x1//8+2]=0
    for _ in range(random.choice([0,1,2,2,3,3])):
        sz=random.triangular(17,150,32); c=place(sz)
        if not c: continue
        t=random.choices(TYPES[1:],[5,2,1,3.5,2.5,2,2,1,1,1,1,1,1,1,1])[0]
        if random.random()<.5: xx=int(c[0]); w=max(1,int(sz*random.uniform(.04,.09))); cv2.rectangle(p,(xx-w//2,int(c[1])),(xx+w//2,min(S,int(c[1]+sz*4))),(random.uniform(.2,.7),)*3,-1)
        p,bx,_=gen.paste(p,t,gen.rv(),sz,*c); w,h=bx[2]-bx[0],bx[3]-bx[1]; mx,my=(bx[0]+bx[2])/2,(bx[1]+bx[3])/2
        gx=(np.arange(G)+.5)*8; a=(np.abs(gx-mx)<bx[2]*0+w/2); d=(np.abs(gx-my)<h/2); I[np.ix_(d,a)]=0
        a=np.abs(gx-mx)<max(w*.27,4.1); d=np.abs(gx-my)<max(h*.27,4.1)
        for j in np.where(d)[0]:
            for i in np.where(a)[0]: T[:,j,i]=(1,max(2,gx[i]-bx[0]),max(2,gx[j]-bx[1]),max(2,bx[2]-gx[i]),max(2,bx[3]-gx[j])); I[j,i]=1
    return (gen.degrade(p)*255).astype(np.uint8),T,I
class DS(torch.utils.data.IterableDataset):
    def __iter__(s):
        w=torch.utils.data.get_worker_info(); sd=int(time.time()*7)%10**6+w.id; random.seed(sd); np.random.seed(sd); B=gen.bgs(); O=load_other()
        while True: yield sample(B,O)
if __name__=='__main__':
    N=int(sys.argv[1]); m=Det(); print(sum(p.numel() for p in m.parameters())); m=m.to(memory_format=torch.channels_last)
    if len(sys.argv)>2: m.load_state_dict(torch.load(sys.argv[2]))
    o=torch.optim.AdamW(m.parameters(),3e-3,weight_decay=.01); sc=torch.optim.lr_scheduler.OneCycleLR(o,5e-3 if len(sys.argv)<3 else 2e-3,total_steps=N+1,pct_start=.1)
    it=iter(torch.utils.data.DataLoader(DS(),batch_size=24,num_workers=1,prefetch_factor=6)); t0=time.time(); A=[]
    for i in range(N):
        x,T,I=next(it); x=x.permute(0,3,1,2).float().contiguous(memory_format=torch.channels_last); s,b=m(x); y=T[:,:1]; I=I[:,None]
        pr=torch.sigmoid(s); bce=F.binary_cross_entropy_with_logits(s,y,reduction='none'); pt=pr*y+(1-pr)*(1-y); n=y.sum().clamp(min=1)
        lo=(bce*(1-pt)**2*(.75*y+.25*(1-y))*4*I).sum()/n
        g=T[:,1:]; iw=torch.min(b[:,0],g[:,0])+torch.min(b[:,2],g[:,2]); ih=torch.min(b[:,1],g[:,1])+torch.min(b[:,3],g[:,3]); inter=iw*ih
        u=(b[:,0]+b[:,2])*(b[:,1]+b[:,3])+(g[:,0]+g[:,2])*(g[:,1]+g[:,3])-inter; lb=((1-inter/u)*y[:,0]).sum()/n
        l=lo+lb; o.zero_grad(); l.backward(); nn.utils.clip_grad_norm_(m.parameters(),5); o.step(); sc.step(); A.append((lo.item(),lb.item()))
        if i%100==99: print(i+1,np.mean(A[-100:],0).round(3),f'{time.time()-t0:.0f}s',flush=True)
        if i%500==499: torch.save(m.state_dict(),'det.pt')
    torch.save(m.state_dict(),'det.pt'); print('klaar')
