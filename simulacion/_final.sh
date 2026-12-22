#!/bin/bash
# Exporta la versión entrenada y la compara: plano (ir derecho), recuperar el rumbo y terreno irregular.
# Uso: bash _final.sh v7
cd /mnt/c/Users/eliot/MechDog_IA/simulacion
PY=~/mechdog_sim/.venv/bin/python
V=${1:-v6}
mkdir -p modelos/$V
cp modelos/caminar.zip modelos/normalizacion.pkl modelos/$V/
$PY exportar_politica.py 2>&1 | tail -1
cp modelos/politica.npz modelos/$V/
echo "=== PLANO ($V)"
$PY evaluar.py 2>&1 | grep -v -i warn | tail -9
echo "=== RECUPERAR EL RUMBO"
$PY evaluar_rumbo.py modelos/v4/politica.npz modelos/v8/politica.npz modelos/$V/politica.npz 2>&1 | grep -v -i warn
echo "=== TERRENO ($V)"
$PY evaluar_terreno.py modelos/$V/politica.npz 2>&1 | tail -14
