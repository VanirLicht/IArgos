"""Logo de IArgos (el MechDog del proyecto MechDog IA).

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
    return f'''<defs>
  <linearGradient id="{p}amar" x1="0" y1="0" x2="0" y2="1">
    <stop offset="0" stop-color="#FFD54A"/><stop offset="0.45" stop-color="{AMARILLO}"/><stop offset="1" stop-color="{AMARILLO_OSC}"/></linearGradient>
  <linearGradient id="{p}visor" x1="0" y1="0" x2="0" y2="1">
    <stop offset="0" stop-color="#34383F"/><stop offset="1" stop-color="{NEGRO}"/></linearGradient>
  <linearGradient id="{p}acero" x1="0" y1="0" x2="1" y2="1">
    <stop offset="0" stop-color="#F1F3F5"/><stop offset="0.5" stop-color="{ACERO}"/><stop offset="1" stop-color="#6E747C"/></linearGradient>
  <radialGradient id="{p}ojo" cx="0.5" cy="0.5" r="0.5">
    <stop offset="0" stop-color="#9CC2FF"/><stop offset="0.35" stop-color="{AZUL}"/><stop offset="1" stop-color="#0B1E44"/></radialGradient>
  <filter id="{p}brillo" x="-50%" y="-50%" width="200%" height="200%">
    <feGaussianBlur stdDeviation="2.2" result="b"/><feMerge><feMergeNode in="b"/><feMergeNode in="SourceGraphic"/></feMerge></filter>
</defs>'''


def emblema(p="e", mono=None):
    """Cabeza de 200×200. mono = un solo color (versiones a una tinta)."""
    if mono:
        f = lambda *_: mono
        hueco = "none"
        return f'''
  <path d="M58 70 L44 20 Q43 14 49 16 L92 52 Z" fill="{mono}"/>
  <path d="M142 70 L156 20 Q157 14 151 16 L108 52 Z" fill="{mono}"/>
  <path d="M86 36 A18 18 0 0 1 114 36" fill="none" stroke="{mono}" stroke-width="5" stroke-linecap="round"/>
  <path d="M76 26 A32 32 0 0 1 124 26" fill="none" stroke="{mono}" stroke-width="5" stroke-linecap="round"/>
  <rect x="34" y="50" width="132" height="124" rx="30" fill="{mono}"/>
  <rect x="45" y="84" width="110" height="50" rx="25" fill="#000" fill-opacity="0" stroke="none"/>
  <g fill="none" stroke="{'#FFFFFF' if mono != '#FFFFFF' else '#111214'}" stroke-width="7">
    <circle cx="76" cy="109" r="14"/><circle cx="124" cy="109" r="14"/></g>
  <g fill="{'#FFFFFF' if mono != '#FFFFFF' else '#111214'}">
    <rect x="80" y="148" width="8" height="12" rx="3"/><rect x="96" y="148" width="8" height="12" rx="3"/><rect x="112" y="148" width="8" height="12" rx="3"/></g>'''
    return f'''{defs(p)}
  <!-- orejas -->
  <path d="M58 70 L44 20 Q43 14 49 16 L92 52 Z" fill="url(#{p}amar)" stroke="{NEGRO}" stroke-width="3" stroke-linejoin="round"/>
  <path d="M142 70 L156 20 Q157 14 151 16 L108 52 Z" fill="url(#{p}amar)" stroke="{NEGRO}" stroke-width="3" stroke-linejoin="round"/>
  <path d="M60 60 L52 32 L80 54 Z" fill="{GRAFITO}"/>
  <path d="M140 60 L148 32 L120 54 Z" fill="{GRAFITO}"/>
  <!-- radar -->
  <g fill="none" stroke="{AZUL}" stroke-linecap="round" filter="url(#{p}brillo)">
    <path d="M86 38 A18 18 0 0 1 114 38" stroke-width="5"/>
    <path d="M76 28 A32 32 0 0 1 124 28" stroke-width="4" stroke-opacity="0.75"/></g>
  <!-- cabeza -->
  <rect x="34" y="50" width="132" height="124" rx="30" fill="url(#{p}amar)" stroke="{NEGRO}" stroke-width="3"/>
  <path d="M50 60 Q100 52 150 60" fill="none" stroke="#FFF2B0" stroke-width="3" stroke-linecap="round" stroke-opacity="0.8"/>
  <!-- visor con el ultrasónico -->
  <rect x="45" y="84" width="110" height="50" rx="25" fill="url(#{p}visor)" stroke="{NEGRO}" stroke-width="2"/>
  <g>
    <circle cx="76" cy="109" r="17" fill="url(#{p}acero)"/>
    <circle cx="124" cy="109" r="17" fill="url(#{p}acero)"/>
    <circle cx="76" cy="109" r="11.5" fill="url(#{p}ojo)" filter="url(#{p}brillo)"/>
    <circle cx="124" cy="109" r="11.5" fill="url(#{p}ojo)" filter="url(#{p}brillo)"/>
    <circle cx="72" cy="105" r="3.2" fill="#FFFFFF" fill-opacity="0.85"/>
    <circle cx="120" cy="105" r="3.2" fill="#FFFFFF" fill-opacity="0.85"/></g>
  <!-- placa de acero con ventilas (como las del cuerpo) -->
  <rect x="70" y="144" width="60" height="20" rx="8" fill="url(#{p}acero)" stroke="{NEGRO}" stroke-width="2"/>
  <g fill="{GRAFITO}"><rect x="80" y="149" width="8" height="10" rx="2.5"/><rect x="96" y="149" width="8" height="10" rx="2.5"/><rect x="112" y="149" width="8" height="10" rx="2.5"/></g>
  <!-- tornillos -->
  <g fill="url(#{p}acero)" stroke="{NEGRO}" stroke-width="1.2">
    <circle cx="48" cy="152" r="4"/><circle cx="152" cy="152" r="4"/></g>'''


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
    s, _ = texto("MECHDOG IA", 232, 182, 20, lambda i: sub_color)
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
  <g transform="translate(26 22) scale(0.94)">{emblema("i")}</g>''', 240, 240)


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
