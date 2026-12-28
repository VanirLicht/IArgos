# Animaciones propias (hechas en el editor de IArgos) que la app puede pedir por Bluetooth.
#
# Archivo en el perro: /mis_animaciones.json  =  lo que da "Exportar" del editor
#   {"saludo": [{"Servos": [8 posiciones µs, 0, 0], "Duration": ms}, ...], "otra": [...]}
# Se numeran en orden alfabético desde 1:  CMD|2|3|n|$  reproduce la n-ésima,  CMD|8|n|$  pregunta su nombre.
# Mismos topes de seguridad que el editor: empieza y termina en la pose de pie, servos entre 500 y 2500 µs,
# y ningún servo se mueve más rápido de 8 µs por ms (2 µs por ms al ir y volver de la pose de pie).

import time, json, os, gc

ARCHIVO = "/mis_animaciones.json"
P0 = [2127, 1619, 2196, 1602, 873, 1381, 804, 1398]   # pose de pie de fábrica
VEL_SEGURA = 2
VEL_TOPE = 8


def lista():
    try:
        with open(ARCHIVO) as f:
            d = json.load(f)
        return [(k, d[k]) for k in sorted(d)]
    except Exception:
        return []


_nombres = []
_version = None      # tamaño y fecha del archivo del que salieron los nombres


def nombre(n):
    """La app pregunta 12 nombres seguidos: se lee el archivo una sola vez (la RAM del perro es poca)."""
    global _nombres, _version
    try:
        st = os.stat(ARCHIVO)
        v = (st[6], st[8])
    except OSError:
        return ""
    if v != _version:
        _nombres = [k for k, _ in lista()]
        _version = v if _nombres else None
        gc.collect()
    return _nombres[n - 1] if 1 <= n <= len(_nombres) else ""


def _ir(perro, p, t, v):
    p = [max(500, min(2500, int(x))) for x in p[:8]]
    try:
        c = perro.read_all_servo()
        m = max(abs(p[i] - c[i]) for i in range(8))
    except Exception:
        m = 2000
    t = max(int(t), int(m / v))
    for i in range(8):
        perro.set_servo(i + 1, p[i], t)
    return t


def reproducir(perro, n, seguir=lambda: True):
    """Reproduce la animación n (1, 2, ...). seguir() en False la corta (p. ej. si se perdió el Bluetooth)."""
    l = lista()
    if not 1 <= n <= len(l):
        print("trucos: no hay animacion", n)
        return False
    cuadros = l[n - 1][1]
    l = None                 # suelta las demás animaciones
    gc.collect()
    perro.move(0, 0)
    time.sleep_ms(_ir(perro, P0, 0, VEL_SEGURA) + 100)
    for cuadro in cuadros:
        if not seguir():
            break
        time.sleep_ms(_ir(perro, cuadro["Servos"], cuadro["Duration"], VEL_TOPE))
    time.sleep_ms(_ir(perro, P0, 0, VEL_SEGURA) + 100)
    return True
