"""Resume una grabación de grabar_choque.py: distancia en el tiempo, cuándo deja de avanzar y cómo cambia el
sensor de movimiento antes y después del contacto (por ventanas de 0.5 s).

Uso: python analizar_choque.py <nombre o ruta .csv>
"""
import os, sys
import numpy as np

CARPETA = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "choques_reales")
ruta = sys.argv[1] if sys.argv[1].endswith(".csv") else os.path.join(CARPETA, sys.argv[1] + ".csv")
z = np.genfromtxt(ruta, delimiter=",", skip_header=1)
t, acc, gir, son, cam = z[:, 0] / 1000, z[:, 1:4] / 1000, z[:, 4:7] / 100, z[:, 7], z[:, 8]
quieto = cam == 0
gir = gir - gir[quieto].mean(0)                  # quita el desfase fijo del giroscopio
g = np.linalg.norm(acc[quieto].mean(0))
print(f"{os.path.basename(ruta)}: {t[-1]:.1f} s; gravedad medida {g:.2f} m/s²; desfase giro {z[quieto, 4:7].mean(0) / 100}")

# Contacto: primera vez que la distancia ya no baja más de 5 mm en 0.5 s caminando
valid = son > 0
contacto = None
for i in np.where(cam > 0)[0]:
    j = np.searchsorted(t, t[i] + 0.5)
    if j >= len(t):
        break
    if valid[i] and valid[j] and son[i] - son[j] < 5 and son[i] < 150:
        contacto = t[i]; break
print("contacto estimado:", f"{contacto:.2f} s" if contacto else "no se detectó", "\n")
print("  t(s)   dist(mm)   acel x/y/z media (m/s²)    acel x/y/z desv     giro x/y/z desv (°/s?)   vel aprox (cm/s)")
for a in np.arange(0, t[-1], 0.5):
    s = (t >= a) & (t < a + 0.5)
    if not s.any():
        continue
    d = son[s & valid]
    j = np.searchsorted(t, a + 0.5)
    vel = (son[np.searchsorted(t, a)] - son[min(j, len(t) - 1)]) / 0.5 / 10
    marca = " ← contacto" if contacto and a <= contacto < a + 0.5 else ""
    print(f"{a:5.1f} {d.mean() if len(d) else -1:8.0f}   {np.array2string(acc[s].mean(0), precision=2):26s}"
          f" {np.array2string(acc[s].std(0), precision=2):22s} {np.array2string(gir[s].std(0), precision=1):22s} {vel:6.1f}{marca}")
