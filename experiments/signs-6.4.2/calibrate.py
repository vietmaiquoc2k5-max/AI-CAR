"""Create representative calibration inputs exclusively from the training split."""
import hashlib,json,zipfile
from pathlib import Path
import cv2
import numpy as np
P=Path(__file__).resolve().parent
with zipfile.ZipFile(P.parent/"vtsr-android-5.5/traffic-sign-detection-vietnam.zip") as z:
    names=sorted(n for n in z.namelist() if n.startswith("dataset/train/images/") and n.endswith(".jpg"))
    names=sorted(names,key=lambda n: hashlib.sha256(n.encode()).digest())
    coverage = {
        n: {int(line.split()[0]) for line in z.read(n.replace("/images/", "/labels/")[:-4]+".txt").splitlines() if line.strip()}
        for n in names
    }
    remaining = set(range(82))
    selected = []
    while remaining:
        chosen = max(names, key=lambda n: len(coverage[n] & remaining))
        assert coverage[chosen] & remaining, "Training split does not cover every class"
        selected.append(chosen)
        remaining -= coverage[chosen]
    names = selected + [n for n in names if n not in selected][:64-len(selected)]
    samples=[]
    for n in names:
        im=cv2.imdecode(np.frombuffer(z.read(n),np.uint8),cv2.IMREAD_COLOR)
        h,w=im.shape[:2]; scale=640/max(h,w); nh,nw=round(h*scale),round(w*scale)
        padded=np.full((640,640,3),114,np.uint8)
        y,x=(640-nh)//2,(640-nw)//2
        padded[y:y+nh,x:x+nw]=cv2.resize(im,(nw,nh))
        samples.append(padded[:,:,::-1].astype(np.float32)/255)
    target=P/"models/calibration-v2.npy"
    if not target.exists(): np.save(target,np.stack(samples))
    (P/"calibration-v2.json").write_text(json.dumps(dict(split="train",images=names),indent=2))
