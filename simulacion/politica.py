"""Controlador entrenado usando solo numpy (lo genera exportar_politica.py)."""
import numpy as np


class Politica:
    def __init__(self, ruta):
        z = np.load(ruta)
        self.media, self.var, self.clip, self.eps = z["media"], z["var"], float(z["clip"]), float(z["eps"])
        self.capas = [(z[f"W{i}"], z[f"b{i}"]) for i in range(3)]

    def __call__(self, obs):
        """obs: (n, N_OBS) sin normalizar → acciones (n, 8) en [-1, 1]."""
        x = np.clip((obs - self.media) / np.sqrt(self.var + self.eps), -self.clip, self.clip)
        for i, (W, b) in enumerate(self.capas):
            x = x @ W.T + b
            if i < len(self.capas) - 1:
                x = np.tanh(x)
        return np.clip(x, -1, 1)
