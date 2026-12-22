"""Graba el sensor de movimiento (QMI8658) y el ultrasónico del MechDog mientras camina, por el cable USB.

Usa el firmware de fábrica tal cual: main.py sigue corriendo en sus hilos (Bluetooth y ultrasónico) y desde el
REPL se llama a doghw.move(), igual que la flecha "adelante" de la app. El ultrasónico NO frena al perro
(solo lo hace el modo evitar obstáculos de la app); aquí solo se graba, para saber cuándo tocó la pared.

Uso:
  python grabar_choque.py COM8 sondear                       muestra qué funciones tiene el sensor (no mueve nada)
  python grabar_choque.py COM8 <nombre> [segundos] [avance]  2 s quieto + camina <segundos> (8) con move(<avance>,0)
                                                             (120 = adelante de la app) y se detiene
Protección (regla del usuario: pasar obstáculos bajos, parar solo si se inclina mucho o se atora):
  caminando = 2 → se inclinó más de 18° respecto a la postura en reposo (gravedad suavizada)
  caminando = 3 → atorado: sacudida adelante-atrás fuerte en >= 60% del último 1.5 s
  caminando = 4 → ultrasónico: algo a menos de 20 cm de frente (2 lecturas válidas seguidas), antes de tocarlo
  Tras 2 o 3 retrocede 1 s (bajar las patas de la pared en vez de quedarse congelado y caerse), salvo si ya pasó de 45°.
Guarda MechDog_IA/choques_reales/<nombre>.csv:  t_ms, ax ay az (mm/s²), gx gy gz (centésimas, crudo con desfase), sonar_mm, caminando
"""
import os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from mechdog_repl import Repl

CARPETA = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "choques_reales")

SONDEAR = """
import HW_MechDog
d = HW_MechDog.MechDog()
imu = getattr(d, '__imu', None) or getattr(d, '_MechDog__imu', None)
print('imu:', imu, [n for n in dir(imu) if not n.startswith('_')])
print('perro:', [n for n in dir(d) if 'move' in n or 'imu' in n or 'gyro' in n])
try:
    print('sonar (main.py):', _SONER_DISTANCE)
except Exception as e:
    print('sin _SONER_DISTANCE', e)
print('acel', imu.read_accel_data())
for n in ('read_gyro_data', 'read_gyro', 'read_gyroscope_data'):
    if hasattr(imu, n):
        print(n, getattr(imu, n)())
"""

GRABAR = """
import HW_MechDog, time, gc
d = HW_MechDog.MechDog()
imu = getattr(d, '__imu', None) or getattr(d, '_MechDog__imu', None)
giro = None
for n in ('read_gyro_data', 'read_gyro', 'read_gyroscope_data'):
    if hasattr(imu, n):
        giro = getattr(imu, n)
        break
# Ultrasónico leído aquí mismo cada 4 muestras (80 ms, como el firmware): el hilo de main.py puede haber muerto.
ultimo = [-1, 0]
def sonar():
    ultimo[1] += 1
    if ultimo[1] % 4 == 1:
        try:
            ultimo[0] = int(i2csonar.getDistance() * 10)
        except Exception:
            ultimo[0] = -1
    return ultimo[0]
gc.collect()
QUIETO, TOTAL = 2000, 2000 + {ms}
t0 = time.ticks_ms()
sig = t0
caminando = 0
import math
COS_MAX = math.cos(math.radians(18))     # inclinación máxima: subir una caja de 3-5 cm da <= 12°
COS_CAIDO = math.cos(math.radians(45))   # ya se está cayendo: no retroceder
SONAR_MM = 200; cerca = 0; t_retro = -1
base = [0.0, 0.0, 0.0]; nbase = 0          # gravedad en reposo (los 2 s quieto)
fv = None                                  # gravedad suavizada (α = 0.1, ~200 ms)
axs = [0.0] * 15; ia = 0                   # últimos 0.3 s de acel x
fuertes = [0] * 75; nf = 0; ifu = 0        # últimos 1.5 s: ¿sacudida fuerte?
pasos = 0
try:
    while True:
        t = time.ticks_diff(time.ticks_ms(), t0)
        if t >= TOTAL:
            break
        if not caminando and t >= QUIETO:
            d.move({avance}, 0)
            caminando = 1
        a = imu.read_accel_data()
        g = giro() if giro else (0, 0, 0)
        if fv is None:
            fv = list(a)
        for k in range(3):
            fv[k] += 0.1 * (a[k] - fv[k])
        if caminando == 0:
            for k in range(3):
                base[k] += a[k]
            nbase += 1
        elif caminando == 1:
            pasos += 1
            # 1) se inclina mucho: ángulo entre la gravedad suavizada y la de reposo > 18°
            nb = math.sqrt(sum(x * x for x in base)); nfv = math.sqrt(sum(x * x for x in fv))
            if nb > 0 and nfv > 0 and sum(base[k] * fv[k] for k in range(3)) / (nb * nfv) < COS_MAX:
                caminando = 2
                if sum(base[k] * fv[k] for k in range(3)) / (nb * nfv) > COS_CAIDO:
                    d.move(-120, 0); t_retro = t
                else:
                    d.move(0, 0)
            # 3) algo enfrente a menos de 20 cm (el sonar da 61423/65535 cuando no ve: se ignora)
            if caminando == 1 and ultimo[1] % 4 == 1 and 0 < ultimo[0] < 4000:
                cerca = cerca + 1 if ultimo[0] < SONAR_MM else 0
                if cerca >= 2:
                    d.move(0, 0)
                    caminando = 4
            # 2) se atora: sacudida adelante-atrás fuerte (desv. 0.3 s > 2.5 m/s²) en >= 60% del último 1.5 s
            axs[ia] = a[0]; ia = (ia + 1) % 15
            m = sum(axs) / 15
            fuerte = 1 if pasos > 25 and math.sqrt(sum((x - m) ** 2 for x in axs) / 15) > 2.5 else 0
            nf += fuerte - fuertes[ifu]; fuertes[ifu] = fuerte; ifu = (ifu + 1) % 75
            if caminando == 1 and nf >= 45:
                d.move(-120, 0); t_retro = t
                caminando = 3
        if t_retro >= 0:                   # retrocediendo: parar al segundo, o antes si se va cayendo (> 45°)
            nb = math.sqrt(sum(x * x for x in base)); nfv = math.sqrt(sum(x * x for x in fv))
            if t - t_retro >= 1000 or sum(base[k] * fv[k] for k in range(3)) / (nb * nfv) < COS_CAIDO:
                d.move(0, 0); t_retro = -1
        print('%d,%d,%d,%d,%d,%d,%d,%d,%d' % (t, a[0] * 1000, a[1] * 1000, a[2] * 1000, g[0] * 100, g[1] * 100, g[2] * 100, sonar(), caminando))
        sig = time.ticks_add(sig, 20)
        espera = time.ticks_diff(sig, time.ticks_ms())
        if espera > 0:
            time.sleep_ms(espera)
finally:
    d.move(0, 0)
"""


def main():
    puerto, nombre = sys.argv[1], sys.argv[2]
    r = Repl(puerto)
    try:
        if nombre == "sondear":
            print(r.exec(SONDEAR).decode("utf-8", "replace"))
            return
        seg = float(sys.argv[3]) if len(sys.argv) > 3 else 8
        avance = int(sys.argv[4]) if len(sys.argv) > 4 else 120
        print(f"2 s quieto, luego camina {seg} s con move({avance},0)...")
        sal = r.exec(GRABAR.format(ms=int(seg * 1000), avance=avance), seg + 30).decode("utf-8", "replace")
        os.makedirs(CARPETA, exist_ok=True)
        ruta = os.path.join(CARPETA, nombre + ".csv")
        lineas = [l for l in sal.splitlines() if l.count(",") == 8]
        with open(ruta, "w") as f:
            f.write("t_ms,ax,ay,az,gx,gy,gz,sonar_mm,caminando\n" + "\n".join(lineas) + "\n")
        t = [int(l.split(",")[0]) for l in lineas]
        son = [int(l.split(",")[7]) for l in lineas]
        print(f"{len(lineas)} muestras en {t[-1] / 1000:.1f} s ({len(lineas) / (t[-1] / 1000):.0f} por s);"
              f" ultrasónico de {son[0]} a {min(son)} mm → {ruta}")
    finally:
        r.cerrar()


if __name__ == "__main__":
    main()
