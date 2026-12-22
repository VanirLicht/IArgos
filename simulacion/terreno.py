"""Terreno irregular para el MechDog: un mapa de alturas (hfield) de MuJoCo que se regenera en cada episodio.

Tipos (dificultad d de 0 a 1; los máximos están pensados para lo que el perro real podría intentar):
  plano       sin nada
  rugoso      lomitas suaves de hasta ±1.2 cm·d y grava fina
  rampas      subidas y bajadas de hasta 15°·d a lo largo del camino
  ladera      pendiente de lado (alabeo) de hasta 7°·d, con algo de rugosidad (el MechDog no tiene articulaciones
              laterales y es alto y angosto: con 10° de lado se voltea aun con buen control)
  escalones   escalones de subida o bajada de hasta 2.5 cm·d
  piedras     piedras/cajas sueltas de 1 a 4 cm·d de alto (el perro de verdad libró una de 3–5 cm)
  mezcla      rugoso + otro tipo al azar

El perro arranca en x = INICIO, mirando a +x, sobre una plataforma plana de 30 cm.
Ejes del mapa: columnas a lo largo de x, filas a lo largo de y (fila 0 en y = -RY), como en MuJoCo.
"""
import numpy as np
import mujoco

import mechdog

RX, RY = 3.0, 1.5            # medio largo / medio ancho del mapa (m)
CELDA = 0.02                 # 2 cm por punto
NCOL, NFIL = int(2 * RX / CELDA) + 1, int(2 * RY / CELDA) + 1
ALTO_MAX = 0.6               # rango de alturas representable (m)
BASE = 0.25                  # altura del terreno "plano" (deja lugar para bajar)
INICIO = -2.5                # x donde arranca el perro
TIPOS = ["plano", "rugoso", "rampas", "ladera", "escalones", "piedras", "mezcla"]

X = np.linspace(-RX, RX, NCOL)[None, :]
Y = np.linspace(-RY, RY, NFIL)[:, None]


def asset():
    return (f'\n    <hfield name="terreno" nrow="{NFIL}" ncol="{NCOL}" size="{RX} {RY} {ALTO_MAX} 0.05"/>'
            '\n    <texture name="t_terreno" type="2d" builtin="checker" rgb1="0.45 0.40 0.33" rgb2="0.38 0.34 0.28" width="64" height="64"/>'
            f'\n    <material name="m_terreno" texture="t_terreno" texrepeat="{RX * 4:.0f} {RY * 4:.0f}"/>')


def extra():
    return '\n    <geom name="terreno" type="hfield" hfield="terreno" material="m_terreno" contype="1" conaffinity="1"/>'


def construir():
    """Modelo del MechDog con el mapa de alturas (todo plano hasta que se llame a poner())."""
    return mechdog.construir(asset=asset(), extra=extra())


def _ruido(rng, celda, amp):
    """Ruido suave: valores al azar cada `celda` metros, interpolados."""
    nx, ny = int(2 * RX / celda) + 2, int(2 * RY / celda) + 2
    g = rng.uniform(-amp, amp, (ny, nx))
    fx = (X + RX) / celda; fy = (Y + RY) / celda
    ix, iy = np.floor(fx).astype(int), np.floor(fy).astype(int)
    tx, ty = fx - ix, fy - iy
    tx, ty = tx * tx * (3 - 2 * tx), ty * ty * (3 - 2 * ty)
    a, b = g[iy, ix], g[iy, ix + 1]
    c, d = g[iy + 1, ix], g[iy + 1, ix + 1]
    return (a * (1 - tx) + b * tx) * (1 - ty) + (c * (1 - tx) + d * tx) * ty


def generar(tipo, d, rng):
    """Devuelve las alturas (NFIL × NCOL, metros sobre el fondo del mapa)."""
    H = np.zeros((NFIL, NCOL))
    x = np.broadcast_to(X, H.shape)
    if tipo == "mezcla":
        H += generar("rugoso", d * 0.6, rng) - BASE
        tipo = rng.choice(["rampas", "ladera", "escalones", "piedras"])
    if tipo == "rugoso":
        H += _ruido(rng, 0.12, 0.012 * d) + _ruido(rng, 0.04, 0.003 * d)
    elif tipo == "rampas":
        perfil = np.zeros(NCOL); h = 0.0; xs = X[0]
        pos = INICIO + 0.3
        tramos = []
        while pos < RX:
            largo = rng.uniform(0.3, 0.8)
            ang = rng.choice([-1, 0, 1]) * rng.uniform(0.3, 1.0) * np.radians(15) * d
            tramos.append((pos, pos + largo, ang)); pos += largo
        for i, xv in enumerate(xs):
            if xv > INICIO + 0.3:
                for a0, a1, ang in tramos:
                    if a0 <= xv < a1:
                        h += np.tan(ang) * CELDA
                        break
            perfil[i] = h
        perfil = np.clip(perfil, -BASE + 0.01, ALTO_MAX - BASE - 0.01)
        H += perfil[None, :]
    elif tipo == "ladera":
        ang = rng.choice([-1, 1]) * np.radians(7) * d
        H += np.tan(ang) * Y * np.clip((x - INICIO - 0.3) / 0.5, 0, 1) + _ruido(rng, 0.12, 0.004 * d)
    elif tipo == "escalones":
        perfil = np.zeros(NCOL); h = 0.0; sig = INICIO + 0.3 + rng.uniform(0.1, 0.4)
        for i, xv in enumerate(X[0]):
            if xv >= sig:
                h += rng.choice([-1, 1]) * rng.uniform(0.4, 1.0) * 0.025 * d
                h = float(np.clip(h, -0.15, 0.15))
                sig = xv + rng.uniform(0.3, 0.6)
            perfil[i] = h
        H += perfil[None, :]
    elif tipo == "piedras":
        n = int(rng.integers(15, 40))
        for _ in range(n):
            cx, cy = rng.uniform(INICIO + 0.4, RX), rng.uniform(-0.4, 0.4)
            ax_, ay_ = rng.uniform(0.03, 0.10), rng.uniform(0.03, 0.15)
            alto = rng.uniform(0.01, 0.04) * d
            H[(np.abs(x - cx) < ax_) & (np.abs(Y - cy) < ay_)] += alto
    # plataforma plana de salida
    H[:, (X[0] > INICIO - 0.3) & (X[0] < INICIO + 0.3)] = 0.0
    return np.clip(H + BASE, 0.0, ALTO_MAX)


def poner(m, H):
    """Copia las alturas al modelo (MuJoCo usa el mapa directamente para las colisiones)."""
    hid = m.hfield("terreno").id
    adr = m.hfield_adr[hid]
    m.hfield_data[adr:adr + NFIL * NCOL] = (H / ALTO_MAX).ravel().astype(np.float32)


def altura(H, x, y):
    """Altura del terreno (m) en el punto (x, y), por el punto de la rejilla más cercano."""
    j = int(np.clip(round((x + RX) / CELDA), 0, NCOL - 1))
    i = int(np.clip(round((y + RY) / CELDA), 0, NFIL - 1))
    return H[i, j]


if __name__ == "__main__":
    # Comprobación: una caja en (1.0, 0.5) debe ser donde MuJoCo dice que está
    m = construir()
    d = mujoco.MjData(m)
    H = np.full((NFIL, NCOL), BASE)
    H[(np.abs(X - 1.0) < 0.1) & (np.abs(Y - 0.5) < 0.1)] = BASE + 0.1
    poner(m, H)
    mujoco.mj_forward(m, d)
    for (px, py) in ((1.0, 0.5), (1.0, -0.5), (-1.0, 0.5)):
        ray = mujoco.mj_ray(m, d, np.array([px, py, 1.0]), np.array([0, 0, -1.0]), None, 1, -1, np.zeros(1, np.int32))
        print(f"rayo en ({px}, {py}): suelo a {1.0 - ray:.3f} m (esperado {altura(H, px, py):.3f})")
