#!/system/bin/sh
# Corre en el Redmi: mide cada modelo YOLO con CPU (2/4/8 hilos), GPU y NNAPI.
cd /data/local/tmp/yolo
B=/data/local/tmp/benchmark_model
OUT=/data/local/tmp/yolo/resultados.txt
: > $OUT
estado() { echo "  bat=$(dumpsys battery | grep level | tr -dc 0-9)% temp=$(dumpsys battery | grep temperature | tr -dc 0-9) cpu6=$(cat /sys/devices/system/cpu/cpu6/cpufreq/scaling_cur_freq 2>/dev/null)" >> $OUT; }
for m in $(ls *.tflite | sort); do
  for cfg in "cpu2:--num_threads=2" "cpu4:--num_threads=4" "cpu8:--num_threads=8" "gpu:--use_gpu=true" "nnapi:--use_nnapi=true"; do
    name=${cfg%%:*}; flags=${cfg#*:}
    r=$($B --graph=$m $flags --num_runs=30 --warmup_runs=3 --max_secs=40 2>&1)
    avg=$(echo "$r" | grep -oE "Inference \(avg\): [0-9.e+]+" | tail -1 | grep -oE "[0-9.e+]+$")
    err=$(echo "$r" | grep -iE "error|failed|not supported" | head -1 | cut -c1-90)
    echo "$m | $name | avg_us=${avg:-NA} | $err" >> $OUT
    estado
  done
done
echo FIN >> $OUT
