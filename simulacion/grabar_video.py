"""Video del recorrido final: circuito con todos los terrenos seguidos y dos MechDog lado a lado
(carril izquierdo = controlador A, carril derecho = controlador B; por omisión v4 contra el actual).

Circuito (a lo largo de x): plano → rugoso → rampa de subida de RAMPA° (8: la v5 la sube, la v4 no; 10° o más ninguna) → meseta → bajada → 2 escalones arriba y
2 abajo (2 cm) → piedras de 1–4 cm → ladera de 10° de lado.

Uso (WSL, sin ventana):  MUJOCO_GL=egl python grabar_video.py [salida.mp4] [politica_A.npz] [politica_B.npz]
"""
import os, re, sys
import numpy as np
import mujoco

import mechdog
import control as C
import terreno as T
from politica import Politica

AQUI = os.path.dirname(os.path.abspath(__file__))
CARRIL = 0.35
RAMPA = float(os.environ.get("RAMPA", 8))
VEL = 0.18
SEGUNDOS = float(os.environ.get("VIDEO_SEG", 32))
ANCHO, ALTO, FPS = 1280, 720, 25


def circuito():
    rng = np.random.default_rng(3)
    xs = T.X[0]
    perfil = np.zeros(T.NCOL)
    x0 = T.INICIO + 0.3
    h = 0.0
    tramos = [("plano", 0.4), ("rugoso", 0.5), ("sube", 0.5), ("plano", 0.3), ("baja", 0.5),
              ("esc+", 0.35), ("esc+", 0.35), ("esc-", 0.35), ("esc-", 0.35), ("piedras", 0.8), ("ladera", 0.8)]
    limites, pos = [], x0
    for nombre, largo in tramos:
        limites.append((nombre, pos, pos + largo)); pos += largo
    H = np.zeros((T.NFIL, T.NCOL))
    for i, xv in enumerate(xs):
        for nombre, a, b in limites:
            if a <= xv < b:
                if nombre == "sube":
                    h += np.tan(np.radians(RAMPA)) * T.CELDA
                elif nombre == "baja":
                    h -= np.tan(np.radians(RAMPA)) * T.CELDA
                elif nombre.startswith("esc") and abs(xv - a) < T.CELDA / 2:
                    h += 0.02 if nombre == "esc+" else -0.02
                break
        perfil[i] = h
    H += perfil[None, :]
    Y = np.broadcast_to(T.Y, H.shape); X = np.broadcast_to(T.X, H.shape)
    for nombre, a, b in limites:
        zona = (X >= a) & (X < b)
        if nombre == "rugoso":
            borde = np.clip(np.minimum(X - a, b - X) / 0.15, 0, 1)          # entra y sale suave (sin escalón)
            H += borde * (T._ruido(rng, 0.12, 0.012) + T._ruido(rng, 0.04, 0.003))
        elif nombre == "piedras":
            for _ in range(45):
                cx, cy = rng.uniform(a, b), rng.uniform(-0.7, 0.7)
                ax_, ay_ = rng.uniform(0.03, 0.08), rng.uniform(0.03, 0.12)
                H[(np.abs(X - cx) < ax_) & (np.abs(Y - cy) < ay_)] += rng.uniform(0.01, 0.04)
        elif nombre == "ladera":
            entrada = np.clip((X - a) / 0.2, 0, 1)
            H += np.where(X >= a, np.tan(np.radians(10)) * Y * entrada, 0)
    return np.clip(H + T.BASE, 0, T.ALTO_MAX), limites


def escena():
    base = mechdog.mjcf(mechdog.construir().body_ipos[1].tolist(), asset=T.asset(), extra=T.extra())
    cuerpo = re.search(r'(    <body name="cuerpo".*?\n    </body>)', base, re.S).group(1)
    act = re.search(r"<actuator>(.*?)</actuator>", base, re.S).group(1)
    sen = re.search(r"<sensor>(.*?)</sensor>", base, re.S).group(1)
    ren = lambda txt, i: re.sub(r'\b(name|joint|site)="([^"]+)"', lambda m: f'{m.group(1)}="{m.group(2)}_{i}"', txt)
    colores = ["0.55 0.55 0.6 1", "0.95 0.75 0.1 1"]           # A gris, B amarillo
    cuerpos = [ren(cuerpo, i).replace('rgba="0.95 0.75 0.1 1"', f'rgba="{colores[i]}"') for i in range(2)]
    xml = base.replace(cuerpo, "\n".join(cuerpos))
    xml = xml.replace(act, ren(act, 0) + ren(act, 1)).replace(sen, ren(sen, 0) + ren(sen, 1))
    xml = xml.replace("<mujoco model=\"mechdog\">", f'<mujoco model="mechdog">\n  <visual><global offwidth="{ANCHO}" offheight="{ALTO}"/><quality shadowsize="4096"/><headlight ambient="0.45 0.45 0.45" diffuse="0.5 0.5 0.5" specular="0.1 0.1 0.1"/></visual>')
    xml = xml.replace("<asset>", '<asset>\n    <texture type="skybox" builtin="gradient" rgb1="0.65 0.78 0.92" rgb2="0.25 0.3 0.38" width="512" height="512"/>', 1)
    xml = xml.replace('<light pos="0 0 1"/>', '<light pos="0 0 3" dir="0.3 0.3 -1" directional="true" diffuse="0.7 0.7 0.7" castshadow="true"/>')
    return xml.replace('timestep="0.001"', f'timestep="{C.DT_SIM}"')


if __name__ == "__main__":
    import imageio
    salida = sys.argv[1] if len(sys.argv) > 1 else os.path.join(AQUI, "videos", "recorrido_final.mp4")
    rutas = [sys.argv[2] if len(sys.argv) > 2 else os.path.join(AQUI, "modelos", "v4", "politica.npz"),
             sys.argv[3] if len(sys.argv) > 3 else os.path.join(AQUI, "modelos", "politica.npz")]
    os.makedirs(os.path.dirname(salida), exist_ok=True)
    m = mujoco.MjModel.from_xml_string(escena())
    m.opt.timestep = C.DT_SIM
    d = mujoco.MjData(m)
    H, limites = circuito()
    T.poner(m, H)
    perros = [C.Perro(m, d, i) for i in range(2)]
    pols = [Politica(r) for r in rutas]
    for i, p in enumerate(perros):
        y = CARRIL if i == 0 else -CARRIL
        p.colocar(T.INICIO, y, z=T.altura(H, T.INICIO, y))
    mujoco.mj_forward(m, d)
    rng = np.random.default_rng(0)
    r = mujoco.Renderer(m, ALTO, ANCHO)
    cam = mujoco.MjvCamera()
    cam.type = mujoco.mjtCamera.mjCAMERA_FREE
    cam.distance, cam.elevation, cam.azimuth = 1.5, -22, 125
    caido = [None, None]
    escritor = imageio.get_writer(salida, fps=FPS, codec="libx264", quality=8, macro_block_size=8)
    cada = max(1, round(1 / (FPS * C.DT)))
    for k in range(int(SEGUNDOS / C.DT)):
        for i, p in enumerate(perros):
            p.ordenar(pols[i](p.obs(VEL, rng)[None])[0], VEL)
        C.paso(perros, m, d)
        for i, p in enumerate(perros):
            R, v, w, z = p.estado()
            x, y = d.xpos[p.cuerpo, :2]
            if caido[i] is None and (R[2, 2] < 0.5 or z - T.altura(H, x, y) < 0.035):
                caido[i] = (k * C.DT, x)
                print(f"perro {'AB'[i]} se cayó a los {k * C.DT:.1f} s en x = {x:.2f} m", flush=True)
        if k % cada == 0:
            centro = np.mean([d.xpos[p.cuerpo] for p in perros], 0)
            cam.lookat[:] = cam.lookat * 0.9 + centro * 0.1 if k else centro
            sep = np.linalg.norm(d.xpos[perros[0].cuerpo] - d.xpos[perros[1].cuerpo])
            cam.distance = cam.distance * 0.95 + (1.2 + 1.3 * sep) * 0.05      # se aleja si se separan
            r.update_scene(d, cam)
            escritor.append_data(r.render())
    escritor.close()
    for i, p in enumerate(perros):
        x = d.xpos[p.cuerpo, 0]
        tramo = next((n for n, a, b in limites if a <= x < b), "fin")
        print(f"perro {'AB'[i]} ({os.path.basename(os.path.dirname(rutas[i])) or 'actual'}): llegó a x = {x:.2f} m "
              f"(tramo {tramo}), {'se cayó' if caido[i] else 'sin caerse'}")
    print("video:", salida)
