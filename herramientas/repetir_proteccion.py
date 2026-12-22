"""Repite la protección sobre las grabaciones reales (choques_reales/*.csv) con distintos ajustes.
Dice, para cada grabación, si y cuándo habría dado el alto (ms después de empezar a caminar) y por qué.
Uso: python repetir_proteccion.py
"""
import csv, glob, math, os

CARPETA = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "choques_reales")


def repetir(ruta, alfa, grados, sonar_mm, n_sonar=2):
    filas = [[float(v) for v in f] for f in list(csv.reader(open(ruta)))[1:]]
    cos_max = math.cos(math.radians(grados))
    base = [0.0] * 3; fv = None; axs = [0.0] * 15; ia = 0; fuertes = [0] * 75; nf = 0; ifu = 0
    pasos = 0; cerca = 0; t_ini = None; max_inc = 0.0
    for f in filas:
        t, a, son, cam = f[0], [x / 1000 for x in f[1:4]], f[7], f[8]
        if fv is None:
            fv = list(a)
        for k in range(3):
            fv[k] += alfa * (a[k] - fv[k])
        if cam == 0:
            for k in range(3):
                base[k] += a[k]
            continue
        if t_ini is None:
            t_ini = t
        pasos += 1
        nb = math.sqrt(sum(x * x for x in base)); nfv = math.sqrt(sum(x * x for x in fv))
        c = sum(base[k] * fv[k] for k in range(3)) / (nb * nfv)
        max_inc = max(max_inc, math.degrees(math.acos(max(-1, min(1, c)))))
        if c < cos_max:
            return f"inclinación a {t - t_ini:5.0f} ms", max_inc
        if pasos % 4 == 1 and 0 < son < 4000:        # lectura válida nueva (las inválidas, 61423/65535, se ignoran)
            cerca = cerca + 1 if son < sonar_mm else 0
        if cerca >= n_sonar:
            return f"ultrasónico a {t - t_ini:5.0f} ms", max_inc
        axs[ia] = a[0]; ia = (ia + 1) % 15
        m = sum(axs) / 15
        fuerte = 1 if pasos > 25 and math.sqrt(sum((x - m) ** 2 for x in axs) / 15) > 2.5 else 0
        nf += fuerte - fuertes[ifu]; fuertes[ifu] = fuerte; ifu = (ifu + 1) % 75
        if nf >= 45:
            return f"atorado a {t - t_ini:5.0f} ms", max_inc
    return "sin alto", max_inc


if __name__ == "__main__":
    rutas = sorted(glob.glob(os.path.join(CARPETA, "*.csv")))
    for alfa, grados, son in ((0.1, 18, 150), (0.1, 18, 200), (0.1, 18, 250)):
        print(f"\n=== suavizado {alfa}, inclinación {grados}°, ultrasónico {son} mm")
        for r in rutas:
            nombre = os.path.basename(r)[:-4]
            if nombre.startswith("invalida"):
                continue
            res, mi = repetir(r, alfa, grados, son)
            print(f"  {nombre:24s} {res:28s} (inclinación máx. vista antes del alto {mi:5.1f}°)")
