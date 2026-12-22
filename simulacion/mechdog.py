"""Modelo físico del MechDog para MuJoCo.

Genera el MJCF a partir de las mismas medidas y calibración que el editor de animaciones
(animaciones/editor/editor.js, bloque CAL) y convierte pulsos de servo (µs) en ángulos.

Ejes del robot: x hacia la cabeza, y hacia la izquierda, z hacia arriba. Unidades: metros, kg.
Servos: 1/2 delantera izq (hombro/rodilla), 3/4 trasera izq, 5/6 delantera der, 7/8 trasera der.
"""
import math
import numpy as np
import mujoco

# ── Calibración (igual que el editor) ──────────────────────────────────────────
G = 0.08                    # grados por µs
L1, L2 = 0.062, 0.066       # muslo, espinilla + punta
HX, HY = 0.063, 0.046       # hombros: ±63 mm hacia adelante/atrás, ±46 mm de lado
P0 = [2127, 1619, 2196, 1602, 873, 1381, 804, 1398]
DIR = [-1, 1, -1, 1, 1, -1, 1, -1]
PIE0 = {"del": (-0.00375, -0.080), "tra": (-0.00825, -0.080)}
CM = (0.0, 0.0, 0.020)      # centro de masa de todo el perro, calibrado con el sensor (pose de pie)

# ── Masas (estimadas: 560 g en total según Unit Electronics; los 8 servos van en el cuerpo) ──
MASA_TOTAL = 0.560
MASA_MUSLO = 0.016
MASA_ESPINILLA = 0.012
MASA_CUERPO = MASA_TOTAL - 4 * (MASA_MUSLO + MASA_ESPINILLA)

# ── Servos (pequeños de engranes, ~3 kg·cm; ajustables al validar) ──
SERVO = dict(kp=4.0, fuerza=0.40, amort=0.03, armadura=0.0008)   # ajustado con ajustar.py

PATAS = [  # nombre, signo x, signo y, índice hombro, índice rodilla, tipo
    ("di", 1, 1, 0, 1, "del"),
    ("ti", -1, 1, 2, 3, "tra"),
    ("dd", 1, -1, 4, 5, "del"),
    ("td", -1, -1, 6, 7, "tra"),
]


def ik(dx, dz):
    """Ángulos (rad, en el plano x-z) de muslo y espinilla con la rodilla hacia atrás."""
    d = math.hypot(dx, dz)
    a = math.acos((L1**2 + d * d - L2**2) / (2 * L1 * d))
    muslo = math.atan2(dz, dx) - a
    return muslo, math.atan2(dz - L1 * math.sin(muslo), dx - L1 * math.cos(muslo))


ANG0 = {t: ik(*PIE0[t]) for t in PIE0}


def pulsos_a_angulos(p):
    """Pulsos (8 valores µs) → ángulos de las 8 articulaciones del modelo (rad).

    Hombro: giro del muslo. Rodilla: giro de la espinilla respecto al muslo (la rodilla es relativa)."""
    return np.array([math.radians(DIR[i] * G * (p[i] - P0[i])) for i in range(8)])


def _cuat_y(ang):
    """Cuaternión que gira el eje x local hasta el ángulo `ang` del plano x-z (eje de giro -y)."""
    return f"{math.cos(ang / 2):.6f} 0 {-math.sin(ang / 2):.6f} 0"


def mjcf(cm_cuerpo=(0.0, 0.0, 0.030), friccion=0.4, extra="", asset=""):
    """extra: XML que se agrega al mundo (p. ej. obstáculos). asset: XML de recursos (p. ej. un mapa de alturas)."""
    patas = []
    for n, sx, sy, ih, ik_, tipo in PATAS:
        m0, e0 = ANG0[tipo]
        patas.append(f"""
      <body name="muslo_{n}" pos="{sx*HX} {sy*HY} 0" quat="{_cuat_y(m0)}">
        <joint name="hombro_{n}" axis="0 -1 0" range="-2.2 2.2"/>
        <geom class="pata" type="capsule" fromto="0 0 0 {L1} 0 0" size="0.006" mass="{MASA_MUSLO}"/>
        <body name="espinilla_{n}" pos="{L1} 0 0" quat="{_cuat_y(e0 - m0)}">
          <joint name="rodilla_{n}" axis="0 -1 0" range="{math.radians(18) - (e0 - m0):.4f} {math.radians(165) - (e0 - m0):.4f}"/>
          <geom class="pata" type="capsule" fromto="0 0 0 {L2 - 0.004} 0 0" size="0.005" mass="{MASA_ESPINILLA}"/>
          <geom name="pie_{n}" class="pie" type="sphere" pos="{L2 - 0.004} 0 0" size="0.004" mass="0"/>
        </body>
      </body>""")
    act = "".join(
        f'\n    <position name="s{i+1}" joint="{("hombro_" if i % 2 == 0 else "rodilla_") + PATAS[i // 2][0]}" class="servo"/>'
        for i in range(8))
    k = SERVO
    return f"""<mujoco model="mechdog">
  <compiler angle="radian"/>
  <option timestep="0.001" integrator="implicitfast"/>
  <default>
    <joint damping="{k['amort']}" armature="{k['armadura']}" limited="true"/>
    <geom contype="0" conaffinity="1" friction="{friccion} 0.02 0.001" solref="0.004 1"/>
    <default class="pata"><geom rgba="0.15 0.15 0.15 1"/></default>
    <default class="pie"><geom rgba="0.9 0.3 0.1 1"/></default>
    <default class="servo"><position kp="{k['kp']}" forcerange="-{k['fuerza']} {k['fuerza']}" forcelimited="true" ctrlrange="-2.2 2.2"/></default>
  </default>
  <asset>{asset}</asset>
  <worldbody>
    <light pos="0 0 1"/>
    <geom name="suelo" type="plane" size="2 2 0.1" contype="1" conaffinity="1" rgba="0.3 0.3 0.35 1"/>
    <body name="cuerpo" pos="0 0 0.09">
      <freejoint/>
      <inertial pos="{cm_cuerpo[0]:.5f} {cm_cuerpo[1]:.5f} {cm_cuerpo[2]:.5f}" mass="{MASA_CUERPO:.4f}"
                diaginertia="{MASA_CUERPO*(0.072**2+0.038**2)/12:.6g} {MASA_CUERPO*(0.176**2+0.038**2)/12:.6g} {MASA_CUERPO*(0.176**2+0.072**2)/12:.6g}"/>
      <geom name="caja" type="box" pos="0 0 0.014" size="0.088 0.036 0.019" mass="0" rgba="0.95 0.75 0.1 1"/>
      <geom name="cabeza" type="box" pos="0.098 0 0.008" size="0.008 0.022 0.010" mass="0" rgba="0.2 0.2 0.2 1"/>
      <site name="imu" pos="0 0 0.014"/>{''.join(patas)}
    </body>{extra}
  </worldbody>
  <actuator>{act}
  </actuator>
  <sensor>
    <accelerometer name="acel" site="imu"/>
    <gyro name="giro" site="imu"/>
  </sensor>
</mujoco>"""


def construir(**kw):
    """Crea el modelo y coloca el centro de masa del cuerpo para que el del perro completo
    (de pie) quede donde lo midió la calibración."""
    cm_cuerpo = np.array([0.0, 0.0, 0.030])
    for _ in range(3):
        m = mujoco.MjModel.from_xml_string(mjcf(cm_cuerpo, **kw))
        d = mujoco.MjData(m)
        mujoco.mj_forward(m, d)
        cuerpo = m.body("cuerpo").id
        total = d.subtree_com[cuerpo] - d.xpos[cuerpo]          # CM del perro respecto al cuerpo
        cm_cuerpo = cm_cuerpo + (np.array(CM) - total) * MASA_TOTAL / MASA_CUERPO
    return m


if __name__ == "__main__":
    m = construir()
    d = mujoco.MjData(m)
    mujoco.mj_forward(m, d)
    print("masa total", round(sum(m.body_mass), 3), "kg")
    print("CM de pie (mm)", np.round((d.subtree_com[1] - d.xpos[1]) * 1000, 1))
    for n in ("di", "ti"):
        print("pie", n, "respecto al hombro (mm)",
              np.round((d.geom(f"pie_{n}").xpos - d.body(f"muslo_{n}").xpos) * 1000, 1))
    open(__file__.replace("mechdog.py", "mechdog.xml"), "w").write(mjcf())
