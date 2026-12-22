"""¿El controlador regresa a su dirección si algo lo desvía? Arranca en plano girado ±20°/±40°/±60° y camina 12 s.

Uso:  python evaluar_rumbo.py modelos/v5/politica.npz modelos/v6/politica.npz ...
"""
import sys
import numpy as np
import mujoco

import control as C
import mechdog
from politica import Politica

for ruta in sys.argv[1:]:
    pol = Politica(ruta)
    fila = []
    for grados in (20, 40, 60):
        finales = []
        for signo in (-1, 1):
            for s in range(3):
                rng = np.random.default_rng(s)
                m = mechdog.construir(); m.opt.timestep = C.DT_SIM
                d = mujoco.MjData(m); p = C.Perro(m, d)
                p.colocar(giro=signo * np.radians(grados)); p.sesgo = rng.uniform(-0.003, 0.003)
                mujoco.mj_forward(m, d)
                for k in range(int(12 / C.DT)):
                    p.ordenar(pol(p.obs(0.12, rng)[None])[0], 0.12); C.paso([p], m, d)
                finales.append(abs(np.degrees(p.rumbo_real())))
        fila.append(f"desde {grados}°: queda en {np.mean(finales):4.1f}° (peor {np.max(finales):4.1f}°)")
    print(f"{ruta:28s} " + "   ".join(fila), flush=True)
