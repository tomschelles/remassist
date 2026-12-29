import torch,torch.nn as nn,torch.nn.functional as F,numpy as np,glob,cv2,time,sys
torch.manual_seed(0); np.random.seed(0)
def cb(i,o,s=1,g=1,k=3): return nn.Sequential(nn.Conv2d(i,o,k,s,k//2,groups=g,bias=False),nn.BatchNorm2d(o),nn.ReLU(True))
class Cls(nn.Module):
    def __init__(s):
        super().__init__()
        s.f=nn.Sequential(cb(3,24),cb(24,32,2),cb(32,32,1,32),cb(32,64,1,1,1),cb(64,64,2),cb(64,64,1,64),cb(64,96,1,1,1),cb(96,96,2),cb(96,128,1,1,1),nn.Conv2d(128,64,1),nn.BatchNorm2d(64),nn.ReLU(True))
        s.d=nn.Dropout(.3); s.h=nn.Linear(64*36,128); s.t=nn.Linear(128,16); s.v=nn.Linear(128,12)
    def forward(s,x):
        x=x/127.5-1; h=F.relu(s.h(s.d(s.f(x).flatten(1)))); return s.t(h),s.v(h)
if __name__=='__main__':
    a=np.load('syn.npz'); b=np.load('real.npz'); rx,ry=b['X'],b['Y']
    rep=np.where((ry[:,0]==12)|(ry[:,0]==13),6,1); idx=np.repeat(np.arange(len(ry)),rep)
    X=np.concatenate([a['X'],rx[idx],rx[idx]]); Y=np.concatenate([a['Y'],ry[idx],ry[idx]]).astype(np.int64); del a
    X=torch.from_numpy(X).permute(0,3,1,2).contiguous(); Y=torch.from_numpy(Y); print(X.shape,flush=True)
    m=Cls(); print(sum(p.numel() for p in m.parameters())); E=int(sys.argv[1]); bs=256; n=len(X)
    o=torch.optim.AdamW(m.parameters(),2e-3,weight_decay=.02); sch=torch.optim.lr_scheduler.OneCycleLR(o,3e-3,total_steps=E*(n//bs)+1)
    for e in range(E):
        p=torch.randperm(n); t0=time.time(); L=0
        for i in range(0,n-bs,bs):
            j=p[i:i+bs]; x=X[j].float(); y=Y[j]
            x=x*(torch.rand(bs,1,1,1)*.6+.6)+(torch.rand(bs,1,1,1)*40-20)
            t,v=m(x.clamp(0,255)); l=F.cross_entropy(t,y[:,0],label_smoothing=.03)+F.cross_entropy(v,y[:,1],ignore_index=-1,label_smoothing=.03)
            o.zero_grad(); l.backward(); o.step(); sch.step(); L+=l.item()
        print(e,L/(n//bs),f'{time.time()-t0:.0f}s',flush=True); torch.save(m.state_dict(),'cls.pt')
