"""Prueba la protección que corre DENTRO del perro (proteccion.py), sin la app.

Arranca su hilo desde el REPL y simula que la app manda "adelante" (_RUN_STEP = 3, _RUN_DIR = 3) durante
<segundos>. Imprime cada cambio de lo que decide el perro. Al final para todo.
Uso: python probar_proteccion.py COM8 [segundos]
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from mechdog_repl import Repl

PRUEBA = """
import proteccion, time, Hiwonder
try:
    _prot_on[0] = False
    time.sleep(0.2)
except NameError:
    pass
_prot_on = [True]
if proteccion.estado in ('listo', 'apagada'):
    Hiwonder.startMain(lambda: proteccion.vigilar(globals(), lambda: _prot_on[0]))
time.sleep(1.5)                      # aprende la postura en reposo
print('0 ms: estado', proteccion.estado, 'sonar', _SONER_DISTANCE)
_RUN_DIR = 3
_RUN_STEP = 3
t0 = time.ticks_ms(); antes = None
try:
    while time.ticks_diff(time.ticks_ms(), t0) < {ms}:
        ahora = (proteccion.estado, _RUN_DIR)
        if ahora != antes:
            print(time.ticks_diff(time.ticks_ms(), t0), 'ms: estado', ahora[0], 'RUN_DIR', ahora[1], 'sonar', _SONER_DISTANCE)
            antes = ahora
        time.sleep_ms(20)
finally:
    _RUN_DIR = 0
    time.sleep(0.3)
    _prot_on[0] = False
    print('fin; avisos:', proteccion.avisos)
"""

if __name__ == "__main__":
    puerto = sys.argv[1]
    seg = float(sys.argv[2]) if len(sys.argv) > 2 else 8
    r = Repl(puerto)
    try:
        print(r.exec(PRUEBA.replace("{ms}", str(int(seg * 1000))), seg + 20).decode("utf-8", "replace"))
    finally:
        r.cerrar()
