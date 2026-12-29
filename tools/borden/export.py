import torch,onnxruntime as ort,numpy as np,time
from det_train import Det,Exp
from cls_train import Cls
A='/home/claude/remassist/app/src/main/assets/'
D=Exp(Det()); D.m.load_state_dict(torch.load('det.pt')); D.eval()
class C2(torch.nn.Module):
    def __init__(s,m): super().__init__(); s.m=m
    def forward(s,x): t,v=s.m(x); return t.softmax(1),v.softmax(1)
c=Cls(); c.load_state_dict(torch.load('cls.pt')); c=C2(c).eval()
x=torch.rand(1,3,416,720)*255; y=torch.rand(1,3,48,48)*255
torch.onnx.export(D,x,A+'sign_detect.onnx',input_names=['image'],output_names=['cells'],opset_version=17,dynamo=False)
torch.onnx.export(c,y,A+'sign_read.onnx',input_names=['image'],output_names=['type','value'],opset_version=17,dynamo=False)
s=ort.InferenceSession(A+'sign_detect.onnx'); r=s.run(None,{'image':x.numpy()})[0]; print(r.shape,abs(r-D(x).detach().numpy()).max())
t=time.time(); [s.run(None,{'image':x.numpy()}) for _ in range(20)]; print((time.time()-t)/20*1e3,'ms')
s=ort.InferenceSession(A+'sign_read.onnx'); r=s.run(None,{'image':y.numpy()}); print(abs(r[0]-c(y)[0].detach().numpy()).max())
