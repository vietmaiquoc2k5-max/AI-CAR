"""Store constant float weights as FP16, with explicit FP32 dequantization ops."""
import copy
from pathlib import Path
import flatbuffers
import numpy as np
from tensorflow.lite.python import schema_py_generated as schema

P=Path(__file__).resolve().parent
source=P/"models/tflite-float/signs-640_float32.tflite"
target=P/"models/signs-640-weights-fp16.tflite"
if target.exists():
    raise FileExistsError(target)
model=schema.ModelT.InitFromObj(schema.Model.GetRootAsModel(source.read_bytes(),0))
opcode=schema.OperatorCodeT()
opcode.builtinCode=schema.BuiltinOperator.DEQUANTIZE
opcode.deprecatedBuiltinCode=schema.BuiltinOperator.DEQUANTIZE
opcode.version=2
opcode_index=len(model.operatorCodes)
model.operatorCodes.append(opcode)
converted=0
for graph in model.subgraphs:
    operations=[]
    for index,tensor in enumerate(list(graph.tensors)):
        if tensor.type != schema.TensorType.FLOAT32 or not tensor.buffer:
            continue
        data=model.buffers[tensor.buffer].data
        if data is None or len(data)==0:
            continue
        values=np.frombuffer(bytes(data),dtype="<f4").astype("<f2")
        if not np.isfinite(values).all():
            raise ValueError("A constant cannot be represented in FP16")
        buffer=schema.BufferT()
        buffer.data=np.frombuffer(values.tobytes(),dtype=np.uint8)
        model.buffers.append(buffer)
        compressed=copy.deepcopy(tensor)
        compressed.type=schema.TensorType.FLOAT16
        compressed.buffer=len(model.buffers)-1
        compressed.name=(tensor.name or b"constant")+b"_fp16"
        new_index=len(graph.tensors)
        graph.tensors.append(compressed)
        tensor.buffer=0
        op=schema.OperatorT()
        op.opcodeIndex=opcode_index
        op.inputs=np.asarray([new_index],np.int32)
        op.outputs=np.asarray([index],np.int32)
        operations.append(op)
        converted+=1
    graph.operators=operations+graph.operators
used={0}
for graph in model.subgraphs:
    used.update(t.buffer for t in graph.tensors)
for entry in model.metadata or []:
    used.add(entry.buffer)
used.update(model.metadataBuffer if model.metadataBuffer is not None else [])
indices=sorted(used)
mapping={old:new for new,old in enumerate(indices)}
model.buffers=[model.buffers[i] for i in indices]
for graph in model.subgraphs:
    for tensor in graph.tensors:
        tensor.buffer=mapping[tensor.buffer]
for entry in model.metadata or []:
    entry.buffer=mapping[entry.buffer]
if model.metadataBuffer is not None:
    model.metadataBuffer=np.asarray([mapping[int(i)] for i in model.metadataBuffer],np.int32)
builder=flatbuffers.Builder(32*1024*1024)
root=model.Pack(builder)
builder.Finish(root,file_identifier=b"TFL3")
target.write_bytes(builder.Output())
print("FP16 constants",converted,"bytes",target.stat().st_size)
