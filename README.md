<p align="center"><img src="marca/png/Logo_IArgos_horizontal_fondo_claro.png" alt="IArgos" width="460"></p>

# IArgos · MechDog IA

Un **Hiwonder MechDog** (ESP32, 8 servos, ultrasónico con luz) con cerebro extra:
app propia con tutor, **protección contra choques dentro del perro**, modo paseo, avisos de batería,
visión y voz con un celular montado, editor de animaciones 3D y una caminata entrenada con IA en simulación.

**Página con descargas y guía:** https://vanirlicht.github.io/IArgos/

| | |
|---|---|
| 📱 App Android | [Descargar APK](https://github.com/VanirLicht/IArgos/releases/latest/download/IArgos.apk) · código en `MechDogVision/` |
| 📖 Guía de uso y comandos | [guia.html](https://vanirlicht.github.io/IArgos/guia.html) · [Comandos de voz (PDF)](docs/MechDog_Comandos_de_Voz.pdf) |
| 🎬 Editor de animaciones | [En línea](https://vanirlicht.github.io/IArgos/animaciones/editor/) · [Descargar](https://github.com/VanirLicht/IArgos/releases/latest/download/Editor_animaciones_IArgos.zip) · `animaciones/` |
| 🛡 Firmware con protección | [Descargar](https://github.com/VanirLicht/IArgos/releases/latest/download/Firmware_proteccion_IArgos.zip) · `mechdog_firmware/` |
| 📝 Qué cambiamos | [cambios.html](https://vanirlicht.github.io/IArgos/cambios.html) |

## Carpetas

| Carpeta | Qué hay |
|---|---|
| `MechDogVision/` | App Android (Kotlin): control BLE, tutor, info/QR, batería, visión (YOLO en C), voz (Vosk), cara, fiesta, piloto autónomo |
| `mechdog_firmware/` | `proteccion.py` (protección + modo paseo, corre en el ESP32) y `main_con_proteccion.py` (el `main.py` de fábrica + el enganche) |
| `herramientas/` | `mechdog_repl.py` (respaldar / ejecutar / subir archivos al perro por USB), grabación y análisis de choques reales |
| `choques_reales/` | Grabaciones reales del sensor: paredes, cajas, caminata libre (con las que se ajustó la protección) |
| `animaciones/` | Editor 3D de animaciones (`editor/`), servidor/puente USB, emotes de fábrica |
| `simulacion/` | MuJoCo + PPO: modelo del perro, entrenamiento en terreno irregular, evaluación, video. Ver `simulacion/LEEME.md` |
| `cerebro_pc/` | Servidor opcional en la PC para que el perro platique con un modelo de lenguaje más grande |
| `marca/` | Logo de IArgos (`logo.py` genera SVG/PNG) y recursos de la app |

## Compilar la app
Los archivos pesados no están en el repositorio: modelos YOLO/MiDaS (`assets/*.tflite`), el modelo de voz Vosk
(`assets/model-es`), las frases grabadas (`assets/voz`) y las librerías nativas (`jniLibs`). Vienen dentro del APK de
[Releases](https://github.com/VanirLicht/IArgos/releases); para compilar desde el código hay que ponerlos en esas carpetas.

## Créditos
Robot: Hiwonder MechDog (marca de su fabricante; material oficial en su
[Drive](https://drive.google.com/drive/folders/1D3TaawatM_Pa0oNzyovWZ8xU-pVuYgdy)).
`main_con_proteccion.py` parte del `main.py` de fábrica de Hiwonder. App, protección, simulación y editor: VanirLicht.
IArgos es el nombre que le pusieron los amigos.
