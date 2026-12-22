"""Detector de choques del MechDog usando SOLO su sensor de movimiento (QMI8658: acelerómetro + giroscopio).

1) datos:    el perro camina con el controlador entrenado (modelos/politica.npz) hacia obstáculos puestos al azar
             (pared, caja baja de 4 cm, escalón de 1.6 cm, poste delgado; derechos o en ángulo) y también sin
             obstáculos. Cada 20 ms se guarda lo que mide el sensor (con ruido y sesgo) y la etiqueta:
             BLOQUEADO = tocó el obstáculo en los últimos 0.2 s y avanza a menos de la mitad de lo pedido.
2) entrenar: red chica (rasgos de una ventana de 0.5 s → 32 → 16 → 1) que dice "estoy atorado".
             Se elige el umbral que casi no da falsas alarmas caminando normal y se mide cuánto tarda en avisar.
             Exporta modelos/detector_choques.npz (solo numpy, pensado para correr luego en el perro).

Uso (WSL):  python choques.py datos [episodios]   → modelos/choques_datos.npz
            python choques.py entrenar            → modelos/detector_choques.npz
"""
import os, sys, time
import numpy as np
import mujoco

import mechdog
import control as C
from politica import Politica

AQUI = os.path.dirname(os.path.abspath(__file__))
VENTANA = 25                 # 0.5 s de sensor
PASOS = 600                  # 12 s por episodio
LEJOS = 50.0

OBSTACULOS = {               # nombre: (tipo, tamaño, altura del centro)
    "muro":    ("box", "0.015 0.25 0.08", 0.08),
    "caja":    ("box", "0.05 0.12 0.02", 0.02),       # 4 cm: el ultrasónico no la ve
    "escalon": ("box", "0.08 0.20 0.008", 0.008),     # 1.6 cm: a veces lo libra
    "poste":   ("cylinder", "0.015 0.08", 0.08),
}


def escena():
    extra = "".join(
        f'\n    <body name="obst_{n}" mocap="true" pos="{LEJOS} {LEJOS + i} {z}">'
        f'<geom name="obst_{n}" type="{t}" size="{s}" contype="1" conaffinity="1" rgba="0.6 0.3 0.3 1"/></body>'
        for i, (n, (t, s, z)) in enumerate(OBSTACULOS.items()))
    return mechdog.construir(extra=extra)


def episodio(args):
    semilla, ruta_pol = args
    rng = np.random.default_rng(semilla)
    pol = Politica(ruta_pol)
    m = escena(); m.opt.timestep = C.DT_SIM
    d = mujoco.MjData(m)
    p = C.Perro(m, d)
    # Obstáculos en cuerpos mocap: se mueven con d.mocap_pos (mover geom_pos de geometrías fijas no actualiza
    # los volúmenes del detector de colisiones de MuJoCo y el perro los atravesaba).
    obst = {n: m.geom("obst_" + n).id for n in OBSTACULOS}
    moc = {n: m.body_mocapid[m.body("obst_" + n).id] for n in OBSTACULOS}
    ids_obst = np.array(list(obst.values()))
    del_perro = np.array([g for g in range(m.ngeom) if m.body_rootid[m.geom_bodyid[g]] == p.cuerpo])
    # variaciones del perro (como en el entrenamiento)
    m.geom_friction[:, 0] = rng.uniform(0.3, 1.0)
    m.body_mass[1] *= rng.uniform(0.8, 1.25)
    k = rng.uniform(0.7, 1.3)
    m.actuator_gainprm[:, 0] *= k; m.actuator_biasprm[:, 1] *= k
    mujoco.mj_resetData(m, d)
    p.colocar(ang=C.PIE + rng.uniform(-0.03, 0.03, 8))
    p.tau = rng.uniform(0.025, 0.07)
    p.sesgo = rng.uniform(-0.01, 0.01)
    cmd = rng.uniform(0.05, C.VEL_MAX)
    tipo = "ninguno"
    if rng.random() < 0.7:
        tipo = rng.choice(list(OBSTACULOS))
        j = moc[tipo]
        a = rng.uniform(-0.7, 0.7) if tipo != "poste" else 0.0
        d.mocap_pos[j, :2] = [rng.uniform(0.25, 0.8), rng.uniform(-0.06, 0.06)]
        d.mocap_quat[j] = [np.cos(a / 2), 0, 0, np.sin(a / 2)]
    mujoco.mj_forward(m, d)
    sensor, contacto, vel = [], [], []
    for _ in range(PASOS):
        o = p.obs(cmd, rng)
        sensor.append(np.concatenate([o[0:6], o[15:17]]))          # acel 3, giro 3 (×0.25), fase sin/cos
        p.ordenar(pol(o[None])[0], cmd)
        C.paso([p], m, d)
        toca = False
        if d.ncon:
            g1, g2 = d.contact.geom1[:d.ncon], d.contact.geom2[:d.ncon]
            toca = bool(np.any(np.isin(g1, ids_obst) & np.isin(g2, del_perro)) or
                        np.any(np.isin(g2, ids_obst) & np.isin(g1, del_perro)))
        contacto.append(toca)
        vel.append(p.estado()[1][0])
        if p.estado()[0][2, 2] < 0.5:
            break
    contacto, vel = np.array(contacto), np.array(vel)
    n = len(vel)
    toco_reciente = np.array([contacto[max(0, t - 9):t + 1].any() for t in range(n)])
    vel_media = np.array([vel[max(0, t - 14):t + 1].mean() for t in range(n)])
    bloqueado = toco_reciente & (vel_media < 0.5 * cmd)
    return dict(sensor=np.array(sensor, np.float32), bloqueado=bloqueado, cmd=cmd, tipo=tipo,
                cayo=n < PASOS)


def rasgos(sensor, cmd):
    """Rasgos de cada ventana de 0.5 s: por canal media, desviación, mín, máx, cambio medio y
    componente al ritmo del paso (con sin y cos de la fase). Devuelve (n_ventanas, N_RASGOS)."""
    s = sensor[:, :6]
    sn, cs = sensor[:, 6:7], sensor[:, 7:8]
    n = len(s) - VENTANA + 1
    if n <= 0:
        return np.zeros((0, N_RASGOS), np.float32)
    idx = np.arange(VENTANA)[None, :] + np.arange(n)[:, None]
    w = s[idx]                                                   # (n, V, 6)
    f = [w.mean(1), w.std(1), w.min(1), w.max(1), np.abs(np.diff(w, axis=1)).mean(1),
         (w * sn[idx]).mean(1), (w * cs[idx]).mean(1), np.full((n, 1), cmd / C.VEL_MAX)]
    return np.concatenate(f, 1).astype(np.float32)


N_RASGOS = 7 * 6 + 1


def datos(n_ep):
    from multiprocessing import Pool
    ruta = os.path.join(AQUI, "modelos", "politica.npz")
    t0 = time.time()
    with Pool(16) as pool:
        eps = pool.map(episodio, [(s, ruta) for s in range(n_ep)], chunksize=4)
    X, Y, E = [], [], []
    for i, e in enumerate(eps):
        f = rasgos(e["sensor"], e["cmd"])
        X.append(f); Y.append(e["bloqueado"][VENTANA - 1:]); E.append(np.full(len(f), i))
    tipos = np.array([e["tipo"] for e in eps]); cayo = np.array([e["cayo"] for e in eps])
    np.savez_compressed(os.path.join(AQUI, "modelos", "choques_datos.npz"), X=np.concatenate(X),
                        Y=np.concatenate(Y), E=np.concatenate(E), tipos=tipos, cayo=cayo)
    print(f"{n_ep} episodios en {time.time() - t0:.0f} s; {np.concatenate(Y).mean() * 100:.1f}% del tiempo bloqueado")
    for t in list(OBSTACULOS) + ["ninguno"]:
        sel = tipos == t
        bl = [eps[i]["bloqueado"].any() for i in np.where(sel)[0]]
        print(f"  {t:8s}: {sel.sum():4d} episodios, se atoró en {np.mean(bl) * 100:3.0f}%, se cayó en {cayo[sel].mean() * 100:3.0f}%")


def entrenar():
    import torch
    torch.manual_seed(0)
    z = np.load(os.path.join(AQUI, "modelos", "choques_datos.npz"))
    X, Y, E, tipos = z["X"], z["Y"].astype(np.float32), z["E"], z["tipos"]
    val = (E % 5) == 0                                           # 20% de los episodios para medir
    media, desv = X[~val].mean(0), X[~val].std(0) + 1e-6
    Xn = (X - media) / desv
    red = torch.nn.Sequential(torch.nn.Linear(N_RASGOS, 32), torch.nn.Tanh(),
                              torch.nn.Linear(32, 16), torch.nn.Tanh(), torch.nn.Linear(16, 1))
    opt = torch.optim.Adam(red.parameters(), 1e-3)
    xt, yt = torch.tensor(Xn[~val]), torch.tensor(Y[~val])
    pos = float((1 - yt.mean()) / yt.mean())
    perdida = torch.nn.BCEWithLogitsLoss(pos_weight=torch.tensor(min(pos, 10.0)))
    for ep in range(30):
        orden = torch.randperm(len(xt))
        for i in range(0, len(xt), 2048):
            b = orden[i:i + 2048]
            opt.zero_grad(); l = perdida(red(xt[b])[:, 0], yt[b]); l.backward(); opt.step()
    with torch.no_grad():
        prob = torch.sigmoid(red(torch.tensor(Xn[val]))[:, 0]).numpy()
    Yv, Ev = Y[val], E[val]

    def alarmas(pr, umbral, seguidos=3):
        """Alarma = probabilidad sobre el umbral 3 decisiones seguidas (60 ms)."""
        a = (pr > umbral).astype(int)
        c = np.convolve(a, np.ones(seguidos, int), "valid") >= seguidos
        return np.concatenate([np.zeros(seguidos - 1, bool), c])

    print(f"{'umbral':>6s} {'falsas/min':>11s} {'atoradas detectadas':>20s} {'tarda (mediana)':>16s}")
    mejor = None
    for umbral in (0.5, 0.7, 0.8, 0.9, 0.95, 0.98):
        falsas, minutos, detect, total, tardanzas = 0, 0.0, 0, 0, []
        for e in np.unique(Ev):
            s = Ev == e
            al, y = alarmas(prob[s], umbral), Yv[s] > 0.5
            libre = ~np.convolve(y, np.ones(50), "same").astype(bool)       # lejos (±0.5 s) de un atoramiento
            falsas += np.sum(np.diff(np.concatenate([[0], (al & libre).astype(int)])) == 1)
            minutos += len(y) * C.DT / 60
            if y.any():
                total += 1
                t0 = np.argmax(y)
                hits = np.where(al[t0:])[0]
                if len(hits):
                    detect += 1; tardanzas.append(hits[0] * C.DT)
        print(f"{umbral:6.2f} {falsas / minutos:11.2f} {detect:9d}/{total:<4d} ({detect / max(total, 1) * 100:3.0f}%)"
              f" {np.median(tardanzas) if tardanzas else float('nan'):13.2f} s")
        if mejor is None or (falsas / minutos <= 0.2 and (mejor[1] > 0.2 or detect > mejor[2])):
            mejor = (umbral, falsas / minutos, detect)
    capas = [c for c in red if isinstance(c, torch.nn.Linear)]
    out = {"media": media, "desv": desv, "umbral": mejor[0], "ventana": VENTANA}
    for i, c in enumerate(capas):
        out[f"W{i}"] = c.weight.detach().numpy(); out[f"b{i}"] = c.bias.detach().numpy()
    np.savez(os.path.join(AQUI, "modelos", "detector_choques.npz"), **out)
    print(f"exportado modelos/detector_choques.npz con umbral {mejor[0]}")
    # Por tipo de obstáculo, con el umbral elegido
    for t in list(OBSTACULOS):
        det, tot = 0, 0
        for e in np.unique(Ev):
            s = Ev == e
            if tipos[e] != t or not (Yv[s] > 0.5).any():
                continue
            tot += 1
            y = Yv[s] > 0.5
            det += alarmas(prob[s], mejor[0])[np.argmax(y):].any()
        print(f"  {t:8s}: detectó {det}/{tot}")


if __name__ == "__main__":
    if sys.argv[1] == "datos":
        datos(int(sys.argv[2]) if len(sys.argv) > 2 else 2000)
    else:
        entrenar()
