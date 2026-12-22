# Editor de animaciones IArgos (MechDog)

Editor 3D para crear animaciones (emotes) del Hiwonder MechDog y probarlas en el perro real por USB.

## Usarlo en línea (sin instalar nada)
Abre **https://vanirlicht.github.io/IArgos/animaciones/editor/** en Chrome o Edge en una computadora.
Para conectar el perro usa el cable USB: el navegador lo pide con Web Serial (al conectar, el perro se reinicia una vez).

## Usarlo descargado
1. Instala **Python 3** (y opcionalmente `pip install pyserial`, para que el perro **no** se reinicie al conectar).
2. Descomprime la carpeta.
3. Windows: doble clic en **Abrir_editor_animaciones.bat** · Linux/Mac: `sh abrir_editor.sh`.

## Primera vez: tutorial
Al abrirlo por primera vez el editor te guía para crear una animación básica (el perro saludando con la pata).
Al terminarla queda desbloqueado. También puedes tocar **Omitir tutorial**, y repetirlo con el botón 🎓.

## Qué hace
- Vista 3D del perro con simulación de suelo: avisa si una pose choca, es brusca o el perro se ladea.
- Fotogramas con duración, deshacer/rehacer, espejo izquierda↔derecha.
- Animaciones de fábrica para abrir como copia.
- Conectar por USB, reproducir en el perro y modo en vivo.
- Exportar/importar en el formato del firmware (`{'Servos': [8 pulsos µs, 0, 0], 'Duration': ms}`).

Archivos: `editor/` (página, `editor.js`, `tutorial.js`), `servidor.py` (página + puente USB sin reiniciar al perro),
`acciones_fabrica.json` (emotes de fábrica), `imu/` (mediciones reales para calibrar el modelo).
