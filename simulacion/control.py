"""Lógica de control compartida por el entrenamiento, la evaluación y el visor (solo numpy y mujoco).

Caminata base de trote (patas diagonales en pareja) + correcciones del controlador entrenado.
Servos con retraso de primer orden (~40 ms), como uno real, para que la simulación no premie vibrar.
"""
import numpy as np
import mujoco
import mechdog

DT_SIM = 0.002
N_SUB = 10                                   # 20 ms por decisión (50 Hz)
DT = DT_SIM * N_SUB
TOPE = np.radians(8 * 20 * mechdog.G)        # 8 µs/ms × 20 ms × 0.08 °/µs = 12.8° por decisión (seguridad)
TAU_SERVO = 0.04                             # s: retraso del servo real
VEL_MAX = 0.20                               # m/s (la caminata base da ~0.22 m/s con el paso más largo)
CORRECCION = 0.3                             # rad máximos de corrección sobre la caminata base
FILTRO = 0.35                                # suavizado de las correcciones (~45 ms): físicamente no pueden vibrar
N_OBS = 19                                   # acel 3 + giro 3 + correcciones 8 + vel 1 + fase 2 + caminando 1 + rumbo 1
RUMBO_ESC = 0.5                              # rad que corresponden a 1.0 en la observación (igual que v4/v5)
RUMBO_MAX = 1.5                              # rad: recorte (antes 0.5: con más de 28° de desvío ya no sabía cuánto)

# Caminata base: orden de servos = [hombro di, rodilla di, hombro ti, rodilla ti, hombro dd, rodilla dd, hombro td, rodilla td]
# Diagonales: delantera izq + trasera der en fase; delantera der + trasera izq en contrafase.
DESFASE = np.array([0.0, np.pi, np.pi, 0.0])          # di, ti, dd, td
FRECUENCIA = 2.5                                       # pasos por segundo de cada pata (con 2.0 se desvía de lado)
PIE = mechdog.pulsos_a_angulos(mechdog.P0)


def referencia(fase, cmd, amp_cadera=0.30, amp_rodilla=0.40):
    """Ángulos de la caminata base. Cadera: +adelante. Rodilla: +levanta el pie.
    Balanceo (pie en el aire) cuando cos(fase) > 0: la pata va hacia adelante levantada."""
    if cmd <= 0.005:
        return PIE.copy()
    s = np.clip(cmd / VEL_MAX, 0.0, 1.0)
    f = fase + DESFASE
    ref = PIE.copy()
    ref[0::2] += amp_cadera * max(s, 0.15) * np.sin(f)          # largo del paso según la velocidad pedida
    ref[1::2] += amp_rodilla * np.maximum(0.0, np.cos(f))
    return ref


class Mahony:
    """Estimador de orientación (cuaternión cuerpo→mundo) con giroscopio + acelerómetro (filtro de Mahony).
    El acelerómetro solo corrige la inclinación (cabeceo/alabeo); el rumbo sale de integrar el giroscopio."""

    def __init__(self, rumbo=0.0, kp=0.5):
        self.q = np.array([np.cos(rumbo / 2), 0.0, 0.0, np.sin(rumbo / 2)])
        self.kp = kp

    def actualizar(self, giro, acel, dt):
        w, x, y, z = self.q
        arriba = np.array([2 * (x * z - w * y), 2 * (y * z + w * x), w * w - x * x - y * y + z * z])  # z del mundo en el cuerpo
        n = np.linalg.norm(acel)
        g = giro + (self.kp * np.cross(acel / n, arriba) if n > 1e-6 else 0.0)
        dq = 0.5 * np.array([-x * g[0] - y * g[1] - z * g[2],
                             w * g[0] + y * g[2] - z * g[1],
                             w * g[1] - x * g[2] + z * g[0],
                             w * g[2] + x * g[1] - y * g[0]])
        self.q = self.q + dq * dt
        self.q /= np.linalg.norm(self.q)
        w, x, y, z = self.q
        return np.arctan2(2 * (x * y + w * z), 1 - 2 * (y * y + z * z))     # hacia dónde apunta la cabeza


class Perro:
    """Un MechDog simulado con servos realistas. Sirve para un perro suelto o para el perro i de una escena con varios."""

    def __init__(self, m, d, i=None):
        suf = "" if i is None else f"_{i}"
        self.m, self.d = m, d
        self.cuerpo = m.body("cuerpo" + suf).id
        self.q = m.jnt_qposadr[m.body_jntadr[self.cuerpo]]
        self.v = m.jnt_dofadr[m.body_jntadr[self.cuerpo]]
        self.act = np.array([m.actuator("s%d%s" % (k + 1, suf)).id for k in range(8)])
        self.ia = m.sensor("acel" + suf).adr[0]
        self.ig = m.sensor("giro" + suf).adr[0]
        self.pies = [m.geom(f"pie_{n}{suf}").id for n in ("di", "ti", "dd", "td")]

    def colocar(self, x=0.0, y=0.0, ang=None, z=0.0, giro=0.0):
        """z: altura del suelo donde se coloca (terreno irregular). giro: rumbo inicial (rad) respecto a la
        dirección que debe seguir (+x); el perro "sabe" que está girado (como si un tope lo hubiera desviado)."""
        ang = PIE.copy() if ang is None else ang
        self.d.qpos[self.q:self.q + 3] = [x, y, z + 0.083]
        self.d.qpos[self.q + 3:self.q + 7] = [np.cos(giro / 2), 0, 0, np.sin(giro / 2)]
        self.d.qpos[self.q + 7:self.q + 15] = ang
        self.d.qvel[self.v:self.v + 14] = 0
        self.d.ctrl[self.act] = ang
        self.objetivo = ang.copy()        # orden mandada (con tope de velocidad)
        self.servo = ang.copy()           # lo que el servo alcanza a seguir (con retraso)
        self.accion = np.zeros(8)         # última decisión del controlador (cruda)
        self.correccion = np.zeros(8)     # corrección aplicada (suavizada)
        self.fase = 0.0
        self.tau = TAU_SERVO
        self.rumbo = giro                 # giroscopio z integrado (rad, +izquierda): lo que el perro cree que giró
        self.sesgo = 0.0                  # error fijo del giroscopio (rad/s); el entrenamiento lo varía
        self.orientacion = Mahony(giro)              # orientación estimada (para el rumbo)
        self.giro_acum, self.n_acum = np.zeros(3), 0  # promedio del giroscopio entre decisiones (filtro del sensor)

    def ordenar(self, accion, cmd):
        """Aplica una decisión: caminata base + corrección, con tope de velocidad. Devuelve el cambio de orden."""
        self.accion = np.clip(accion, -1, 1)
        self.correccion += FILTRO * (self.accion - self.correccion)
        deseado = referencia(self.fase, cmd) + CORRECCION * self.correccion
        nuevo = self.objetivo + np.clip(deseado - self.objetivo, -TOPE, TOPE)
        cambio = nuevo - self.objetivo
        self.objetivo = nuevo
        self.fase = (self.fase + 2 * np.pi * FRECUENCIA * DT) % (2 * np.pi) if cmd > 0.005 else 0.0
        return cambio

    def subpaso(self):
        """Antes de cada paso de física: el servo sigue a la orden con retraso."""
        self.servo += (self.objetivo - self.servo) * (DT_SIM / self.tau)
        self.d.ctrl[self.act] = self.servo

    def obs(self, cmd, rng=None):
        acel0 = self.d.sensordata[self.ia:self.ia + 3] / 9.81
        giro0 = self.d.sensordata[self.ig:self.ig + 3]
        acel, giro = acel0, giro0
        if rng is not None:                # ruido grande en lo que ve la red: la hace robusta
            acel = acel0 + rng.normal(0, 0.05, 3)
            giro = giro0 + rng.normal(0, 0.1, 3)
        giro = giro + np.array([0.0, 0.0, self.sesgo])
        # Rumbo (v9): orientación completa con cuaterniones + corrección de inclinación con el acelerómetro
        # (filtro de Mahony), cada 20 ms, con el giroscopio promediado (como el filtro interno del sensor) y
        # ruido realista (el QMI8658 real tiene ~0.1 °/s; aquí 0.005 rad/s). El rumbo es hacia dónde apunta
        # el eje x (la cabeza). Historia: v3–v6 integraban el eje z del cuerpo con ruido de 0.1 rad/s (5–10° de
        # error); v7–v8 el giro sobre la vertical (2–5° de error: el balanceo de lado + adelante-atrás del
        # trote cambia la dirección sin giro vertical medible). Corre igual en el ESP32.
        g_prom = self.giro_acum / self.n_acum if self.n_acum else giro0
        self.giro_acum, self.n_acum = np.zeros(3), 0
        g_est = g_prom + (rng.normal(0, 0.005, 3) if rng is not None else 0) + np.array([0.0, 0.0, self.sesgo])
        a_est = acel0 + (rng.normal(0, 0.02, 3) if rng is not None else 0)
        self.rumbo = self.orientacion.actualizar(g_est, a_est, DT)
        return np.concatenate([acel, giro * 0.25, self.correccion, [cmd / VEL_MAX],
                               [np.sin(self.fase), np.cos(self.fase)], [1.0 if cmd > 0.005 else 0.0],
                               [np.clip(self.rumbo, -RUMBO_MAX, RUMBO_MAX) / RUMBO_ESC]]).astype(np.float32)

    def rumbo_real(self):
        """Ángulo real del cuerpo alrededor del eje vertical (rad, +izquierda)."""
        R = self.d.xmat[self.cuerpo].reshape(3, 3)
        return np.arctan2(R[1, 0], R[0, 0])

    # Estado del cuerpo (para recompensas y diagnósticos)
    def estado(self):
        R = self.d.xmat[self.cuerpo].reshape(3, 3)
        v = R.T @ self.d.qvel[self.v:self.v + 3]
        w = self.d.qvel[self.v + 3:self.v + 6]
        return R, v, w, self.d.xpos[self.cuerpo, 2]

    def en_aire(self):
        return np.array([self.d.geom_xpos[g][2] > 0.0055 for g in self.pies])


def paso(perros, m, d):
    """Avanza 20 ms la física de todos los perros con sus servos realistas."""
    if len(perros) == 1:
        p = perros[0]
        for _ in range(N_SUB):
            p.subpaso()
            mujoco.mj_step(m, d)
            p.giro_acum += d.sensordata[p.ig:p.ig + 3]; p.n_acum += 1
        return
    # Varios perros: el retraso de todos los servos de una vez
    act = np.concatenate([p.act for p in perros])
    obj = np.concatenate([p.objetivo for p in perros])
    srv = np.concatenate([p.servo for p in perros])
    k = DT_SIM / np.repeat([p.tau for p in perros], 8)
    for _ in range(N_SUB):
        srv += (obj - srv) * k
        d.ctrl[act] = srv
        mujoco.mj_step(m, d)
        for p in perros:
            p.giro_acum += d.sensordata[p.ig:p.ig + 3]; p.n_acum += 1
    for i, p in enumerate(perros):
        p.servo = srv[8 * i:8 * i + 8].copy()
