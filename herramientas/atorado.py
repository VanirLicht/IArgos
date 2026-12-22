"""Regla del usuario (2026-12-21): ante obstáculos bajos el perro intenta pasar; solo se detiene si SE INCLINA MUCHO
o SE ATORA. Este script mide en las grabaciones reales (choques_reales/*.csv):
  - inclinación: gravedad suavizada (α=0.1) mínima mientras camina; la protección corta en 8.5 m/s² (~30°)
  - atoramiento: fracción del último 1.5 s con sacudida adelante-atrás (desv. 0.3 s) > 2.5 m/s²
Uso: python atorado.py
"""
import glob, os
import numpy as np

CARPETA = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "choques_reales")
V, LARGO = 15, 75           # 0.3 s de ventana para la sacudida; 1.5 s para "atorado"

print(f"{'prueba':16s} {'gravedad mín.':>13s} {'alto incl.':>10s} {'atorado máx':>12s}  (fracción del último 1.5 s sacudiendo fuerte)")
for ruta in sorted(glob.glob(os.path.join(CARPETA, "*.csv"))):
    z = np.genfromtxt(ruta, delimiter=",", skip_header=1)
    t, ax, az, cam = z[:, 0] / 1000, z[:, 1] / 1000, z[:, 3] / 1000, z[:, 8]
    inicio = np.argmax(cam > 0)
    fin = np.argmax(cam >= 2) if (cam >= 2).any() else len(t)
    e = np.zeros_like(az); e[0] = az[0]
    for i in range(1, len(az)):
        e[i] = e[i - 1] + 0.1 * (az[i] - e[i - 1])
    sx = np.array([ax[max(0, i - V + 1):i + 1].std() for i in range(len(t))])
    fuerte = (sx > 2.5).astype(float)
    frac = np.array([fuerte[max(inicio + 25, i - LARGO + 1):i + 1].mean() if i >= inicio + 25 else 0 for i in range(len(t))])
    tramo = slice(inicio, fin)
    alto = f"{t[fin]:.2f}" if fin < len(t) else "-"
    print(f"{os.path.basename(ruta)[:-4]:16s} {e[tramo].min():13.2f} {alto:>10s} {frac[tramo].max():12.2f}")
