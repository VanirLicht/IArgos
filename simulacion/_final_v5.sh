#!/bin/bash
# Exporta la v5, la compara con la v4 en terreno irregular y graba el video del recorrido.
cd /mnt/c/Users/eliot/MechDog_IA/simulacion
PY=~/mechdog_sim/.venv/bin/python
$PY exportar_politica.py 2>&1 | tail -1
cp modelos/politica.npz modelos/v5/
echo "--- v5"
$PY evaluar_terreno.py modelos/v5/politica.npz 2>&1 | tail -14
echo "--- v4 (mismo terreno, ladera 7 grados)"
$PY evaluar_terreno.py modelos/v4/politica.npz 2>&1 | tail -14
