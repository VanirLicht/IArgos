"""Compara el MechDog simulado en MuJoCo con el sensor del perro real en las 15 animaciones de fábrica.

Reproduce la misma prueba que se grabó en el perro (animaciones/imu/*.txt):
  pose de pie, esperar 1.8 s, reproducir los fotogramas con el movimiento gradual del firmware
  (set_servo: rampa lineal durante la duración del fotograma), seguir 1.2 s.
Compara cabeceo = atan2(ax, az) y alabeo = atan2(ay, az) del acelerómetro, restando la base de las
2 primeras lecturas, igual que el modo #calibrar del editor.

Uso:  python validar.py [nombre_animacion ...]
"""
import json, math, os, sys
import numpy as np
import mujoco
import mechdog

AQUI = os.path.dirname(os.path.abspath(__file__))
ANIM = os.path.join(AQUI, "..", "animaciones")
ACCIONES = json.load(open(os.path.join(ANIM, "acciones_fabrica.json")))


def leer_real(nombre):
    filas = [l.split() for l in open(os.path.join(ANIM, "imu", nombre + ".txt"))]
    a = np.array([[float(x) for x in f] for f in filas if len(f) == 4])
    cab = np.degrees(np.arctan2(a[:, 1], a[:, 3]))
    alab = np.degrees(np.arctan2(a[:, 2], a[:, 3]))
    return a[:, 0], cab - cab[:2].mean(), alab - alab[:2].mean()


def simular(m, nombre, cola_ms=1200, filtro_ms=40):
    """Devuelve tiempos (ms desde el inicio de la animación), cabeceo y alabeo simulados."""
    d = mujoco.MjData(m)
    objetivo = mechdog.pulsos_a_angulos(mechdog.P0)
    d.qpos[7:] = objetivo
    d.ctrl[:] = objetivo
    mujoco.mj_forward(m, d)
    d.qpos[2] -= min(d.geom(f"pie_{n}").xpos[2] for n in ("di", "ti", "dd", "td")) - 0.004
    # Asentarse de pie
    for _ in range(1800):
        mujoco.mj_step(m, d)
    # Rampas del firmware: cada fotograma va del valor actual al nuevo en `Duration` ms
    tramos, t = [], 0
    actual = np.array(mechdog.P0, float)
    for f in ACCIONES[nombre]:
        nuevo = np.array(f["Servos"][:8], float)
        tramos.append((t, f["Duration"], actual, nuevo))
        actual, t = nuevo, t + f["Duration"]
    fin = t + cola_ms
    acel = m.sensor("acel").adr[0]
    ts, ac, filt = [], [], None
    a_f = 1 / filtro_ms                       # filtro de 1er orden (el sensor real promedia y vibra)
    for ms in range(fin):
        p = actual
        for t0, dur, a, b in tramos:
            if t0 <= ms < t0 + dur:
                p = a + (b - a) * (ms - t0 + 1) / dur
                break
        d.ctrl[:] = mechdog.pulsos_a_angulos(p)
        mujoco.mj_step(m, d)
        acc = d.sensordata[acel:acel + 3].copy()
        filt = acc if filt is None else filt + a_f * (acc - filt)
        ts.append(ms)
        ac.append(filt.copy())
    ac = np.array(ac)
    cab = np.degrees(np.arctan2(ac[:, 0], ac[:, 2]))
    alab = np.degrees(np.arctan2(ac[:, 1], ac[:, 2]))
    return np.array(ts), cab - cab[:2].mean(), alab - alab[:2].mean()


def comparar(m, nombres):
    res = {}
    for n in nombres:
        tr, cr, ar = leer_real(n)
        ts, cs, as_ = simular(m, n)
        i = np.clip(tr.astype(int), 0, len(ts) - 1)
        res[n] = (np.abs(cs[i] - cr).mean(), np.abs(as_[i] - ar).mean(), cr, cs[i])
    return res


if __name__ == "__main__":
    nombres = sys.argv[1:] or list(ACCIONES)
    m = mechdog.construir()
    res = comparar(m, nombres)
    print(f"{'animación':20s} {'cabeceo':>8s} {'alabeo':>8s}   máx real / máx simulado (cabeceo)")
    for n, (ec, ea, cr, cs) in res.items():
        print(f"{n:20s} {ec:7.1f}° {ea:7.1f}°   {cr[np.abs(cr).argmax()]:6.1f}° / {cs[np.abs(cs).argmax()]:6.1f}°")
    print(f"{'MEDIA':20s} {np.mean([r[0] for r in res.values()]):7.1f}° {np.mean([r[1] for r in res.values()]):7.1f}°")
