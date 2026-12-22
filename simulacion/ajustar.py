"""Ajusta los parámetros físicos del modelo (servos y fricción) contra el sensor del perro real.

Objetivo igual que el editor: error medio por animación + 0.5 × la peor, para no sacrificar ninguna.
Uso:  python ajustar.py      (escribe el resultado en ajuste.json)
"""
import itertools, json, os, time
import numpy as np
import mechdog, validar

REJILLA = {
    "kp": [2.0, 4.0, 8.0, 16.0],
    "fuerza": [0.15, 0.25, 0.4],
    "friccion": [0.4, 0.8, 1.2],
    "amort": [0.01, 0.03, 0.1],
}


def objetivo(res):
    e = [r[0] + r[1] for r in res.values()]
    return np.mean(e) + 0.5 * max(e)


if __name__ == "__main__":
    nombres = list(validar.ACCIONES)
    mejor, t0 = None, time.time()
    for kp, fuerza, fric, amort in itertools.product(*REJILLA.values()):
        mechdog.SERVO.update(kp=kp, fuerza=fuerza, amort=amort)
        res = validar.comparar(mechdog.construir(friccion=fric), nombres)
        o = objetivo(res)
        if mejor is None or o < mejor[0]:
            mejor = (o, dict(kp=kp, fuerza=fuerza, friccion=fric, amort=amort), res)
            print(f"{o:6.2f}  {mejor[1]}", flush=True)
    o, p, res = mejor
    print(f"\nlisto en {time.time() - t0:.0f} s. Mejor: {p}")
    for n, (ec, ea, *_ ) in res.items():
        print(f"  {n:20s} cab {ec:5.1f}°  alab {ea:5.1f}°")
    print(f"  {'MEDIA':20s} cab {np.mean([r[0] for r in res.values()]):5.1f}°  alab {np.mean([r[1] for r in res.values()]):5.1f}°")
    json.dump(p, open(os.path.join(validar.AQUI, "ajuste.json"), "w"), indent=1)
