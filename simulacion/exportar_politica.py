"""Exporta el controlador entrenado (PPO de Stable-Baselines3) a modelos/politica.npz, para usarlo solo con numpy:
en el visor de Windows y, más adelante, en el Redmi o el ESP32.

Red: obs normalizada → 64 tanh → 64 tanh → 8 acciones (media, sin ruido).
"""
import os
import numpy as np
from stable_baselines3 import PPO
from stable_baselines3.common.vec_env import DummyVecEnv, VecNormalize
from entrenar_cpu import Caminar, AQUI
import control as C

modelo = PPO.load(os.path.join(AQUI, "modelos", "caminar"), device="cpu")
norm = VecNormalize.load(os.path.join(AQUI, "modelos", "normalizacion.pkl"), DummyVecEnv([lambda: Caminar()]))
capas = [c for c in modelo.policy.mlp_extractor.policy_net if hasattr(c, "weight")] + [modelo.policy.action_net]
datos = {"media": norm.obs_rms.mean, "var": norm.obs_rms.var, "clip": norm.clip_obs, "eps": norm.epsilon}
for i, c in enumerate(capas):
    datos[f"W{i}"] = c.weight.detach().numpy()
    datos[f"b{i}"] = c.bias.detach().numpy()
np.savez(os.path.join(AQUI, "modelos", "politica.npz"), **datos)

# Comprobación: numpy debe dar lo mismo que Stable-Baselines3
from politica import Politica
p = Politica(os.path.join(AQUI, "modelos", "politica.npz"))
obs = np.random.default_rng(0).normal(size=(5, C.N_OBS)).astype(np.float32)
a_sb3, _ = modelo.predict(norm.normalize_obs(obs), deterministic=True)
print("exportado; diferencia máx con SB3:", float(np.abs(p(obs) - a_sb3).max()))
