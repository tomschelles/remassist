import numpy as np,random,cv2,glob,os,csv
from multiprocessing import Pool
import gen
from gen import TYPES,VALS
B=None
def crop(o,bx,S=48):
    w,h=bx[2]-bx[0],bx[3]-bx[1]; s=max(w,h)*random.uniform(1.08,1.42); cx=(bx[0]+bx[2])/2+random.gauss(0,.05)*s; cy=(bx[1]+bx[3])/2+random.gauss(0,.05)*s
    M=np.float32([[S/s,0,S/2-cx*S/s],[0,S/s,S/2-cy*S/s]]); 
    if s>S*1.6: o=cv2.blur(o,(int(s/S),)*2)
    return cv2.warpAffine(o,M,(S,S),flags=cv2.INTER_LINEAR,borderMode=cv2.BORDER_REPLICATE)
def one(seed_n):
    global B
    seed,n=seed_n; random.seed(seed); np.random.seed(seed)
    if B is None: B=gen.bgs()
    X=np.zeros((n,48,48,3),np.uint8); Y=np.zeros((n,2),np.int16)
    for i in range(n):
        b=random.choice(B); S=168; y=random.randint(0,b.shape[0]-S); x=random.randint(0,b.shape[1]-S); p=b[y:y+S,x:x+S].astype(np.float32)/255
        t=random.choices(TYPES,[2.2,5,2.2,1,3.5,2.5,1.6,1.6,1,1,1,1,1,1,1,1])[0]; v=random.choice(VALS); z=random.triangular(15,110,30)
        if t=='none':
            o=gen.degrade(p); w=random.uniform(16,110); bx=(84-w/2,84-w/2,84+w/2,84+w/2)
            if random.random()<.4: # stuk van een bord: te slecht gekadreerd om te lezen
                tt=random.choice(TYPES[1:]); o,b2,_=gen.paste(p,tt,v,z*1.3,84,84); o=gen.degrade(o); q=(b2[2]-b2[0])*.45; dx,dy=random.choice([(1,0),(-1,0),(0,1),(0,-1)]); bx=(84+dx*q*1.5-q,84+dy*q*1.5-q,84+dx*q*1.5+q,84+dy*q*1.5+q)
        else:
            o,bx,ib=gen.paste(p,t,v,z,84,84); o=gen.degrade(o)
            if ib and random.random()<.25: bx=ib
        X[i]=(np.clip(crop(o,bx),0,1)*255); Y[i]=(TYPES.index(t),VALS.index(v) if t in('C43','C45','ZONE','ENDZONE') else -1)
    return X,Y
def real():
    X=[];Y=[]
    def rd(f): return cv2.cvtColor(cv2.resize(cv2.imread(f),(48,48),interpolation=cv2.INTER_AREA),cv2.COLOR_BGR2RGB)
    for f in glob.glob('bts/Training/*/*.ppm'):
        c=int(f.split('/')[-2]); t={32:1,51:12,52:13}.get(c,0); X.append(rd(f)); Y.append((t,-1))
    V={0:20,1:30,2:50,3:60,4:70,5:80,6:80,7:100,8:120}
    for c in range(43):
        fs=sorted(glob.glob(f'real/traffic_sign_detection_and_recognition/Train/{c}/*.png'))
        for f in fs[::3 if c in V else 5]:
            t=2 if c==6 else 3 if c==32 else 1 if c in V else 0; X.append(rd(f)); Y.append((t,VALS.index(V[c]) if c in V else -1))
    return np.array(X),np.array(Y,np.int16)
if __name__=='__main__':
    X,Y=real(); np.savez('real.npz',X=X,Y=Y); print('echt',X.shape,np.bincount(Y[:,0],minlength=16))
    with Pool(2) as p: R=p.map(one,[(100+i,2000) for i in range(50)],chunksize=1)
    X=np.concatenate([r[0] for r in R]); Y=np.concatenate([r[1] for r in R]); np.savez('syn.npz',X=X,Y=Y); print('nagemaakt',X.shape)
