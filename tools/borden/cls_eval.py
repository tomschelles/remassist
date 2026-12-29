import torch,numpy as np,cv2,glob
from cls_train import Cls
from gen import TYPES,VALS
m=Cls(); m.load_state_dict(torch.load('cls.pt')); m.eval()
fs=sorted(glob.glob('bts/Testing/*/*.ppm')); c=np.array([int(f.split('/')[-2]) for f in fs])
X=np.array([cv2.cvtColor(cv2.resize(cv2.imread(f),(48,48),interpolation=cv2.INTER_AREA),cv2.COLOR_BGR2RGB) for f in fs])
with torch.no_grad(): t,v=m(torch.from_numpy(X).permute(0,3,1,2).float()); t=t.softmax(1).numpy(); v=v.softmax(1).numpy()
P=t.argmax(1); ok=t.max(1)>.7; val=v.argmax(1); vo=v.max(1)>.6
for k,ty in((32,1),(51,12),(52,13)):
    q=c==k; print('echt',TYPES[ty],q.sum(),'juist type',(ok&(P==ty))[q].sum(), 'met waarde',(ok&vo&(P==ty))[q].sum())
q=~np.isin(c,[32,51,52]); acc=ok&(P>0)&(~np.isin(P,[1,4])|vo); w=q&acc; print('andere borden',q.sum(),'vals aanvaard',w.sum(),[(TYPES[P[i]],int(c[i])) for i in np.where(w)[0]][:20])
i=np.where(c==32)[0]; T=[]
for j in i:
    im=cv2.cvtColor(cv2.resize(X[j],(64,64)),cv2.COLOR_RGB2BGR); im=cv2.copyMakeBorder(im,0,18,0,0,0); cv2.putText(im,f"{VALS[val[j]]} {v[j].max():.2f}",(2,78),0,.4,(255,255,255) if ok[j]&vo[j]&(P[j]==1) else (0,0,255),1); T.append(im)
while len(T)%22: T.append(np.zeros_like(T[0]))
cv2.imwrite('e.png',np.vstack([np.hstack(T[a:a+22]) for a in range(0,len(T),22)]))
