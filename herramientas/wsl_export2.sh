OUT=/mnt/c/Users/eliot/AppData/Local/Temp/claude/c9cfb88939963f36/3e6ea7d5-ab41-4917-9792-81b03244c452/scratchpad/yolo_export/out
cd ~/yolo_work && . env/bin/activate
python - "$OUT" <<'PY'
import sys, os, glob, shutil
from ultralytics import YOLO
OUT=sys.argv[1]
jobs=[('yolov8n',320),('yolov8n',640),('yolo11n',320)]
for w,sz in jobs:
    for prec,kw in [('int8',dict(int8=True,data='coco8.yaml')),('fp16',dict(half=True)),('fp32',{})]:
        for d in glob.glob(f'{w}_saved_model*')+glob.glob(f'{w}*litert*')+glob.glob(f'{w}*tflite*'):
            shutil.rmtree(d,ignore_errors=True) if os.path.isdir(d) else os.remove(d)
        try:
            p=YOLO(f'{w}.pt').export(format='tflite',imgsz=sz,**kw)
            dst=f'{OUT}/{w}_{sz}_{prec}.tflite'; shutil.copy(p,dst); print('->',os.path.basename(dst),os.path.getsize(dst),'from',os.path.basename(p))
        except Exception as e: print('FAIL',w,sz,prec,repr(e)[:150])
PY
