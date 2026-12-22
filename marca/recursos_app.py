"""Genera los recursos gráficos de la app MechDogVision (IArgos) a partir de los PNG de logo.py, y el QR.

Uso: python logo.py && python recursos_app.py
"""
import os
import qrcode
from PIL import Image

AQUI = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(os.path.dirname(AQUI), "MechDogVision", "app", "src", "main", "res")
PAGINA = "https://vanirlicht.github.io/IArgos/"


def qr(url, salida, lado=720):
    q = qrcode.QRCode(error_correction=qrcode.constants.ERROR_CORRECT_H, box_size=20, border=2)
    q.add_data(url); q.make(fit=True)
    img = q.make_image(fill_color="#111214", back_color="white").convert("RGBA").resize((lado, lado), Image.NEAREST)
    em = Image.open(os.path.join(AQUI, "png", "Icono_app_IArgos.png")).convert("RGBA")
    t = lado // 4
    em = em.resize((t, t), Image.LANCZOS)
    fondo = Image.new("RGBA", (t + 16, t + 16), "white")
    img.paste(fondo, ((lado - t - 16) // 2, (lado - t - 16) // 2))
    img.paste(em, ((lado - t) // 2, (lado - t) // 2), em)
    img.save(salida)


if __name__ == "__main__":
    icono = Image.open(os.path.join(AQUI, "png", "Icono_app_IArgos.png")).convert("RGBA")
    for carpeta, lado in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
        d = os.path.join(RES, f"mipmap-{carpeta}"); os.makedirs(d, exist_ok=True)
        icono.resize((lado, lado), Image.LANCZOS).save(os.path.join(d, "ic_launcher.png"))
    d = os.path.join(RES, "drawable-nodpi"); os.makedirs(d, exist_ok=True)
    for origen, destino, ancho in (("Logo_IArgos_horizontal_fondo_oscuro", "logo_iargos", 900),
                                   ("Logo_IArgos_vertical_fondo_oscuro", "logo_iargos_vertical", 600),
                                   ("Emblema_IArgos_color", "emblema_iargos", 400)):
        im = Image.open(os.path.join(AQUI, "png", origen + ".png")).convert("RGBA")
        im = im.crop(im.getbbox())
        im.resize((ancho, round(im.height * ancho / im.width)), Image.LANCZOS).save(os.path.join(d, destino + ".png"))
    qr(PAGINA, os.path.join(d, "qr_iargos.png"))
    qr(PAGINA, os.path.join(AQUI, "png", "QR_pagina_IArgos.png"), 1200)
    print("listo:", RES)
