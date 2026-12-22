#!/bin/bash
# Lanza entrenar_terreno.py desde Windows sin pelear con las comillas:  wsl -d Ubuntu-24.04 -- bash _entrenar_terreno.sh 20
cd /mnt/c/Users/eliot/MechDog_IA/simulacion
~/mechdog_sim/.venv/bin/python entrenar_terreno.py "${1:-20}" "${2:-v4}" 2>&1 | grep -v -i -E "warn|backward|engine"
