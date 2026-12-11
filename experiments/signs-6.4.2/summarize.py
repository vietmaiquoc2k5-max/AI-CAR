"""Build aggregate and per-class comparisons from completed reports."""
import csv, json
from pathlib import Path
P=Path(__file__).resolve().parent
rows=[]
classes=[]
for name in ("baseline","optimized-640","signs-640","signs-512","signs-416","tflite-float32","tflite-float16","tflite-int8","tflite-tf-float16","tflite-weights-fp16"):
    path=P/"output"/name/"report.json"
    if not path.exists(): continue
    verified=path.with_name("verified-report.json")
    r=json.loads((verified if verified.exists() else path).read_text(encoding="utf8"))
    t=r["total"];tp,fp,fn=t["tp"],t["fp"],t["fn"]
    rows.append(dict(model=name,images=r["samples"],precision=tp/(tp+fp),recall=tp/(tp+fn),
                     f1=2*tp/(2*tp+fp+fn),map50=r["map50"],map50_95=r["map50_95"],
                     p50_ms=r["latency_ms_p50_p95"][0],p95_ms=r["latency_ms_p50_p95"][1]))
    classes.extend(dict(model=name,**m) for m in r["per_class"])
priority = [row for row in classes if row["group"] == "T\u1ed1c \u0111\u1ed9" or row["id"] in (0,54,55,64)]
for name,values in (("comparison",rows),("per-class-comparison",classes),("priority-classes",priority)):
    if values:
        with (P/(name+".csv")).open("w",encoding="utf-8-sig",newline="") as f:
            w=csv.DictWriter(f,fieldnames=list(values[0]),lineterminator="\n")
            w.writeheader();w.writerows(values)
print(json.dumps(rows,indent=2))
