"""Evaluate an executable TFLite artifact with the same independent split and NMS."""
import argparse
from importlib.metadata import version
import json
import sys
from pathlib import Path
import numpy as np
from ai_edge_litert.interpreter import Interpreter
sys.path.insert(0,str(Path(__file__).resolve().parent))
import compare
base=compare.base

class Session:
    def __init__(self,path):
        self.interpreter=Interpreter(model_content=Path(path).read_bytes(),num_threads=4)
        self.interpreter.allocate_tensors()
        self.input=self.interpreter.get_input_details()[0]
        self.output=self.interpreter.get_output_details()[0]
        assert list(self.input["shape"]) == [1,640,640,3]
        assert list(self.output["shape"]) in ([1,86,8400],[1,8400,86])
    def run(self,_,inputs):
        x=inputs["images"].transpose(0,2,3,1)
        if self.input["dtype"] != np.float32:
            scale,zero=self.input["quantization"]
            assert scale>0
            bounds=np.iinfo(self.input["dtype"])
            x=np.clip(np.round(x/scale+zero),bounds.min,bounds.max).astype(self.input["dtype"])
        self.interpreter.set_tensor(self.input["index"],x)
        self.interpreter.invoke()
        y=self.interpreter.get_tensor(self.output["index"])
        if y.dtype!=np.float32:
            scale,zero=self.output["quantization"]
            assert scale>0
            y=(y.astype(np.float32)-zero)*scale
        if y.shape[1]!=86:y=y.transpose(0,2,1)
        assert np.isfinite(y).all()
        return [y]

class Detector(base.Detector):
    def __init__(self,path):
        self.size=640
        self.session=Session(path)
        self.input=type("Input",(),{"name":"images"})()

if __name__=="__main__":
    a=argparse.ArgumentParser();a.add_argument("--model",type=Path,required=True);a.add_argument("--output",type=Path,required=True);args=a.parse_args()
    manifest=json.loads((compare.PHASE/"split.json").read_text())
    selected=set(manifest["keep"])
    frames=base.test_frames
    base.test_frames=lambda:(r for r in frames() if r[0] in selected)
    base.Detector=lambda:Detector(args.model)
    base.MODEL=args.model
    base.evaluate(args.output, runtime_metadata={
        "runtime": "LiteRT Interpreter", "runtime_version": version("ai-edge-litert"),
        "onnxruntime": None, "threads": 4, "independent_split_sha256": base.digest(compare.PHASE/"split.json")
    })
