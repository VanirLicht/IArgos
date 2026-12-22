"""Mide cuántos pasos de física por segundo da MJX con el MechDog (para elegir ajustes de la tarjeta)."""
import os, sys, time
import jax, jax.numpy as jp
import mujoco
from mujoco import mjx
import entrenar

n = int(sys.argv[1]) if len(sys.argv) > 1 else 1024
m = entrenar.modelo_mj()
if len(sys.argv) > 2:                 # iteraciones del solucionador, búsqueda de línea, paso (s)
    m.opt.iterations, m.opt.ls_iterations, m.opt.timestep = int(sys.argv[2]), int(sys.argv[3]), float(sys.argv[4])
mx = mjx.put_model(m)
d0 = mjx.make_data(mx).replace(qpos=jp.array(m.qpos0).at[2].set(0.083).at[7:].set(entrenar.mechdog.pulsos_a_angulos(entrenar.mechdog.P0)))
lote = jax.vmap(lambda _: d0)(jp.arange(n))


@jax.jit
def cien(d):
    return jax.lax.fori_loop(0, 100, lambda i, d: jax.vmap(lambda x: mjx.step(mx, x))(d), d)


lote = cien(lote); jax.block_until_ready(lote.qpos)
t = time.time()
for _ in range(5):
    lote = cien(lote)
jax.block_until_ready(lote.qpos)
s = time.time() - t
print(f"{jax.devices()[0]} it={m.opt.iterations} ls={m.opt.ls_iterations} dt={m.opt.timestep}  {n} perros: {n * 500 / s:,.0f} pasos de física/s = {n * 500 * m.opt.timestep / s:,.0f} s simulados/s  (altura {float(lote.qpos[0, 2]):.3f} m)")
