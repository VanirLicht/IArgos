"""Prueba de la caminata v8 (entrenada en simulación) en el MechDog real, con la PC de cerebro.

El perro corre un ciclo de 20 ms: lee el sensor (acel + giro), lo manda por el cable y espera los 8 pulsos.
La PC hace exactamente lo de la simulación (simulacion/control.py): filtro de Mahony para el rumbo, la red v8
y la caminata base de trote con tope de velocidad, y devuelve los pulsos.

Uso:  python probar_v8.py COM3 seco  [seg]             ensayo sin mover servos (mide tiempos)
      python probar_v8.py COM3 aire  [seg] [vel_cm_s]     perro sostenido en el aire (patas libres)
      python probar_v8.py COM3 suelo [seg] [vel_cm_s]     en el piso (con el cable, pocos segundos)
      Agregar la palabra "base" al final = trote base SIN la red (corrección = 0), mismos paros:
        prueba A:  python probar_v8.py COM3 suelo 4 20 base
        prueba B:  python probar_v8.py COM3 suelo 4 20

Seguridad: va despacio a la pose de pie antes y después, recorta pulsos a 500–2500, tope de 8 µs/ms
(el de la red), y se detiene si el perro se inclina más de 35° o si se cae el enlace.
Guarda todo en simulacion/real/v8_<modo>_<hora>.csv (base_<modo>_<hora>.csv en el trote base)
"""
import math, os, sys, time
import numpy as np
import serial

AQUI = os.path.dirname(os.path.abspath(__file__))
SIM = os.path.join(AQUI, "..", "simulacion")
sys.path.insert(0, SIM)
from politica import Politica                      # solo numpy

# Constantes copiadas de simulacion/control.py y mechdog.py (sin importar mujoco)
G = 0.08
P0 = np.array([2127, 1619, 2196, 1602, 873, 1381, 804, 1398], float)
DIR = np.array([-1, 1, -1, 1, 1, -1, 1, -1], float)
DT = 0.02
TOPE = math.radians(8 * 20 * G)
VEL_MAX, CORRECCION, FILTRO = 0.20, 0.3, 0.35
RUMBO_ESC, RUMBO_MAX = 0.5, 1.5
DESFASE = np.array([0.0, np.pi, np.pi, 0.0])
FRECUENCIA = 2.5


def referencia(fase, cmd, amp_cadera=0.30, amp_rodilla=0.40):
    if cmd <= 0.005:
        return np.zeros(8)
    s = np.clip(cmd / VEL_MAX, 0.0, 1.0)
    f = fase + DESFASE
    ref = np.zeros(8)
    ref[0::2] += amp_cadera * max(s, 0.15) * np.sin(f)
    ref[1::2] += amp_rodilla * np.maximum(0.0, np.cos(f))
    return ref


class Mahony:
    def __init__(self, kp=0.5):
        self.q = np.array([1.0, 0.0, 0.0, 0.0]); self.kp = kp

    def actualizar(self, giro, acel, dt):
        w, x, y, z = self.q
        arriba = np.array([2 * (x * z - w * y), 2 * (y * z + w * x), w * w - x * x - y * y + z * z])
        n = np.linalg.norm(acel)
        g = giro + (self.kp * np.cross(acel / n, arriba) if n > 1e-6 else 0.0)
        dq = 0.5 * np.array([-x * g[0] - y * g[1] - z * g[2], w * g[0] + y * g[2] - z * g[1],
                             w * g[1] - x * g[2] + z * g[0], w * g[2] + x * g[1] - y * g[0]])
        self.q = self.q + dq * dt; self.q /= np.linalg.norm(self.q)
        w, x, y, z = self.q
        return math.atan2(2 * (x * y + w * z), 1 - 2 * (y * y + z * z))


def a_pulsos(ang):
    return np.clip(np.round(P0 + np.degrees(ang) / (DIR * G)), 500, 2500).astype(int)


# Programa que corre en el perro (raw REPL). Cada ciclo: manda "I ax ay az gx gy gz" y espera 8 pulsos
# ("Q" termina). Si en 0.5 s no llegan pulsos, se queda quieto donde está y termina (cable suelto).
PERRO = r"""
import sys, time, select, HW_MechDog
d = HW_MechDog.MechDog(); imu = getattr(d, '__imu')
pl = select.poll(); pl.register(sys.stdin, select.POLLIN)
print('LISTO')
sig = time.ticks_ms(); ult = time.ticks_ms(); fin = False
while not fin:
    a = imu.read_accel_data(); g = imu.read_gyro_data()
    print('I %.3f %.3f %.3f %.3f %.3f %.3f' % (a[0], a[1], a[2], g[0], g[1], g[2]))
    l = None
    while pl.poll(0):
        l = sys.stdin.readline()
        if l[0] == 'Q': fin = True; break
    if fin: break
    if l:
        ult = time.ticks_ms()
        v = l.split(); t = int(v[8])
        for i in range(8 if t else 0):
            d.set_servo(i + 1, int(v[i]), t)
    elif time.ticks_diff(time.ticks_ms(), ult) > 500:
        print('SIN_PC'); break
    sig = time.ticks_add(sig, 20)
    e = time.ticks_diff(sig, time.ticks_ms())
    if e > 0: time.sleep_ms(e)
    else: sig = time.ticks_ms()
print('FIN')
"""


def main():
    args = [a for a in sys.argv[1:] if a != "base"]
    red = "base" not in sys.argv[1:]              # False = trote base sin la red (corrección = 0)
    if len(args) < 2 or args[1] not in ("seco", "aire", "suelo"):
        raise SystemExit(__doc__)
    puerto, modo = args[0], args[1]
    seg = float(args[2]) if len(args) > 2 else 6.0
    vel = (float(args[3]) if len(args) > 3 else 10.0) / 100.0
    if not 0 <= vel <= VEL_MAX + 1e-9:
        raise SystemExit("la velocidad va de 0 a %.0f cm/s" % (VEL_MAX * 100))
    print("controlador:", "red v8" if red else "trote base SIN red", "| %s | %.0f s a %.0f cm/s" % (modo, seg, vel * 100))
    pol = Politica(os.path.join(SIM, "modelos", "politica.npz"))

    s = serial.Serial(); s.port, s.baudrate, s.timeout = puerto, 115200, 1.0
    s.dtr = False; s.rts = False; s.open()
    s.write(b"\r\x03\x03"); time.sleep(0.4); s.reset_input_buffer()
    s.write(b"\x01"); time.sleep(0.2); s.reset_input_buffer()
    s.write(PERRO.encode() + b"\x04")
    t_lim = time.time() + 5
    while b"LISTO" not in s.readline():
        if time.time() > t_lim: raise SystemExit("el perro no respondió")

    def leer():
        while True:
            l = s.readline().decode(errors="replace").strip()
            if not l: raise RuntimeError("sin datos del perro")
            if l.startswith("I "):
                v = [float(x) for x in l.split()[1:]]
                return np.array(v[:3]), np.array(v[3:])
            if l in ("SIN_PC", "FIN") or "Error" in l: raise RuntimeError(l)

    def mandar(p, ms=20):
        if modo == 'seco': ms = 0            # ensayo: no mueve los servos
        s.write((" ".join(str(int(x)) for x in p) + " %d\n" % ms).encode())

    os.makedirs(os.path.join(SIM, "real"), exist_ok=True)
    nombre = os.path.join(SIM, "real", "%s_%s_%s.csv" % ("v8" if red else "base", modo, time.strftime("%H%M%S")))
    log = open(nombre, "w")
    log.write("t,fase,cmd,ax,ay,az,gx,gy,gz,rumbo,incl," + ",".join("a%d" % i for i in range(8)) + "," +
              ",".join("p%d" % i for i in range(8)) + "\n")

    motivo = "terminó"; rumbo_ini = rumbo = incl_max = 0.0
    try:
        # 1) Pose de pie despacio (1.5 s) y 2 s quieto para medir el sesgo del giroscopio
        acel, giro = leer()
        mandar(P0, 1500)
        gs, acs = [], []
        for _ in range(int(3.5 / DT)):
            acel, giro = leer(); mandar(P0, 20)
            gs.append(giro); acs.append(acel)
        sesgo = np.mean(gs[-100:], axis=0)
        a_rep = np.mean(acs[-100:], axis=0)
        print("sesgo giro °/s:", np.round(sesgo, 2), " acel reposo:", np.round(a_rep, 2))

        # 2) Caminata: 1 s de pie con la red, luego <seg> s caminando, luego 1.5 s parando
        mah = Mahony()
        for _ in range(100):                      # que el filtro asiente la inclinación inicial
            mah.actualizar(np.zeros(3), a_rep / 9.81, DT)
        w_, x_, y_, z_ = mah.q; incl0 = math.degrees(math.acos(np.clip(w_ * w_ - x_ * x_ - y_ * y_ + z_ * z_, -1, 1)))
        objetivo = np.zeros(8); correccion = np.zeros(8); fase = 0.0
        total = 1.0 + seg + 1.5
        t0 = time.time(); k = 0
        while True:
            t = k * DT
            if t > total: break
            cmd = vel if 1.0 <= t < 1.0 + seg else 0.0
            acel, giro = leer()
            g_rad = np.radians(giro - sesgo)
            a_g = acel / 9.81
            rumbo = mah.actualizar(g_rad, a_g, DT)
            # inclinación con la orientación del filtro (el acelerómetro crudo salta a 0.4–1.2 g en cada pisada)
            w_, x_, y_, z_ = mah.q
            incl = math.degrees(math.acos(np.clip(w_ * w_ - x_ * x_ - y_ * y_ + z_ * z_, -1, 1))) - incl0
            incl_max = max(incl_max, incl)
            if t < 1.0: rumbo_ini = rumbo
            obs = np.concatenate([a_g, g_rad * 0.25, correccion, [cmd / VEL_MAX], [math.sin(fase), math.cos(fase)],
                                  [1.0 if cmd > 0.005 else 0.0], [np.clip(rumbo, -RUMBO_MAX, RUMBO_MAX) / RUMBO_ESC]]).astype(np.float32)
            accion = pol(obs[None])[0] if red else np.zeros(8)
            correccion += FILTRO * (np.clip(accion, -1, 1) - correccion)
            deseado = referencia(fase, cmd) + CORRECCION * correccion
            objetivo = objetivo + np.clip(deseado - objetivo, -TOPE, TOPE)
            fase = (fase + 2 * math.pi * FRECUENCIA * DT) % (2 * math.pi) if cmd > 0.005 else 0.0
            p = a_pulsos(objetivo)
            if modo == "suelo" and incl > 35:
                motivo = "inclinación %.0f°" % incl; mandar(p); break
            mandar(p)
            log.write("%.3f,%.3f,%.3f,%s,%s,%.4f,%.1f,%s,%s\n" % (time.time() - t0, fase, cmd, ",".join("%.3f" % x for x in acel),
                      ",".join("%.2f" % x for x in giro - sesgo), rumbo, incl, ",".join("%.3f" % x for x in accion), ",".join(map(str, p))))
            k += 1
        real = time.time() - t0
        print("ciclos %d en %.2f s → %.1f ms por ciclo (debe ser ~20)" % (k, real, 1000 * real / max(k, 1)))
        print("giro %+.1f° (+ = izquierda), inclinación máxima %.0f°. Mide con cinta cuánto avanzó."
              % (math.degrees(rumbo - rumbo_ini), incl_max))
    except Exception as e:
        motivo = "error: %s" % e
    finally:
        # 3) Regresar despacio a la pose de pie y soltar
        try:
            leer(); mandar(P0, 1200)
            for _ in range(70): leer(); mandar(P0, 20)
            leer(); s.write(b"Q\n")
        except Exception:
            pass
        time.sleep(0.3); s.write(b"\x02"); s.close(); log.close()
        print("fin:", motivo, "→", nombre)


if __name__ == "__main__":
    main()
