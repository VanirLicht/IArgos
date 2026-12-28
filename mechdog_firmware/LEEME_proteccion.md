# Firmware de IArgos en el MechDog real

**Versión 0.36** (funciona con la app 0.34 o más nueva)

Archivos en el perro:
- `/proteccion.py` = `proteccion.py` de esta carpeta (protección, modo paseo y batería)
- `/trucos.py` = `trucos.py` (animaciones propias hechas en el editor) — desde la versión 0.34
- `/main.py` = `main_con_proteccion.py`: el `main.py` de fábrica + estos cambios:
  1. al final arranca `proteccion.vigilar()` en su propio hilo;
  2. el botón **evitar obstáculos** de la app llama a `proteccion.paseo()`. Si `proteccion.py` no carga, queda el modo de fábrica;
  3. (0.34) `CMD|7|n|$` velocidad 1 tortuga (×0.55) / 2 normal / 3 rápido (×1.2; las reversas nunca más rápido que fábrica);
  4. (0.34) `CMD|8|n|$` → responde `CMD|8|n|nombre|$` (vacío si no existe); `CMD|2|3|n|$` reproduce la animación propia n.
- `/mis_animaciones.json` (opcional): lo escribe el editor con **📲 Pasar mis animaciones a la app**. Mismo formato que "Exportar".

> Lo agregado en las versiones 0.34 (batería, retroceso tras el ultrasónico, velocidades y animaciones propias) y 0.36 (hilos a prueba de fallas) todavía no se prueba en el perro.
> Si algo falla, sube los archivos de la versión 0.33 del repositorio.

## Hilos a prueba de fallas (0.36, 2026-12-28, probado solo con un perro falso)
- Un error del bus I2C (`ETIMEDOUT`) ya no mata el hilo del ultrasónico ni el del Bluetooth: se salta esa lectura y sigue.
- Si un hilo truena por otra cosa (p. ej. una orden mal formada), el perro se detiene y el hilo vuelve a empezar.
- El modo paseo se detiene si el ultrasónico falla 12 lecturas seguidas (~1 s).
- `trucos.nombre()` lee `/mis_animaciones.json` una sola vez aunque la app pregunte 12 nombres seguidos.

## Manejando con la app (protección)
- Algo a menos de 20 cm de frente → retrocede 0.5 s y alto; no deja avanzar de frente mientras siga ahí (girar y atrás sí).
- Se inclina más de 18° o se atora → retrocede 1 s y alto; 2 s sin dejar ir de frente.
- Se está cayendo (más de 45°) → solo alto.

## Batería (0.34)
- Lee la batería cada 2 s (mediana de 5). Abajo de **7.4 V** (casi apagado) cuenta como crítica: luz roja, el paseo no arranca
  (parpadea rojo 3 veces) y si ya estaba paseando, termina. Deja de ser crítica arriba de 7.55 V (al cargarla).
- Revisar: `python herramientas\mechdog_repl.py COM8 exec "import proteccion;print(proteccion.bateria_mv, proteccion.bateria_critica)"`

## Modo paseo (botón "evitar obstáculos")
Camina solo. Luz del ultrasónico: morado = camina, amarillo = gira, rojo = retrocede (o sin batería), azul = terminó.
- Ve algo a menos de 25 cm → gira retrocediendo (2.5 s, más si se repite) hasta ver libre más de 40 cm.
- Choca con algo que no ve (pared en ángulo, obstáculo alto) → retrocede 1 s y gira.
- Si choca otra vez justo después de girar, sigue girando hacia el mismo lado (para salir de esquinas).
- Termina al apagar el botón, al desconectar el Bluetooth, si se está cayendo o con batería crítica.

## Animaciones propias (0.34)
`trucos.reproducir()` lleva al perro a la pose de pie, reproduce los cuadros con los mismos topes del editor (servos 500–2500 µs,
máximo 8 µs por ms) y regresa a la pose de pie. Se corta si se pierde el Bluetooth o llega otra orden.

## Herramientas
- Subir un archivo (seguro: temporal + verificación + renombrar):
  `python herramientas\mechdog_repl.py COM8 subir proteccion.py /proteccion.py`
- Ver qué detectó: `python herramientas\mechdog_repl.py COM8 exec "import proteccion;print(proteccion.estado, proteccion.avisos)"`
- Probar las reglas con las grabaciones reales: `python herramientas\repetir_proteccion.py`

## Volver a fábrica
`python herramientas\mechdog_repl.py COM8 subir mechdog_firmware\respaldo_2026-12-21\main.py /main.py` y reiniciar el perro.
