"""Con las grabaciones reales (choques_reales/*.csv) mide qué tan bien separa una regla sencilla los choques de
la caminata normal: desviación de la sacudida adelante-atrás (acel x) y del vaivén del giroscopio en una ventana
deslizante. Contacto real = primera lectura válida del ultrasónico ≤ 60 mm (pruebas pared_*/obst_*). Si el ultrasónico no lo vio
(pared en ángulo), se reporta [cuánto antes del alto por inclinación] avisó.

Uso: python umbral_choque.py [ventana_s]
"""
import glob, os, sys
import numpy as np

CARPETA = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "choques_reales")
V = int(float(sys.argv[1]) * 50) if len(sys.argv) > 1 else 15
IGNORAR_ARRANQUE = 0.5      # s: el primer medio segundo de caminata siempre sacude


def cargar(ruta):
    z = np.genfromtxt(ruta, delimiter=",", skip_header=1)
    t, ax, gir, son, cam = z[:, 0] / 1000, z[:, 1] / 1000, z[:, 4:7] / 100, z[:, 7], z[:, 8]
    gir = gir - gir[cam == 0][:50].mean(0)
    inicio = t[np.argmax(cam > 0)]
    sx = np.array([ax[max(0, i - V + 1):i + 1].std() for i in range(len(t))])
    sg = np.array([np.linalg.norm(gir[max(0, i - V + 1):i + 1].std(0)) for i in range(len(t))])
    contacto = None
    if "pared" in os.path.basename(ruta):
        ok = np.where((son > 0) & (son <= 60) & (t > inicio))[0]
        contacto = t[ok[0]] if len(ok) else None
    alto = t[np.argmax(cam >= 2)] if (cam >= 2).any() else None
    choque = "pared" in os.path.basename(ruta) or "obst" in os.path.basename(ruta)
    return dict(t=t, sx=sx, sg=sg, inicio=inicio, contacto=contacto, alto=alto, choque=choque,
                nombre=os.path.basename(ruta)[:-4])


pruebas = [cargar(r) for r in sorted(glob.glob(os.path.join(CARPETA, "*.csv")))]
print(f"ventana {V * 20} ms; se ignora el primer {IGNORAR_ARRANQUE} s de caminata\n")
print(f"{'prueba':16s} {'contacto':>8s} {'alto incl.':>10s}   máx caminando normal (acel x / giro)")
normal_x, normal_g = [], []
for p in pruebas:
    if p["choque"] and p["contacto"] is None:
        print(f"{p['nombre']:16s} {'?':>8s} {p['alto'] or 0:10.2f}   (choque sin hora: el ultrasónico no lo vio)")
        continue
    fin = p["contacto"] if p["contacto"] else p["t"][-1]
    s = (p["t"] >= p["inicio"] + IGNORAR_ARRANQUE) & (p["t"] < fin) & ~((p["t"] > fin - 0.001))
    if p["alto"]:
        s &= p["t"] < p["alto"]
    normal_x.append(p["sx"][s].max()); normal_g.append(p["sg"][s].max())
    print(f"{p['nombre']:16s} {p['contacto'] or 0:8.2f} {p['alto'] or 0:10.2f}   {normal_x[-1]:5.2f} m/s²  {normal_g[-1]:6.1f} °/s")

print(f"\npeor caminando normal: acel x {max(normal_x):.2f} m/s², giro {max(normal_g):.1f} °/s\n")
for nombre, clave, umbrales in (("acel x", "sx", (1.8, 2.0, 2.5, 3.0)), ("giro", "sg", (55, 65, 80))):
    print(f"Regla {nombre} > umbral: tiempo desde el contacto hasta avisar (antes del alto por inclinación)")
    for u in umbrales:
        filas, falsas = [], 0
        for p in pruebas:
            s = p["t"] >= p["inicio"] + IGNORAR_ARRANQUE
            dispara = np.where(s & (p[clave] > u))[0]
            if p["choque"] and p["contacto"] is None:      # sin hora de contacto: cuánto antes del alto por inclinación
                ref = p["alto"] if p["alto"] else p["t"][-1]
                filas.append(f"[{p['t'][dispara[0]] - ref:+.2f} vs alto]" if len(dispara) else "nunca")
                continue
            if p["contacto"] is None:
                falsas += len(dispara) > 0
                continue
            antes = dispara[p["t"][dispara] < p["contacto"]]
            if len(antes):
                falsas += 1
            despues = dispara[p["t"][dispara] >= p["contacto"]]
            filas.append(f"{p['t'][despues[0]] - p['contacto']:+.2f}" if len(despues) else "nunca")
        print(f"  {u:5}: falsas {falsas} | " + "  ".join(filas))
    print()
