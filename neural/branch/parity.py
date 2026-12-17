"""Test the masked decision, not just raw prediction parity."""
import os,json,sys,subprocess
from pathlib import Path
import torch
import numpy as np
import onnx
import onnxruntime as ort
from .fit import model,D,tensors,read,A,arena,sha
from .fit import configure
from .host import HERE,OLD

class Decisions(torch.nn.Module):
    def __init__(self,pack):
        super().__init__()
        self.nets=torch.nn.ModuleList()
        for weights in pack['models']:
            m=model();m.load_state_dict(weights);self.nets.append(m)
        self.register_buffer('mu',pack['stats'][0]);self.register_buffer('scale',pack['stats'][1])
    def forward(self,x):
        vec=((x-self.mu)*self.scale).clamp(-4,4)
        raw=torch.stack([m(vec)for m in self.nets],dim=0)
        y=raw.mean(0)
        return y-.5*((raw-y).square().mean(0)).sqrt()
def run(label,build,datasets):
    torch.set_num_threads(1)
    job=A/'weights'/label
    spec=arena.read(job/'fit.json')
    configure(len(spec['moves'])-1)
    if spec['sha']!=sha(job/'moves.bin'):raise ValueError('wrong model')
    pack=torch.load(job/'moves.pt',map_location='cpu',weights_only=True)
    clf=Decisions(pack).eval()
    env=job/'check'
    env.mkdir(exist_ok=True)
    obs=[r for n in datasets for r in read(n)]
    x=tensors(obs)[0]
    data=env/'obs.txt';target=env/'values.txt'
    data.write_text(''.join(str(r['mask'])+' '+' '.join(map(str,r['x']))+'\n'for r in obs),'utf8')
    java,lib=arena.paths()
    src=A/'build'/('town_roomX'+build)
    for file in ('Engagement.java','MoveNet.java'):
        if sha(src/'sources'/file)!=sha(HERE.parent/'town'/file):raise ValueError('source drift')
    cp=os.pathsep.join(map(str,[env,src/'classes',lib/'*']))
    subprocess.run([java.with_name('javac.exe'),'-proc:none','-encoding','UTF-8','-cp',cp,'-d',env,HERE/'ChoiceCheck.java'],check=True)
    subprocess.run([java,'-Dfield.net.moves='+str(job/'moves.bin'),'-cp',cp,'com.corrodinggames.rts.game.ai.custom.training.ChoiceCheck',
        data,target],check=True)
    got=torch.tensor(np.loadtxt(target),dtype=torch.float32)
    with torch.no_grad():expected=clf(x)
    path=job/'moves.onnx'
    torch.onnx.export(clf,(torch.zeros(1,D),),str(path),opset_version=17,dynamo=False,input_names=['state'],
          output_names=['advantage'],dynamic_axes={'state':{0:'windows'},'advantage':{0:'windows'}})
    onnx.checker.check_model(str(path))
    opts=ort.SessionOptions();opts.intra_op_num_threads=1
    engine=ort.InferenceSession(str(path),opts,providers=['CPUExecutionProvider'])
    onnx_values=torch.tensor(engine.run(None,{'state':x.numpy()})[0])
    mask=tensors(obs)[2]&pack['allowed']
    def selected(y):
        high,which=y.masked_fill(~mask,-100).max(1)
        return torch.where(high>pack['threshold'],which+1,0)
    mismatches=int(((selected(expected)!=got[:,0])|(selected(expected)!=selected(onnx_values))).sum())
    diffs=[float((expected-v).abs().max())for v in [got[:,1:],onnx_values]]
    if mismatches or not np.isfinite(diffs).all() or max(diffs)>1e-5:raise ValueError([mismatches,diffs])
    proof=dict(weights=spec['sha'],test_rows=len(obs),disagreements=mismatches,java=diffs[0],onnx=diffs[1],export=sha(path),
        inputs=datasets,build=build)
    arena.write(job/'parity.json',proof)
    print(proof)
if __name__=='__main__':run(sys.argv[1],sys.argv[2],sys.argv[3:])
