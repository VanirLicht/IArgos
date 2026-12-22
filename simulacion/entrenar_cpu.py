"""Entrena al MechDog a caminar con MuJoCo en el procesador (16 perros en paralelo) y PPO de Stable-Baselines3.

Enfoque (versión 2): caminata base de trote + correcciones aprendidas (control.py).
  - Servos con retraso realista (~40 ms, variable): vibrar ya no sirve para avanzar.
  - Castigo a los cambios bruscos entre decisiones y a corregir de más.
Lo que ve el controlador es solo lo que el perro real puede medir: acelerómetro y giroscopio (con ruido),
sus últimas correcciones, la velocidad pedida y la fase del paso.
Cada episodio cambia peso, fricción, fuerza y retraso de los servos.

Uso:  python entrenar_cpu.py [pasos_millones]   → modelos/caminar.zip, modelos/normalizacion.pkl, entrenamiento.log
"""
import os, sys, time
import numpy as np
import mujoco
import gymnasium as gym
from gymnasium import spaces

import mechdog
import control as C

AQUI = os.path.dirname(os.path.abspath(__file__))
PASOS_EPISODIO = 500                         # 10 s


class Caminar(gym.Env):
    def __init__(self, semilla=0, variar=True):
        self.m = mechdog.construir()
        self.m.opt.timestep = C.DT_SIM
        self.d = mujoco.MjData(self.m)
        self.perro = C.Perro(self.m, self.d)
        self.variar = variar
        self.rng = np.random.default_rng(semilla)
        self.masa0 = self.m.body_mass[1]
        self.gan0 = self.m.actuator_gainprm[:, 0].copy()
        self.ses0 = self.m.actuator_biasprm[:, 1].copy()
        self.action_space = spaces.Box(-1, 1, (8,), np.float32)
        self.observation_space = spaces.Box(-np.inf, np.inf, (C.N_OBS,), np.float32)

    def reset(self, seed=None, options=None):
        if seed is not None:
            self.rng = np.random.default_rng(seed)
        r = self.rng
        mujoco.mj_resetData(self.m, self.d)
        self.perro.colocar(ang=C.PIE + r.uniform(-0.03, 0.03, 8))
        if self.variar:
            self.m.geom_friction[:, 0] = r.uniform(0.3, 1.0)
            self.m.body_mass[1] = self.masa0 * r.uniform(0.8, 1.25)
            k = r.uniform(0.7, 1.3)
            self.m.actuator_gainprm[:, 0] = self.gan0 * k
            self.m.actuator_biasprm[:, 1] = self.ses0 * k
            self.perro.tau = r.uniform(0.025, 0.07)
            self.perro.sesgo = r.uniform(-0.01, 0.01)     # giroscopio real tras calibrarlo quieto: ±0.6 °/s
        self.cmd = 0.0 if r.random() < 0.15 else r.uniform(0.03, C.VEL_MAX)
        self.n, self.suma_vel = 0, 0.0
        mujoco.mj_forward(self.m, self.d)
        for _ in range(5):
            C.paso([self.perro], self.m, self.d)
        return self.perro.obs(self.cmd, self.rng), {}

    def step(self, accion):
        antes = self.perro.accion.copy()
        self.perro.ordenar(accion, self.cmd)
        C.paso([self.perro], self.m, self.d)
        R, v, w, altura = self.perro.estado()
        arriba = R[2, 2]
        a = self.perro.accion

        seguir = np.exp(-((v[0] - self.cmd) ** 2) / 0.04 ** 2)
        rumbo = self.perro.rumbo_real()
        r = (1.5 * seguir
             + 0.3 * np.exp(-(v[1] ** 2) / 0.03 ** 2)
             + 0.6 * np.exp(-(rumbo ** 2) / 0.08 ** 2)       # seguir derecho (±5°)
             - 0.5 * w[2] ** 2
             - 1.0 * (1 - arriba)
             - 0.3 * np.sum((a - antes) ** 2)           # suavidad: decisiones seguidas parecidas
             - 0.03 * np.sum(self.perro.correccion ** 2)   # no corregir de más la caminata base
             - (0.2 * np.sum(a ** 2) if self.cmd <= 0.005 else 0.0)   # quieto = quieto
             - 0.02 * (w[0] ** 2 + w[1] ** 2)
             - 2.0 * max(0.055 - altura, 0) / 0.02)
        caido = arriba < 0.5 or altura < 0.035
        if caido:
            r = -5.0
        self.n += 1
        self.suma_vel += v[0]
        fin = self.n >= PASOS_EPISODIO
        info = {}
        if caido or fin:
            info = {"vel_media": self.suma_vel / self.n, "cmd": self.cmd, "caido": float(caido),
                    "rumbo": abs(np.degrees(rumbo))}
        return self.perro.obs(self.cmd, self.rng), float(r), bool(caido), bool(fin), info


if __name__ == "__main__":
    import torch
    from stable_baselines3 import PPO
    from stable_baselines3.common.vec_env import SubprocVecEnv, VecNormalize, VecMonitor
    from stable_baselines3.common.callbacks import BaseCallback

    torch.set_num_threads(2)
    millones = float(sys.argv[1]) if len(sys.argv) > 1 else 20
    os.makedirs(os.path.join(AQUI, "modelos"), exist_ok=True)
    log = open(os.path.join(AQUI, "entrenamiento.log"), "a")

    class Progreso(BaseCallback):
        def __init__(self):
            super().__init__(); self.t0 = time.time(); self.ult = 0; self.eps = []
        def _on_step(self):
            for i in self.locals["infos"]:
                if "vel_media" in i:
                    self.eps.append((i["vel_media"], i["cmd"], i["caido"], i["rumbo"]))
            if self.num_timesteps - self.ult >= 200_000 and self.eps:
                self.ult = self.num_timesteps
                e = np.array(self.eps[-300:]); self.eps = self.eps[-300:]
                err = np.abs(e[:, 0] - e[:, 1]).mean()
                rec = np.mean([x["r"] for x in self.model.ep_info_buffer]) if self.model.ep_info_buffer else 0
                linea = (f"{time.time() - self.t0:6.0f} s  {self.num_timesteps / 1e6:6.2f} M pasos  recompensa {rec:7.1f}"
                         f"  error de velocidad {err * 100:4.1f} cm/s  caídas {e[:, 2].mean() * 100:4.0f}%"
                         f"  giro en 10 s {e[:, 3].mean():4.1f}°")
                print(linea, flush=True); log.write(linea + "\n"); log.flush()
                self.model.save(os.path.join(AQUI, "modelos", "caminar"))
                self.training_env.save(os.path.join(AQUI, "modelos", "normalizacion.pkl"))
            return True

    venv = VecNormalize(VecMonitor(SubprocVecEnv([lambda i=i: Caminar(semilla=i) for i in range(16)])),
                        norm_obs=True, norm_reward=True, gamma=0.97)
    modelo = PPO("MlpPolicy", venv, n_steps=512, batch_size=4096, n_epochs=5, learning_rate=3e-4,
                 gamma=0.97, gae_lambda=0.95, ent_coef=0.002, clip_range=0.2,
                 policy_kwargs=dict(net_arch=dict(pi=[64, 64], vf=[128, 128]), log_std_init=-1.5),
                 device="cpu", verbose=0, seed=0)
    log.write(f"=== v4 (v3 + rumbo por giroscopio: ir derecho) {time.ctime()} ({millones} M pasos)\n"); log.flush()
    modelo.learn(total_timesteps=int(millones * 1e6), callback=Progreso())
    modelo.save(os.path.join(AQUI, "modelos", "caminar"))
    venv.save(os.path.join(AQUI, "modelos", "normalizacion.pkl"))
    print("listo", flush=True)
