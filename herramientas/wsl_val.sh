#!/bin/bash
# Recalibra INT8 con coco128 y compara mAP de los modelos a 320 px.
source ~/yolo_work/env/bin/activate
cd ~/yolo_work
OUT=/mnt/c/Users/eliot/MechDog_IA/modelos
python - <<'PY'
import shutil, glob, os
from ultralytics import YOLO
OUT="/mnt/c/Users/eliot/MechDog_IA/modelos"
for d in glob.glob("yolov8n_saved_model*"): shutil.rmtree(d, ignore_errors=True)
f = YOLO("yolov8n.pt").export(format="tflite", imgsz=320, int8=True, data="coco128.yaml")
print("EXPORT", f)
shutil.copy(f, f"{OUT}/yolov8n_320_int8_c128.tflite")
res = {}
for name in ["yolov8n_320_fp32", "yolov8n_320_int8", "yolov8n_320_int8_c128"]:
    m = YOLO(f"{OUT}/{name}.tflite", task="detect")
    r = m.val(data="coco128.yaml", imgsz=320, batch=1, verbose=False, plots=False)
    res[name] = (r.box.map50, r.box.map, r.box.mr)
for k,v in res.items(): print("RES %-24s mAP50=%.3f mAP50-95=%.3f recall=%.3f" % (k, *v))
PY
