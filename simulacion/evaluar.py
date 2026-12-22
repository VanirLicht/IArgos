"""Evalúa el controlador entrenado (modelos/politica.npz) y exporta su caminata como animación del editor.

Mide, en el perro nominal y en perros con variaciones:
  velocidad lograda vs pedida, caídas, % de tiempo en el aire por pie, temblor (cambios de dirección
  por segundo de cada servo) y velocidad máxima de los servos en µs/ms.
Escribe modelos/caminata_simulada.json, importable en el editor de animaciones ("Importar").

Uso (Windows o Ubuntu):  python evaluar.py
"""
import json, os
import numpy as np
import mujoco

import mechdog
import control as C
from politica import Politica

AQUI = os.path.dirname(os.path.abspath(__file__))
DIRG = np.array(mechdog.DIR) * mechdog.G


def a_pulsos(ang):
    return np.round(np.array(mechdog.P0) + np.degrees(ang) / DIRG).astype(int)


def correr(pol, cmd, segundos=20, variacion=None, semilla=1, controlador=True):
    m = mechdog.construir(); m.opt.timestep = C.DT_SIM
    d = mujoco.MjData(m)
    p = C.Perro(m, d)
    p.colocar()
    rng = np.random.default_rng(semilla)
    if variacion:
        m.geom_friction[:, 0] = variacion["friccion"]
        m.body_mass[1] *= variacion["masa"]
        m.actuator_gainprm[:, 0] *= variacion["servo"]; m.actuator_biasprm[:, 1] *= variacion["servo"]
        p.tau = variacion["tau"]
        p.sesgo = variacion.get("sesgo", 0.0)
    mujoco.mj_forward(m, d)
    ordenes, aire, cayo = [], [], False
    for k in range(int(segundos / C.DT)):
        a = pol(p.obs(cmd, rng)[None])[0] if controlador else np.zeros(8)
        p.ordenar(a, cmd)
        C.paso([p], m, d)
        if k == 100:
            x0, y0 = d.qpos[0], d.qpos[1]
        if k >= 100:
            ordenes.append(p.objetivo.copy()); aire.append(p.en_aire())
        R, *_ = p.estado()
        if R[2, 2] < 0.5:
            cayo = True; break
    if cayo or not ordenes:
        return dict(cayo=True)
    o = np.array(ordenes); t = len(o) * C.DT
    dif = np.diff(o, axis=0)
    cambios = ((np.sign(dif[1:]) != np.sign(dif[:-1])) & (np.abs(dif[1:]) > np.radians(0.3))).sum(0) / t   # reversas de más de 0.3°
    pul = np.array([a_pulsos(x) for x in o])
    return dict(cayo=False, vel=(d.qpos[0] - x0) / t, deriva=(d.qpos[1] - y0) / t, aire=np.mean(aire, 0) * 100,
                rumbo=np.degrees(p.rumbo_real()), lateral=d.qpos[1],
                temblor=cambios.mean(), vmax=np.abs(np.diff(pul, axis=0)).max() / 20, pulsos=pul)


if __name__ == "__main__":
    pol = Politica(os.path.join(AQUI, "modelos", "politica.npz"))
    print("20 s por prueba; 'giro' = rumbo final (+izq), 'lado' = cm que se salió de la línea recta")
    print(f"{'':16s} {'pedida':>7s} {'lograda':>8s} {'giro':>6s} {'lado':>7s}  {'temblor':>9s}  {'servo':>9s}   % en el aire (di ti dd td)")
    animaciones = {}
    for nombre, ctl in (("solo trote base", False), ("con controlador", True)):
        for cmd in (0.0, 0.05, 0.10, 0.15, 0.20):
            r = correr(pol, cmd, controlador=ctl)
            if r["cayo"]:
                print(f"{nombre:16s} {cmd * 100:5.0f}cm/s   SE CAYÓ"); continue
            print(f"{nombre:16s} {cmd * 100:5.0f}cm/s {r['vel'] * 100:6.1f}cm/s {r['rumbo']:5.1f}° {r['lateral'] * 100:5.1f}cm"
                  f"  {r['temblor']:5.1f}/s   {r['vmax']:5.1f}µs/ms   {np.round(r['aire']).astype(int)}")
            if ctl and cmd > 0:
                tramo = r["pulsos"][::2][:100]          # 4 s, fotogramas de 40 ms
                animaciones[f"caminata_ia_{int(cmd * 100)}cm_s"] = [
                    {"Servos": [int(v) for v in s] + [0, 0], "Duration": 40} for s in tramo]
    print("\nCon variaciones (controlador, 10 cm/s pedidos):")
    rng = np.random.default_rng(7)
    caidas, errores, giros = 0, [], []
    for j in range(20):
        var = dict(friccion=rng.uniform(0.3, 1.0), masa=rng.uniform(0.8, 1.25), servo=rng.uniform(0.7, 1.3),
                   tau=rng.uniform(0.025, 0.07), sesgo=rng.uniform(-0.003, 0.003))
        r = correr(pol, 0.10, variacion=var, semilla=j)
        if r["cayo"]:
            caidas += 1
        else:
            errores.append(abs(r["vel"] - 0.10)); giros.append(abs(r["rumbo"]))
    print(f"  20 perros distintos: {caidas} caídas, error medio de velocidad {np.mean(errores) * 100:.1f} cm/s,"
          f" giro en 20 s: medio {np.mean(giros):.1f}°, peor {np.max(giros):.1f}°")
    ruta = os.path.join(AQUI, "modelos", "caminata_simulada.json")
    json.dump(animaciones, open(ruta, "w"), indent=1)
    print("\nexportado", ruta, list(animaciones))
