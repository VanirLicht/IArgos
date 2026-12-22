"""Logo de IArgos (v2, futurista: casco facetado, visor en chevrón, anillo hexagonal de mira) (el MechDog del proyecto MechDog IA).

Emblema: cabeza de perro robot de frente, con los colores del MechDog real (amarillo del cuerpo, grafito y acero
de las piezas, azul de los LED del ultrasónico). Los "ojos" son el ultrasónico, el sensor que lo hace ver; las
ondas de arriba son su radar (Argos, el que todo lo ve). El nombre va convertido a trazos (Bahnschrift Bold),
así se ve igual en cualquier computadora.

Uso: python logo.py      → genera SVG y PNG en esta carpeta (los PNG con Edge sin ventana)
"""
import os, subprocess, tempfile
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

AQUI = os.path.dirname(os.path.abspath(__file__))
AMARILLO, AMARILLO_OSC, GRAFITO, NEGRO, ACERO, AZUL = "#F2B705", "#D49B00", "#24272C", "#111214", "#B9BEC4", "#2F7BFF"
EDGE = r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"


def defs(p):
    return f"""<defs>
  <linearGradient id="{p}amar" x1="0" y1="0" x2="0" y2="1">
    <stop offset="0" stop-color="#FFD54A"/><stop offset="0.5" stop-color="{AMARILLO}"/><stop offset="1" stop-color="{AMARILLO_OSC}"/></linearGradient>
  <linearGradient id="{p}sombra" x1="0" y1="0" x2="0" y2="1">
    <stop offset="0" stop-color="#C98F00"/><stop offset="1" stop-color="#8A6200"/></linearGradient>
  <linearGradient id="{p}acero" x1="0" y1="0" x2="1" y2="1">
    <stop offset="0" stop-color="#F1F3F5"/><stop offset="0.5" stop-color="{ACERO}"/><stop offset="1" stop-color="#6E747C"/></linearGradient>
  <filter id="{p}brillo" x="-50%" y="-50%" width="200%" height="200%">
    <feGaussianBlur stdDeviation="2.4" result="b"/><feMerge><feMergeNode in="b"/><feMergeNode in="b"/><feMergeNode in="SourceGraphic"/></feMerge></filter>
</defs>"""


# Geometría (200×200): casco de mecha facetado, orejas en cuchilla, un visor en chevrón con un solo ojo
# (Argos, el que todo lo ve) y un anillo hexagonal cortado como mira de HUD.
OREJA_I = "52,92 38,22 88,66"
OREJA_D = "148,92 162,22 112,66"
CABEZA = "62,60 138,60 162,98 148,148 120,174 80,174 52,148 38,98"
FRENTE = "62,60 138,60 122,88 78,88"            # placa superior más clara
MEJILLA_I = "38,98 52,148 80,174 86,138 56,118"
MEJILLA_D = "162,98 148,148 120,174 114,138 144,118"
HOCICO = "86,140 114,140 120,174 80,174"
VISOR = "48,100 100,116 152,100 146,122 100,138 54,122"


def _hex(cx, cy, r):
    import math
    return [(cx + r * math.cos(math.radians(a)), cy + r * math.sin(math.radians(a))) for a in range(-90, 270, 60)]


def anillo(color, ancho=3, opacidad=1):
    """Hexágono con huecos en los vértices de los lados (marcas de mira)."""
    pts = _hex(100, 104, 94)
    segs = []
    for i in range(6):
        (x1, y1), (x2, y2) = pts[i], pts[(i + 1) % 6]
        a, b = 0.16, 0.84
        segs.append(f'<line x1="{x1+(x2-x1)*a:.1f}" y1="{y1+(y2-y1)*a:.1f}" x2="{x1+(x2-x1)*b:.1f}" y2="{y1+(y2-y1)*b:.1f}"/>')
    vert = "".join(f'<rect x="{x-3:.1f}" y="{y-3:.1f}" width="6" height="6" transform="rotate(45 {x:.1f} {y:.1f})"/>' for x, y in pts)
    return (f'<g stroke="{color}" stroke-width="{ancho}" stroke-linecap="square" stroke-opacity="{opacidad}">{"".join(segs)}</g>'
            f'<g fill="{color}" fill-opacity="{opacidad}">{vert}</g>')


def emblema(p="e", mono=None):
    """Emblema de 200×200. mono = un solo color (versiones a una tinta)."""
    if mono:
        hueco = "#FFFFFF" if mono != "#FFFFFF" else NEGRO
        return f"""
  {anillo(mono, 3, 0.9)}
  <polygon points="{OREJA_I}" fill="{mono}"/><polygon points="{OREJA_D}" fill="{mono}"/>
  <polygon points="{CABEZA}" fill="{mono}"/>
  <polygon points="{VISOR}" fill="{hueco}"/>
  <polygon points="100,116 108,126 100,132 92,126" fill="{mono}"/>
  <polygon points="94,72 100,64 106,72 100,80" fill="{hueco}"/>"""
    return f"""{defs(p)}
  {anillo(ACERO, 3, 0.85)}
  <!-- orejas en cuchilla -->
  <polygon points="{OREJA_I}" fill="url(#{p}amar)" stroke="{NEGRO}" stroke-width="3" stroke-linejoin="round"/>
  <polygon points="{OREJA_D}" fill="url(#{p}amar)" stroke="{NEGRO}" stroke-width="3" stroke-linejoin="round"/>
  <polygon points="54,80 46,40 74,64" fill="{GRAFITO}"/><polygon points="146,80 154,40 126,64" fill="{GRAFITO}"/>
  <!-- casco facetado -->
  <polygon points="{CABEZA}" fill="url(#{p}amar)" stroke="{NEGRO}" stroke-width="3" stroke-linejoin="round"/>
  <polygon points="{FRENTE}" fill="#FFE07A" fill-opacity="0.55"/>
  <polygon points="{MEJILLA_I}" fill="url(#{p}sombra)" fill-opacity="0.55"/>
  <polygon points="{MEJILLA_D}" fill="url(#{p}sombra)" fill-opacity="0.35"/>
  <polygon points="{HOCICO}" fill="{GRAFITO}" stroke="{NEGRO}" stroke-width="2" stroke-linejoin="round"/>
  <g fill="{AMARILLO}"><rect x="92" y="150" width="16" height="3"/><rect x="94" y="158" width="12" height="3"/></g>
  <!-- marca de la frente -->
  <polygon points="94,72 100,64 106,72 100,80" fill="{GRAFITO}"/>
  <!-- visor en chevrón con el ojo -->
  <polygon points="{VISOR}" fill="{NEGRO}" stroke="{NEGRO}" stroke-width="2" stroke-linejoin="round"/>
  <g filter="url(#{p}brillo)">
    <polyline points="60,110 100,124 140,110" fill="none" stroke="{AZUL}" stroke-width="3.5" stroke-linecap="square" stroke-opacity="0.9"/>
    <polygon points="100,114 110,125 100,133 90,125" fill="#9CC2FF"/>
  </g>
  <polygon points="100,119 105,125 100,129 95,125" fill="#FFFFFF"/>"""


# ── nombre convertido a trazos
_fuente = None


def texto(cadena, x, y_base, alto, color_por_letra):
    """Devuelve (svg, ancho). alto = altura de las mayúsculas en unidades del SVG."""
    global _fuente
    if _fuente is None:
        f = TTFont(r"C:\Windows\Fonts\bahnschrift.ttf")
        _fuente = instancer.instantiateVariableFont(f, {"wght": 700, "wdth": 100})
    f = _fuente
    gs = f.getGlyphSet(); cmap = f.getBestCmap()
    cap = f["OS/2"].sCapHeight or 700
    esc = alto / cap
    partes = []; cx = 0.0
    for i, ch in enumerate(cadena):
        g = cmap[ord(ch)]
        pen = SVGPathPen(gs)
        gs[g].draw(TransformPen(pen, (esc, 0, 0, -esc, x + cx, y_base)))
        partes.append(f'<path d="{pen.getCommands()}" fill="{color_por_letra(i)}"/>')
        cx += gs[g].width * esc + alto * 0.02
    return "".join(partes), cx


def svg(cuerpo, w, h, fondo=None):
    f = f'<rect width="{w}" height="{h}" fill="{fondo}"/>' if fondo else ""
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}">{f}{cuerpo}</svg>'


def horizontal(claro=False, mono=None):
    letras = lambda i: mono or (AMARILLO if i < 2 else (GRAFITO if claro else "#E8EBEE"))
    t, ancho = texto("IArgos", 228, 116, 74, letras)
    sub_color = mono or ("#5B6169" if claro else ACERO)
    s, _ = texto("// MECHDOG IA", 232, 182, 20, lambda i: sub_color)
    em = emblema("h", mono)
    w = int(228 + ancho + 30)
    return svg(f'<g transform="translate(14 0)">{em}</g>{t}{s}', w, 200)


def vertical(claro=False, mono=None):
    letras = lambda i: mono or (AMARILLO if i < 2 else (GRAFITO if claro else "#E8EBEE"))
    t, ancho = texto("IArgos", 0, 0, 52, letras)
    s, ancho_s = texto("MECHDOG IA", 0, 0, 15, lambda i: mono or ("#5B6169" if claro else ACERO))
    W = 260
    t, _ = texto("IArgos", (W - ancho) / 2, 262, 52, letras)
    s, _ = texto("MECHDOG IA", (W - ancho_s) / 2, 304, 15, lambda i: mono or ("#5B6169" if claro else ACERO))
    return svg(f'<g transform="translate(30 6)">{emblema("v", mono)}</g>{t}{s}', W, 318)


def icono():
    """Ícono de app: emblema sobre placa grafito con borde de acero."""
    return svg(f'''<defs><linearGradient id="placa" x1="0" y1="0" x2="1" y2="1">
  <stop offset="0" stop-color="#3A3F46"/><stop offset="1" stop-color="{NEGRO}"/></linearGradient>
  <linearGradient id="borde" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#F1F3F5"/><stop offset="1" stop-color="#5E646C"/></linearGradient></defs>
  <rect x="4" y="4" width="232" height="232" rx="52" fill="url(#placa)" stroke="url(#borde)" stroke-width="6"/>
  <g stroke="{AMARILLO}" stroke-width="5" fill="none" stroke-linecap="square"><path d="M30 62 V30 H62"/><path d="M210 178 V210 H178"/></g>
  <g transform="translate(22 16) scale(0.98)">{emblema("i")}</g>''', 240, 240)


def png(svg_txt, salida, w, h, escala=1):
    html = f'''<html><head><style>html,body{{margin:0;background:transparent}}svg{{width:{w*escala}px;height:{h*escala}px;display:block}}</style></head>
<body>{svg_txt}</body></html>'''
    with tempfile.NamedTemporaryFile("w", suffix=".html", delete=False, encoding="utf8") as f:
        f.write(html)
    subprocess.run([EDGE, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--default-background-color=00000000",
                    f"--window-size={w*escala},{h*escala}", f"--screenshot={salida}", f.name],
                   check=True, capture_output=True, timeout=60)
    os.remove(f.name)


if __name__ == "__main__":
    os.makedirs(os.path.join(AQUI, "png"), exist_ok=True)
    piezas = {
        "Emblema_IArgos_color": (svg(emblema(), 200, 200), 200, 200),
        "Emblema_IArgos_negro": (svg(emblema(mono=NEGRO), 200, 200), 200, 200),
        "Emblema_IArgos_blanco": (svg(emblema(mono="#FFFFFF"), 200, 200), 200, 200),
        "Logo_IArgos_horizontal_fondo_oscuro": None,
        "Logo_IArgos_horizontal_fondo_claro": None,
        "Logo_IArgos_vertical_fondo_oscuro": None,
        "Logo_IArgos_vertical_fondo_claro": None,
        "Icono_app_IArgos": (icono(), 240, 240),
    }
    for nombre, f in (("Logo_IArgos_horizontal_fondo_oscuro", lambda: horizontal(False)),
                      ("Logo_IArgos_horizontal_fondo_claro", lambda: horizontal(True)),
                      ("Logo_IArgos_vertical_fondo_oscuro", lambda: vertical(False)),
                      ("Logo_IArgos_vertical_fondo_claro", lambda: vertical(True))):
        s = f()
        import re
        w, h = map(int, re.search(r'viewBox="0 0 (\d+) (\d+)"', s).groups())
        piezas[nombre] = (s, w, h)
    for nombre, (s, w, h) in piezas.items():
        open(os.path.join(AQUI, nombre + ".svg"), "w", encoding="utf8").write(s)
        png(s, os.path.join(AQUI, "png", nombre + ".png"), w, h, escala=4)
        print(nombre, f"{w}x{h}")
    # vista previa de todo junto sobre fondo oscuro y claro
    prev = "".join(f'<div style="background:{"#15171a" if "oscuro" in n or "color" in n or "Icono" in n or "blanco" in n else "#f4f5f7"};padding:16px;margin:8px;display:inline-block;border-radius:12px">'
                   f'<img src="png/{n}.png" style="height:{160 if "horizontal" in n else 200}px"></div>' for n in piezas)
    open(os.path.join(AQUI, "vista_previa.html"), "w", encoding="utf8").write(f"<html><body style='background:#888;font-family:sans-serif'>{prev}</body></html>")
