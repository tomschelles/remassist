import torch,numpy as np,cv2,glob,sys,random
from det_train import Det,Exp
from cls_train import Cls
from gen import TYPES,VALS
import gen
D=Exp(Det()); D.m.load_state_dict(torch.load('det.pt')); D.eval(); C=Cls(); C.load_state_dict(torch.load('cls.pt')); C.eval()
def boxes(im,th=.4):
    h,w=im.shape[:2]; h8,w8=h//32*32,w//32*32
    with torch.no_grad(): o=D(torch.from_numpy(im[:h8,:w8].copy()).permute(2,0,1)[None].float())[0].numpy()
    ys,xs=np.where(o[0]>th); r=[]
    for j,i in zip(ys,xs):
        x,y=(i+.5)*8,(j+.5)*8; b=(x-o[1,j,i],y-o[2,j,i],x+o[3,j,i],y+o[4,j,i],o[0,j,i])
        if b[2]-b[0]>=9 and b[3]-b[1]>=14: r.append(b)
    r.sort(key=lambda b:-b[4]); k=[]
    for b in r:
        def iou(a):
            iw=min(a[2],b[2])-max(a[0],b[0]); ih=min(a[3],b[3])-max(a[1],b[1]); 
            if iw<=0 or ih<=0: return 0
            return iw*ih/((a[2]-a[0])*(a[3]-a[1])+(b[2]-b[0])*(b[3]-b[1])-iw*ih)
        if all(iou(a)<=.35 for a in k): k.append(b)
    return k[:6]
def read(im,b):
    s=max(b[2]-b[0],b[3]-b[1])*1.25; cx,cy=(b[0]+b[2])/2,(b[1]+b[3])/2; M=np.float32([[48/s,0,24-cx*48/s],[0,48/s,24-cy*48/s]])
    c=cv2.warpAffine(im,M,(48,48),borderValue=(114,)*3)
    with torch.no_grad(): t,v=C(torch.from_numpy(c).permute(2,0,1)[None].float())
    t=t.softmax(1)[0]; v=v.softmax(1)[0]; i=int(t.argmax()); 
    if i==0 or t[i]<.7: return None
    if TYPES[i] in('C43','ZONE'):
        if v.max()<.6: return None
        return TYPES[i],VALS[int(v.argmax())],float(t[i]*v.max())
    return TYPES[i],None,float(t[i])
if __name__=='__main__':
    # valse alarmen op Amerikaanse beelden (geen enkel bord hoort erbij)
    fp=[];nb=n=0
    for f,N,k in(('/home/claude/dl/project_video.mp4',1260,20),('/home/claude/dl/train.mp4',20400,50)):
        cap=cv2.VideoCapture(f)
        for i in range(7,N,k):
            cap.set(1,i); ok,x=cap.read()
            if not ok: continue
            x=cv2.cvtColor(x,cv2.COLOR_BGR2RGB); n+=1
            for b in boxes(x):
                nb+=1; r=read(x,b)
                if r: fp.append((r,i,tuple(int(q) for q in b[:4])))
    print('beelden',n,'kaders',nb,'vals gelezen',len(fp),fp[:12])
    # nagemaakt: vinden en juist lezen per grootte
    random.seed(9); np.random.seed(9); B=gen.bgs()
    for z in(18,22,28,36,50,80,120):
        f=g=0;w=0;N=150
        for _ in range(N):
            b=random.choice(B); y=random.randint(0,b.shape[0]-256); x=random.randint(0,b.shape[1]-256); p=b[y:y+256,x:x+256].astype(np.float32)/255
            t=random.choice(TYPES[1:]); v=random.choice(VALS); cx,cy=random.uniform(70,186),random.uniform(70,186); o,bx,_=gen.paste(p,t,v,z,cx,cy); im=(gen.degrade(o)*255).astype(np.uint8)
            hit=[q for q in boxes(im) if abs((q[0]+q[2])/2-cx)<z*.35 and abs((q[1]+q[3])/2-cy)<z*.35]; f+=bool(hit)
            for q in hit[:1]:
                r=read(im,q)
                if r: ok=r[0]==t and (t not in('C43','ZONE') or r[1]==v); g+=ok; w+=not ok
        print(f'{z}px gevonden {f/N:.0%} juist {g/N:.0%} fout {w/N:.0%}')
