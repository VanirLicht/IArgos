"""Muestra muchos MechDog simulados a la vez, manejados por el controlador entrenado, en el visor de MuJoCo.

Cada perro tiene su propio peso, fricción, fuerza y retraso de servos (como en el entrenamiento).
Una fila de perros, cada uno con su velocidad pedida: el primero quieto, el último a 20 cm/s.
(Con más de 10 perros se hacen varias filas.) La cámara sigue a un perro desde el inicio.
Ratón: arrastrar = girar, clic derecho = mover, rueda = acercar.
Teclas: N = seguir al siguiente perro · S = soltar/volver a seguir la cámara
        C = activar/desactivar el controlador (sin él: solo la caminata base de trote)
        R = reiniciar a todos · Espacio = pausa
Corre en Windows con solo mujoco y numpy (el controlador sale de modelos/politica.npz, ver exportar_politica.py).

Uso:  python ver.py [n_perros]              (por omisión 10, en piso plano)
      python ver.py [n_perros] circuito     en el circuito de terreno irregular del video (hasta 6 perros)
"""
import os, re, sys, time
import numpy as np
import mujoco
import mujoco.viewer

import mechdog
import control as C
import terreno as T
from politica import Politica

AQUI = os.path.dirname(os.path.abspath(__file__))
CIRCUITO = "circuito" in sys.argv
N = int(sys.argv[1]) if len(sys.argv) > 1 and sys.argv[1].isdigit() else (4 if CIRCUITO else 10)
if CIRCUITO:
    N = min(N, 6)
LADO = min(N, 10)                             # perros por fila
SEP = 0.35                                    # m entre perros (de lado)


def escena():
    base = mechdog.mjcf(mechdog.construir().body_ipos[1].tolist(), asset=T.asset() if CIRCUITO else "")
    cuerpo = re.search(r'(    <body name="cuerpo".*?\n    </body>)\n  </worldbody>', base, re.S).group(1)
    act = re.search(r"<actuator>(.*?)</actuator>", base, re.S).group(1)
    sen = re.search(r"<sensor>(.*?)</sensor>", base, re.S).group(1)
    cab = base[:base.index("<worldbody>")]
    renombrar = lambda txt, i: re.sub(r'\b(name|joint|site)="([^"]+)"', lambda m: f'{m.group(1)}="{m.group(2)}_{i}"', txt)
    cuerpos, acts, sens = [], [], []
    for i in range(N):
        cuerpos.append(renombrar(cuerpo, i)); acts.append(renombrar(act, i)); sens.append(renombrar(sen, i))
    largo, ancho = 12.0, LADO * SEP + 2
    return (cab + f"""<visual><global offwidth="1280" offheight="720"/><quality shadowsize="2048"/></visual>
  <asset>
    <texture name="cuadros" type="2d" builtin="checker" rgb1="0.32 0.33 0.36" rgb2="0.26 0.27 0.30" width="300" height="300"/>
    <material name="piso" texture="cuadros" texrepeat="{largo * 4:.0f} {ancho * 4:.0f}"/>
  </asset>
  <worldbody>
    <light pos="0 0 6" dir="0 0 -1" directional="true"/>
    <geom name="suelo" type="plane" size="{largo} {ancho} 0.1" pos="{largo - 1} {-LADO * SEP / 2} 0" material="piso" contype="1" conaffinity="1"/>
""" + (T.extra() + "\n" if CIRCUITO else "") + "\n".join(cuerpos) + "\n  </worldbody>\n  <actuator>" + "".join(acts) + "\n  </actuator>\n  <sensor>"
            + "".join(sens) + "\n  </sensor>\n</mujoco>").replace('timestep="0.001"', f'timestep="{C.DT_SIM}"')


if __name__ == "__main__":
    m = mujoco.MjModel.from_xml_string(escena())
    m.opt.timestep = C.DT_SIM
    d = mujoco.MjData(m)
    rng = np.random.default_rng(0)
    perros = [C.Perro(m, d, i) for i in range(N)]

    # Cada perro distinto, como en el entrenamiento
    for i, p in enumerate(perros):
        m.body_mass[p.cuerpo] *= rng.uniform(0.8, 1.25)
        k = rng.uniform(0.7, 1.3)
        m.actuator_gainprm[p.act, 0] *= k
        m.actuator_biasprm[p.act, 1] *= k
        f = rng.uniform(0.3, 1.0)
        for g in range(m.ngeom):
            if m.geom_bodyid[g] != 0 and m.body_rootid[m.geom_bodyid[g]] == p.cuerpo:
                m.geom_friction[g, 0] = f
    tau = rng.uniform(0.025, 0.07, N)
    cmd = np.array([(i % LADO) / max(LADO - 1, 1) * C.VEL_MAX for i in range(N)])

    def reiniciar():
        mujoco.mj_resetData(m, d)
        for i, p in enumerate(perros):
            p.colocar((i // LADO) * 0.0, -(i % LADO) * SEP)
            p.tau = tau[i]
        mujoco.mj_forward(m, d)

    # Filas = misma velocidad pedida a lo largo de y; todos avanzan en +x
    if CIRCUITO:
        from grabar_video import circuito
        H, _ = circuito()
        T.poner(m, H)

    def colocar_en_rejilla():
        mujoco.mj_resetData(m, d)
        for i, p in enumerate(perros):
            if CIRCUITO:                       # carriles a lo ancho del circuito, todos en la salida
                y = 0.9 - i * 1.8 / max(N - 1, 1)
                p.colocar(T.INICIO, y, z=T.altura(H, T.INICIO, y))
                p.tau = tau[i]
                continue
            fila, col = i // LADO, i % LADO
            p.colocar(-fila * 0.30, -col * SEP)
            p.tau = tau[i]
        mujoco.mj_forward(m, d)

    colocar_en_rejilla()
    politica = Politica(os.path.join(AQUI, "modelos", "politica.npz"))
    estado = {"controlador": True, "reiniciar": False, "seguido": min(N - 1, LADO // 2), "seguir": True, "camara": True}

    def describir():
        i = estado["seguido"]
        print(f"siguiendo al perro {i + 1} de {N}: velocidad pedida {cmd[i] * 100:.0f} cm/s", flush=True)

    def tecla(k):
        if k == ord("C"):
            estado["controlador"] = not estado["controlador"]
            print("controlador", "ACTIVADO" if estado["controlador"] else "APAGADO (solo caminata base)", flush=True)
        elif k == ord("R"):
            estado["reiniciar"] = True
            print("reiniciando", flush=True)
        elif k == ord("N"):
            estado["seguido"] = (estado["seguido"] + 1) % N; estado["seguir"] = True; estado["camara"] = True
            describir()
        elif k == ord("S"):
            estado["seguir"] = not estado["seguir"]; estado["camara"] = True
            print("cámara", "siguiendo" if estado["seguir"] else "libre", flush=True)

    print("Teclas: N siguiente perro · S soltar/seguir cámara · C controlador · R reiniciar · Espacio pausa", flush=True)
    describir()
    with mujoco.viewer.launch_passive(m, d, key_callback=tecla) as v:
        while v.is_running():
            if estado["camara"]:
                with v.lock():
                    if estado["seguir"]:
                        v.cam.type = mujoco.mjtCamera.mjCAMERA_TRACKING
                        v.cam.trackbodyid = perros[estado["seguido"]].cuerpo
                        v.cam.distance, v.cam.elevation, v.cam.azimuth = 0.55, -15, 120
                    else:
                        v.cam.type = mujoco.mjtCamera.mjCAMERA_FREE
                        v.cam.lookat[:] = d.xpos[perros[estado["seguido"]].cuerpo]
                        v.cam.distance, v.cam.elevation, v.cam.azimuth = LADO * SEP * 1.2, -30, 210
                estado["camara"] = False
            t0 = time.time()
            if estado["reiniciar"]:
                colocar_en_rejilla(); estado["reiniciar"] = False
            if estado["controlador"]:
                acc = politica(np.stack([p.obs(cmd[i], rng) for i, p in enumerate(perros)]))
            else:
                acc = np.zeros((N, 8))
            for i, p in enumerate(perros):
                p.ordenar(acc[i], cmd[i])
            C.paso(perros, m, d)
            v.sync()
            time.sleep(max(0.0, C.DT - (time.time() - t0)))
