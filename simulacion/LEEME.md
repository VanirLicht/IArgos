# Simulación y entrenamiento del MechDog

Modelo físico del MechDog en MuJoCo y controlador entrenado con aprendizaje por refuerzo (PPO).
El controlador camina "a ciegas", como podría hacerlo el perro real: solo ve su acelerómetro y giroscopio,
su rumbo (giroscopio integrado), sus últimas correcciones, la velocidad pedida y la fase del paso.
Sobre una caminata base de trote (patas diagonales en pareja, 2.5 pasos/s) aplica correcciones de hasta ±0.3 rad.

## Cómo ver los resultados

| Qué | Cómo |
|---|---|
| Video del recorrido (antes vs después) | `videos\recorrido_final.mp4` |
| Visor interactivo en el circuito de terreno | doble clic en `Ver_circuito.bat` (Windows) |
| Visor interactivo en plano, muchos perros | `Ver_perros_simulados.bat [n]` (toma el último punto del entrenamiento) |

Teclas del visor: N siguiente perro · S soltar/seguir cámara · C controlador on/off · R reiniciar · Espacio pausa.

## Archivos

| Archivo | Qué hace |
|---|---|
| `mechdog.py` | Modelo MJCF del perro (medidas y calibración del editor de animaciones) |
| `validar.py`, `ajustar.py` | Comparan la simulación con el sensor real (`animaciones\imu\*.txt`) y ajustan servos/fricción |
| `control.py` | Caminata base, servos con retraso, observación del controlador y estimación del rumbo |
| `entrenar_cpu.py` | Entrenamiento en plano (v3, v4) |
| `terreno.py` | Mapa de alturas: plano, rugoso, rampas, ladera, escalones, piedras, mezcla (dificultad 0–1) |
| `entrenar_terreno.py` | Entrenamiento en terreno irregular (v5 en adelante), parte de una versión anterior |
| `_entrenar_terreno.sh` | Lanzador desde Windows: `wsl -d Ubuntu-24.04 -- bash _entrenar_terreno.sh <M pasos> <versión de origen>` |
| `exportar_politica.py` | Pasa el controlador a `modelos\politica.npz` (solo numpy) |
| `evaluar.py` | Plano: velocidad, giro y desvío en 20 s, temblor, velocidad de servos |
| `evaluar_rumbo.py` | ¿Regresa a su dirección si arranca desviado 20/40/60°? |
| `evaluar_terreno.py` | % de caídas por tipo de terreno (48 perros distintos por casilla) |
| `_final.sh` | Exporta una versión y corre las tres evaluaciones: `bash _final.sh v8` |
| `grabar_video.py` | Video del circuito con dos perros (A gris, B amarillo) |
| `choques.py` | Detector de choques entrenado en simulación (ver también `herramientas\` y `choques_reales\`) |
| `entrenamiento.log` | Registro de todos los entrenamientos |

Los modelos de cada versión están en `modelos\vN\` (`caminar.zip` + `normalizacion.pkl` para seguir entrenando,
`politica.npz` para usarlo). `modelos\politica.npz` es la versión que usan el visor y el video.

## Versiones

| Versión | Qué cambió | Resultado |
|---|---|---|
| v1–v2 | La red mandaba todo | Aprendió a vibrar (trampa de servos ideales) |
| v3 | Trote base + correcciones suavizadas, servos con retraso | Camina en plano; se iba chueco (hasta 50° en 20 s) |
| v4 | Ve su rumbo (giroscopio integrado) | Derecho en plano; en terreno difícil se cae mucho |
| v5 | Terreno irregular con currículo | Mejor en terreno; empeoró en plano (chueco) |
| v6 | 30% plano, arranca desviado, rumbo hasta ±86° | Recupera la dirección desde 60°; en plano seguía chueco |
| v7 | **Rumbo bien estimado**: giro sobre la vertical, giroscopio promediado, ruido realista | Derecho otra vez y mucho mejor en ladera |
| v8 | Castigo a ladearse, más práctica en piedras/rugoso/mezcla, error de giroscopio realista | Ladera 21→4%, piedras 40→27%, mezcla 42→33% de caídas |
| v8 + Mahony | El mismo controlador v8 con el rumbo estimado por **filtro de Mahony** | **Versión final**: gira 0–2° en 20 s en plano, regresa desde 60° a ~1.6°; caídas en dificultad 1: rugoso 21%, rampas 8%, ladera 6%, escalones 4%, piedras 31%, mezcla 35% |
| v9 | v8 reentrenada con Mahony | Más derecha en plano, pero peor en rampas/ladera y al recuperar desde 60°; se descartó |

## Límites encontrados (físicos, no de entrenamiento)

- **Todas las caídas en terreno son de lado.** El MechDog no tiene articulaciones laterales y es alto y angosto
  (patas a ±4.6 cm del centro, cuerpo a 8 cm). Pasa de 15° de ladeo a volcarse en ~0.4 s.
- **Ladera:** con 10° de lado se resbala y se voltea aun bien controlado; se entrena con hasta 7°.
- **Rampas continuas:** la v5 sube hasta 8°; con 10° o más ninguna versión puede (servos de 0.4 N·m).
- **Piedras de 4 cm bajo un solo pie** ladean al perro; es el terreno más difícil.

## Lecciones para el perro real

- El rumbo hay que calcularlo con un **filtro de orientación** (Mahony: cuaternión con giroscopio + corrección
  de inclinación con el acelerómetro) a 50 Hz o más, con el giroscopio filtrado. Integrar solo el eje z del cuerpo
  daba 5–10° de error, y aun el giro sobre la vertical daba 2–5°: el balanceo del trote cambia hacia dónde apunta
  la cabeza sin un giro vertical medible. Con Mahony el error baja a <0.5°. Es poco cálculo: corre en el ESP32.
- El giroscopio real (QMI8658) tiene un desfase fijo grande que cambia en cada arranque: calibrarlo con 2 s quieto.
- Protección probada con datos reales (`herramientas\grabar_choque.py`): alto si se inclina más de 18° o si se
  atora (sacudida fuerte en ≥60% de 1.5 s). Falta probarla en vivo con la caja y la pared.
