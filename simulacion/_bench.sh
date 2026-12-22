cd /mnt/c/Users/eliot/MechDog_IA/simulacion
PY=~/mechdog_sim/.venv/bin/python
F='pinned host|Source Location|cuda_host_allocator|^\)$|^W[0-9]|^I[0-9]|Warning|warn'
for a in "1024 2 4 0.004" "4096 2 4 0.004"; do
  XLA_PYTHON_CLIENT_PREALLOCATE=false timeout 280 $PY -W ignore medir_velocidad.py $a 2>&1 | grep -v -E "$F" | tail -1
done
