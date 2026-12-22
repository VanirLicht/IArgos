# Animaciones propias (hechas en el editor de IArgos) que la app puede pedir por Bluetooth.
#
# Archivo en el perro: /mis_animaciones.json  =  lo que da "Exportar" del editor
#   {"saludo": [{"Servos": [8 posiciones µs, 0, 0], "Duration": ms}, ...], "otra": [...]}
# Se numeran en orden alfabético desde 1:  CMD|2|3|n|$  reproduce la n-ésima,  CMD|8|n|$  pregunta su nombre.
# Mismos topes de seguridad que el editor: empieza y termina en la pose de pie, servos entre 500 y 2500 µs,
# y ningún servo se mueve más rápido de 8 µs por ms (2 µs por ms al ir y volver de la pose de pie).

import time, json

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


def nombre(n):
    l = lista()
    return l[n - 1][0] if 1 <= n <= len(l) else ""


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
    perro.move(0, 0)
    time.sleep_ms(_ir(perro, P0, 0, VEL_SEGURA) + 100)
    for cuadro in l[n - 1][1]:
        if not seguir():
            break
        time.sleep_ms(_ir(perro, cuadro["Servos"], cuadro["Duration"], VEL_TOPE))
    time.sleep_ms(_ir(perro, P0, 0, VEL_SEGURA) + 100)
    return True
