import det_eval as E,cv2,glob,random,numpy as np,time,torch,collections
from cls_train import Cls
import gen
R0=E.read
def read(im,b):
    r=R0(im,b)
    return None if r and r[1] is None and r[2]<.85 else r
random.seed(1); np.random.seed(1); B=gen.bgs(); fs=sorted(glob.glob('bts/Testing/00032/*.ppm'))
for lo,hi in((22,28),(28,40),(40,70)):
    f=g=0
    for p in random.sample(fs,150):
        o=cv2.cvtColor(cv2.imread(p),cv2.COLOR_BGR2RGB); z=random.uniform(lo,hi); k=z/max(o.shape[:2])*1.15; o=cv2.resize(o,None,fx=k,fy=k,interpolation=cv2.INTER_AREA if k<1 else cv2.INTER_LINEAR)
        b=random.choice(B); y=random.randint(0,b.shape[0]-256); x=random.randint(0,b.shape[1]-256); im=b[y:y+256,x:x+256].copy(); im[100:100+o.shape[0],100:100+o.shape[1]]=o
        h=[q for q in E.boxes(im) if 90<(q[0]+q[2])/2<110+o.shape[1] and 90<(q[1]+q[3])/2<110+o.shape[0]]; f+=bool(h); g+=any((read(im,q) or [0])[0]=='C43' for q in h)
    print(f'echte C43 {lo}-{hi}px: gevonden {f/150:.0%} als C43 gelezen {g/150:.0%}',flush=True)
for p in sorted(glob.glob('real/Traffic*Belgium*/code/Dataset/input/*.jpg')):
    im=cv2.cvtColor(cv2.imread(p),cv2.COLOR_BGR2RGB); print(p[-10:],[(read(im,b),[int(v) for v in b[:4]]) for b in E.boxes(im)],flush=True)
# hele rit met de stemregel, 10 beelden/s
FAM={'C43':1,'C45':1,'C46':1,'ZONE':2,'ENDZONE':2,'F1':3,'F3':3}; V=collections.deque(); acc=[]; last=None; n=0; t0=time.time()
cap=cv2.VideoCapture('/home/claude/dl/train.mp4'); i=0
while time.time()-t0<400 and cap.grab():
    if i%2==0:
        _,x=cap.retrieve(); x=cv2.cvtColor(x,cv2.COLOR_BGR2RGB)[0:384]; t=i/20; n+=1
        while V and t-V[0][0]>2: V.popleft()
        s=[(read(x,b),b) for b in E.boxes(x)]; s=[(r,b) for r,b in s if r]
        for r,b in s: V.append((t,r[:2],r[2]*min(2,max(.5,max(b[2]-b[0],b[3]-b[1])/32))))
        S=collections.defaultdict(lambda:[0,0])
        for _,k,w in V: S[k][0]+=w; S[k][1]+=1
        for k in {r[:2] for r,_ in s}:
            if S[k][0]>=2.4 and S[k][1]>=3 and all(S[k][0]>=1.6*q[0] for m,q in S.items() if m!=k and FAM.get(m[0],4)==FAM.get(k[0],4)):
                if last!=k: acc.append((k,round(t)))
                last=k
    i+=1
print(f'rit: {i/20:.0f} s bekeken, aanvaarde borden (allemaal vals):',acc)
