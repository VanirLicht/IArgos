"""Mide pasos de física por segundo con MuJoCo nativo en el procesador, con varios hilos (plan B a MJX)."""
import os, sys, time
import numpy as np
import mujoco
from mujoco import rollout
import mechdog

n_hilos = int(sys.argv[1]) if len(sys.argv) > 1 else os.cpu_count()
n_perros, pasos = 256, 500
m = mechdog.construir()
m.opt.timestep = float(sys.argv[2]) if len(sys.argv) > 2 else 0.002
d = mujoco.MjData(m)
d.qpos[2] = 0.083
d.qpos[7:] = mechdog.pulsos_a_angulos(mechdog.P0)
estado0 = np.zeros(mujoco.mj_stateSize(m, mujoco.mjtState.mjSTATE_FULLPHYSICS))
mujoco.mj_getState(m, d, estado0, mujoco.mjtState.mjSTATE_FULLPHYSICS)
estados = np.tile(estado0, (n_perros, 1))
ctrl = np.tile(d.qpos[7:], (n_perros, pasos, 1))
datos = [mujoco.MjData(m) for _ in range(n_hilos)]
with rollout.Rollout(nthread=n_hilos) as r:
    r.rollout([m] * n_perros, datos, estados, ctrl)          # calentar
    t = time.time()
    est, _ = r.rollout([m] * n_perros, datos, estados, ctrl)
    s = time.time() - t
print(f"CPU {n_hilos} hilos dt={m.opt.timestep}: {n_perros * pasos / s:,.0f} pasos de física/s"
      f" = {n_perros * pasos * m.opt.timestep / s:,.0f} s simulados/s  (altura final {est[0, -1, 3]:.3f} m)")
