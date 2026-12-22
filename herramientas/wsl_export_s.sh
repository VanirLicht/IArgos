#!/bin/bash
# Exporta yolo11s (más preciso que 11n) a INT8 calibrado con coco128 y lo valida contra yolo11n 416.
source ~/yolo_work/env/bin/activate
cd ~/yolo_work
python - <<'PY'
import shutil, glob
from ultralytics import YOLO
OUT="/mnt/c/Users/eliot/MechDog_IA/modelos"
for sz in [320, 416]:
    for d in glob.glob("yolo11s_saved_model*"): shutil.rmtree(d, ignore_errors=True)
    f = YOLO("yolo11s.pt").export(format="tflite", imgsz=sz, int8=True, data="coco128.yaml")
    shutil.copy(f, f"{OUT}/yolo11s_{sz}_int8_c128.tflite")
for name in ["yolo11n_416_int8_c128", "yolo11s_320_int8_c128", "yolo11s_416_int8_c128"]:
    sz = int(name.split("_")[1])
    r = YOLO(f"{OUT}/{name}.tflite", task="detect").val(data="coco128.yaml", imgsz=sz, batch=1, verbose=False, plots=False)
    print("RES %-24s mAP50=%.3f mAP50-95=%.3f recall=%.3f" % (name, r.box.map50, r.box.map, r.box.mr))
PY
