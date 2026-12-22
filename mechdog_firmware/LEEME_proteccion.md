# Protección y modo paseo en el MechDog real

Archivos en el perro:
- `/proteccion.py` = `proteccion.py` de esta carpeta
- `/main.py` = `main_con_proteccion.py`: el `main.py` de fábrica + 2 cambios:
  1. al final arranca `proteccion.vigilar()` en su propio hilo;
  2. el botón **evitar obstáculos** de la app llama a `proteccion.paseo()`. Si `proteccion.py` no carga, queda el modo de fábrica.

## Manejando con la app (protección)
- Algo a menos de 20 cm de frente → alto; no deja avanzar de frente mientras siga ahí (girar y atrás sí).
- Se inclina más de 18° o se atora → retrocede 1 s y alto; 2 s sin dejar ir de frente.
- Se está cayendo (más de 45°) → solo alto.

## Modo paseo (botón "evitar obstáculos")
Camina solo. Luz del ultrasónico: morado = camina, amarillo = gira, rojo = retrocede, azul = terminó.
- Ve algo a menos de 25 cm → gira retrocediendo (2.5 s, más si se repite) hasta ver libre más de 40 cm.
- Choca con algo que no ve (pared en ángulo, obstáculo alto) → retrocede 1 s y gira.
- Si choca otra vez justo después de girar, sigue girando hacia el mismo lado (para salir de esquinas).
- Termina al apagar el botón, al desconectar el Bluetooth o si se está cayendo.

## Herramientas
- Subir un archivo (seguro: temporal + verificación + renombrar):
  `python herramientas\mechdog_repl.py COM8 subir proteccion.py /proteccion.py`
- Ver qué detectó: `python herramientas\mechdog_repl.py COM8 exec "import proteccion;print(proteccion.estado, proteccion.avisos)"`
- Probar las reglas con las grabaciones reales: `python herramientas\repetir_proteccion.py`

## Volver a fábrica
`python herramientas\mechdog_repl.py COM8 subir mechdog_firmware\respaldo_2026-12-21\main.py /main.py` y reiniciar el perro.
