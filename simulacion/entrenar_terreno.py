"""v5: entrena al MechDog a no caerse en terreno irregular (terreno.py), partiendo del controlador v4.

Mismo controlador (ve solo acelerómetro, giroscopio, rumbo, sus correcciones, velocidad pedida y fase del paso:
camina "a ciegas", como el perro real), mismas recompensas que v4, pero:
  - cada episodio es un terreno nuevo al azar (plano, rugoso, rampas, ladera, escalones, piedras, mezcla)
  - currículo: cada perro tiene un nivel de dificultad; sube 0.05 si termina sin caerse y avanzando,
    baja 0.05 si se cae. La dificultad del episodio sale al azar entre 0 y su nivel, cargada a lo difícil.
  - la altura del cuerpo se mide respecto al terreno que tiene debajo.

Uso:  python entrenar_terreno.py [pasos_millones] [carpeta de modelos/ de donde parte, por omisión v4]
      parte de modelos/v4/ y guarda en modelos/ (caminar.zip, normalizacion.pkl) + entrenamiento.log
"""
import os, sys, time
import numpy as np
import mujoco

import control as C
import terreno as T
from entrenar_cpu import Caminar, AQUI, PASOS_EPISODIO

P_PLANO = 0.3        # v6: más episodios en plano (v5 tenía 10% y perdió precisión para ir derecho)
P_GIRO = 0.3         # v6: episodios que arrancan desviados hasta ±57° del rumbo pedido
N_PERROS = 12        # perros en paralelo (16 dejó a Windows sin memoria)
# v8: más práctica donde se cae (todas sus caídas son de lado). Orden de T.TIPOS[1:]: rugoso, rampas, ladera, escalones, piedras, mezcla
PESO_TIPOS = np.array([1.5, 1.0, 1.0, 0.7, 2.0, 2.0]); PESO_TIPOS = PESO_TIPOS / PESO_TIPOS.sum()


class CaminarTerreno(Caminar):
    def __init__(self, semilla=0, variar=True):
        super().__init__(semilla, variar)
        self.m = T.construir()
        self.m.opt.timestep = C.DT_SIM
        self.d = mujoco.MjData(self.m)
        self.perro = C.Perro(self.m, self.d)
        self.masa0 = self.m.body_mass[self.perro.cuerpo]
        self.gan0 = self.m.actuator_gainprm[:, 0].copy()
        self.ses0 = self.m.actuator_biasprm[:, 1].copy()
        self.nivel = 0.3
        self.H = None

    def reset(self, seed=None, options=None):
        if seed is not None:
            self.rng = np.random.default_rng(seed)
        r = self.rng
        tipo = "plano" if r.random() < P_PLANO else r.choice(T.TIPOS[1:], p=PESO_TIPOS)
        self.dif = self.nivel * np.sqrt(r.random())          # cargado a lo difícil (media 2/3 del nivel)
        self.H = T.generar(tipo, self.dif, r)
        T.poner(self.m, self.H)
        mujoco.mj_resetData(self.m, self.d)
        y0 = r.uniform(-0.2, 0.2)
        giro0 = r.uniform(-1.0, 1.0) if r.random() < P_GIRO else 0.0        # arranca desviado: aprende a regresar
        self.perro.colocar(T.INICIO, y0, ang=C.PIE + r.uniform(-0.03, 0.03, 8), z=T.altura(self.H, T.INICIO, y0), giro=giro0)
        if self.variar:
            self.m.geom_friction[:, 0] = r.uniform(0.3, 1.0)
            self.m.body_mass[self.perro.cuerpo] = self.masa0 * r.uniform(0.8, 1.25)
            k = r.uniform(0.7, 1.3)
            self.m.actuator_gainprm[:, 0] = self.gan0 * k
            self.m.actuator_biasprm[:, 1] = self.ses0 * k
            self.perro.tau = r.uniform(0.025, 0.07)
            self.perro.sesgo = r.uniform(-0.003, 0.003)     # v8: real tras calibrar quieto ~0.1 °/s (antes ±0.57 °/s)
        self.cmd = 0.0 if r.random() < 0.1 else r.uniform(0.03, C.VEL_MAX)
        self.n, self.suma_vel = 0, 0.0
        mujoco.mj_forward(self.m, self.d)
        for _ in range(5):
            C.paso([self.perro], self.m, self.d)
        return self.perro.obs(self.cmd, self.rng), {}

    def step(self, accion):
        antes = self.perro.accion.copy()
        self.perro.ordenar(accion, self.cmd)
        C.paso([self.perro], self.m, self.d)
        R, v, w, z = self.perro.estado()
        x, y = self.d.xpos[self.perro.cuerpo, :2]
        altura = z - T.altura(self.H, x, y)
        arriba = R[2, 2]
        a = self.perro.accion
        rumbo = self.perro.rumbo_real()
        seguir = np.exp(-((v[0] - self.cmd) ** 2) / 0.04 ** 2)
        r = (1.5 * seguir
             + 0.3 * np.exp(-(v[1] ** 2) / 0.03 ** 2)
             + 0.6 * np.exp(-(rumbo ** 2) / 0.08 ** 2)
             - 0.3 * min(abs(rumbo), 1.5)                       # lejos del rumbo: castigo que crece (sí hay hacia dónde mejorar)
             - 0.5 * w[2] ** 2
             - 1.0 * (1 - arriba)
             - 0.3 * np.sum((a - antes) ** 2)
             - 0.03 * np.sum(self.perro.correccion ** 2)
             - (0.2 * np.sum(a ** 2) if self.cmd <= 0.005 else 0.0)
             - 0.02 * (w[0] ** 2 + w[1] ** 2)
             - 1.0 * np.arctan2(R[2, 1], R[2, 2]) ** 2      # v8: ladearse (todas las caídas son de lado)
             - 0.05 * w[0] ** 2                             # v8: velocidad de ladeo
             - 2.0 * max(0.055 - altura, 0) / 0.02)
        caido = arriba < 0.5 or altura < 0.035
        if caido:
            r = -5.0
        self.n += 1
        self.suma_vel += v[0]
        fin = self.n >= PASOS_EPISODIO
        info = {}
        if caido or fin:
            vel = self.suma_vel / self.n
            if caido:
                self.nivel = max(0.0, self.nivel - 0.05)
            elif self.cmd < 0.005 or vel > 0.5 * self.cmd:
                self.nivel = min(1.0, self.nivel + 0.05)
            info = {"vel_media": vel, "cmd": self.cmd, "caido": float(caido),
                    "rumbo": abs(np.degrees(rumbo)), "nivel": self.nivel, "dif": self.dif}
        return self.perro.obs(self.cmd, self.rng), float(r), bool(caido), bool(fin), info


if __name__ == "__main__":
    import torch
    from stable_baselines3 import PPO
    from stable_baselines3.common.vec_env import SubprocVecEnv, VecNormalize, VecMonitor
    from stable_baselines3.common.callbacks import BaseCallback

    torch.set_num_threads(2)
    millones = float(sys.argv[1]) if len(sys.argv) > 1 else 20
    desde = sys.argv[2] if len(sys.argv) > 2 else "v4"       # carpeta de modelos/ de donde parte
    mod = os.path.join(AQUI, "modelos")
    log = open(os.path.join(AQUI, "entrenamiento.log"), "a")

    class Progreso(BaseCallback):
        def __init__(self):
            super().__init__(); self.t0 = time.time(); self.ult = 0; self.eps = []
        def _on_step(self):
            for i in self.locals["infos"]:
                if "vel_media" in i:
                    self.eps.append((i["vel_media"], i["cmd"], i["caido"], i["nivel"], i["dif"]))
            if self.num_timesteps - self.ult >= 200_000 and self.eps:
                self.ult = self.num_timesteps
                e = np.array(self.eps[-300:]); self.eps = self.eps[-300:]
                err = np.abs(e[:, 0] - e[:, 1]).mean()
                rec = np.mean([x["r"] for x in self.model.ep_info_buffer]) if self.model.ep_info_buffer else 0
                linea = (f"{time.time() - self.t0:6.0f} s  {self.num_timesteps / 1e6:6.2f} M pasos  recompensa {rec:7.1f}"
                         f"  error de velocidad {err * 100:4.1f} cm/s  caídas {e[:, 2].mean() * 100:4.0f}%"
                         f"  nivel medio {e[:, 3].mean():.2f}  dificultad media {e[:, 4].mean():.2f}")
                print(linea, flush=True); log.write(linea + "\n"); log.flush()
                self.model.save(os.path.join(mod, "caminar"))
                self.training_env.save(os.path.join(mod, "normalizacion.pkl"))
            return True

    base = SubprocVecEnv([lambda i=i: CaminarTerreno(semilla=100 + i) for i in range(N_PERROS)])
    venv = VecNormalize.load(os.path.join(mod, desde, "normalizacion.pkl"), VecMonitor(base))
    venv.training, venv.norm_reward = True, True
    modelo = PPO.load(os.path.join(mod, desde, "caminar"), env=venv, device="cpu",
                      custom_objects={"learning_rate": 1.5e-4})
    log.write(f"=== v9 (v8 + rumbo con filtro de Mahony: orientación completa con cuaterniones; desde {desde}) {time.ctime()} ({millones} M pasos)\n"); log.flush()
    modelo.learn(total_timesteps=int(millones * 1e6), callback=Progreso(), reset_num_timesteps=True)
    modelo.save(os.path.join(mod, "caminar"))
    venv.save(os.path.join(mod, "normalizacion.pkl"))
    print("listo", flush=True)
