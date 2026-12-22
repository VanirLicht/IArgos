#!/bin/bash
source ~/yolo_work/env/bin/activate
cd ~/yolo_work
python - <<'PY'
import shutil, glob
from ultralytics import YOLO
OUT="/mnt/c/Users/eliot/MechDog_IA/modelos"
res={}
for w in ["yolo11n"]:
    for sz in [320, 416]:
        for d in glob.glob(f"{w}_saved_model*"): shutil.rmtree(d, ignore_errors=True)
        f = YOLO(f"{w}.pt").export(format="tflite", imgsz=sz, int8=True, data="coco128.yaml")
        name=f"{w}_{sz}_int8_c128"; shutil.copy(f, f"{OUT}/{name}.tflite")
for name, sz in [("yolo11n_320_int8_c128",320),("yolo11n_416_int8_c128",416),("yolov8n_320_int8_c128",416)]:
    r = YOLO(f"{OUT}/{name}.tflite", task="detect").val(data="coco128.yaml", imgsz=int(name.split("_")[1]), batch=1, verbose=False, plots=False)
    res[name]=(r.box.map50, r.box.map, r.box.mr)
for k,v in res.items(): print("RES %-24s mAP50=%.3f mAP50-95=%.3f recall=%.3f" % (k,*v))
PY
