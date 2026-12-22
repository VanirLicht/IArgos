@echo off
rem Abre el visor de MuJoCo con 4 MechDog simulados en el circuito de terreno irregular
rem (plano, rugoso, rampa de 8 grados, escalones, piedras, ladera), manejados por el controlador actual.
rem Teclas: N = seguir al siguiente perro, S = soltar/seguir camara, C = controlador on/off, R = reiniciar, Espacio = pausa
cd /d "%~dp0"
python ver.py 4 circuito
pause
