#!/bin/sh
# Editor de animaciones IArgos (MechDog) en Linux o Mac: servidor local + navegador.
cd "$(dirname "$0")"
python3 servidor.py &
sleep 2
URL=http://127.0.0.1:8765/editor/
if command -v xdg-open >/dev/null; then xdg-open "$URL"; else open "$URL"; fi
wait
