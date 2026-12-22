"""Mide cuánto se cae un controlador en cada tipo de terreno irregular (terreno.py).

Por tipo y dificultad: 48 perros distintos (con 24 el azar movía ±10 puntos) (peso, fricción, servos, retraso, sesgo del giroscopio),
velocidad pedida al azar 5–20 cm/s, 12 s cada uno. Reporta % de caídas y cuánto avanzó.

Uso:  python evaluar_terreno.py [modelos/politica.npz]
"""
import os, sys
import numpy as np
import mujoco

import control as C
import terreno as T
from politica import Politica

AQUI = os.path.dirname(os.path.abspath(__file__))
SEGUNDOS = 12


def episodio(args):
    ruta, tipo, dif, semilla = args
    rng = np.random.default_rng(semilla)
    pol = Politica(ruta)
    m = T.construir(); m.opt.timestep = C.DT_SIM
    d = mujoco.MjData(m)
    p = C.Perro(m, d)
    H = T.generar(tipo, dif, rng); T.poner(m, H)
    m.geom_friction[:, 0] = rng.uniform(0.3, 1.0)
    m.body_mass[p.cuerpo] *= rng.uniform(0.8, 1.25)
    k = rng.uniform(0.7, 1.3)
    m.actuator_gainprm[:, 0] *= k; m.actuator_biasprm[:, 1] *= k
    mujoco.mj_resetData(m, d)
    y0 = rng.uniform(-0.2, 0.2)
    p.colocar(T.INICIO, y0, z=T.altura(H, T.INICIO, y0))
    p.tau = rng.uniform(0.025, 0.07); p.sesgo = rng.uniform(-0.003, 0.003)
    cmd = rng.uniform(0.05, C.VEL_MAX)
    mujoco.mj_forward(m, d)
    for k in range(int(SEGUNDOS / C.DT)):
        o = p.obs(cmd, rng)
        p.ordenar(pol(o[None])[0], cmd)
        C.paso([p], m, d)
        R, v, w, z = p.estado()
        x, y = d.xpos[p.cuerpo, :2]
        if R[2, 2] < 0.5 or z - T.altura(H, x, y) < 0.035:
            return True, d.xpos[p.cuerpo, 0] - T.INICIO, cmd
    return False, d.xpos[p.cuerpo, 0] - T.INICIO, cmd


def evaluar(ruta, difs=(0.5, 1.0), n=48, imprimir=True):
    from multiprocessing import Pool
    res = {}
    with Pool(16) as pool:
        for dif in difs:
            for tipo in T.TIPOS:
                r = pool.map(episodio, [(ruta, tipo, dif, 1000 + s) for s in range(n)])
                caidas = np.mean([c for c, _, _ in r]) * 100
                avance = np.mean([a / (cmd * SEGUNDOS) for c, a, cmd in r if not c]) * 100 if not all(c for c, _, _ in r) else 0
                res[(tipo, dif)] = (caidas, avance)
                if imprimir:
                    print(f"  dificultad {dif:.1f}  {tipo:10s} caídas {caidas:4.0f}%   avance {avance:4.0f}% de lo pedido", flush=True)
    return res


if __name__ == "__main__":
    ruta = sys.argv[1] if len(sys.argv) > 1 else os.path.join(AQUI, "modelos", "politica.npz")
    print("controlador:", ruta)
    evaluar(ruta)
