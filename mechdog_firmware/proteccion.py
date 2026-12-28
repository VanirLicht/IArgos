# Protección contra choques y caídas + modo paseo para el MechDog (corre dentro del perro).
#
# 1) vigilar(g): hilo propio. La app pone la dirección en _RUN_DIR (1-5 adelante/giros hacia adelante, 6-8 atrás,
#    0 alto) y el hilo de caminar la obedece cada 50 ms. Aquí solo se vigila y, si hace falta, se cambia _RUN_DIR
#    como si la app hubiera mandado "atrás" o "alto".
# 2) paseo(g): reemplaza el modo "evitar obstáculos" de la app (que solo usaba el ultrasónico). Camina solo,
#    esquiva lo que ve, y si choca con algo que no ve (pared en ángulo, obstáculo bajo alto) retrocede y gira.
#
# Reglas (probadas con el perro real, ver MechDog_IA/choques_reales):
#   ultrasónico  algo a menos de 20 cm de frente (25 en el paseo), 2 lecturas válidas seguidas: antes de tocarlo
#   inclinación  más de 18° respecto a la postura en reposo (subir una caja de 3-5 cm da <= 13°)
#   atorado      sacudida adelante-atrás fuerte (desv. 0.3 s > 2.5 m/s²) en >= 60% del último 1.5 s
#   Tras inclinación o atorado: retrocede 1 s (baja las patas de la pared), salvo si ya pasó de 45° (solo alto).
#   Tras el alto por ultrasónico: retrocede 0.5 s para no quedarse pegado.
#   Batería: abajo de 7.4 V el perro ya está por apagarse: el paseo no arranca (o termina) y la luz se pone roja.

import time, math

SONAR_CM = 20
SONAR_PASEO_CM = 25
LIBRE_CM = 40
COS_MAX = math.cos(math.radians(18))
COS_CAIDO = math.cos(math.radians(45))
ADELANTE = (1, 2, 3, 4, 5)
DE_FRENTE = (2, 3, 4)
ATRAS = 7
RETRO_CHOQUE_MS = 1000
RETRO_SONAR_MS = 500
BATERIA_CRITICA_MV = 7400
BATERIA_SALIR_MV = 7550       # histéresis: deja de ser crítica al cargarla
bateria_mv = 0                # mediana de las últimas lecturas
bateria_critica = False
_lecturas = []
_t_bateria = None
estado = "listo"        # para revisar desde el REPL: proteccion.estado
avisos = []             # últimos motivos de alto


def _avisar(motivo):
    global estado
    estado = motivo
    avisos.append(motivo)
    if len(avisos) > 20:
        avisos.pop(0)
    print("PROTECCION:", motivo)


class Detector:
    """Inclinación y atorado a partir del acelerómetro, una muestra cada 20 ms."""

    def __init__(self):
        self.fv = None
        self.base = [0.0, 0.0, 9.8]
        self.reiniciar()

    def reiniciar(self):
        self.axs = [0.0] * 15; self.ia = 0
        self.fuertes = [0] * 75; self.nf = 0; self.ifu = 0
        self.pasos = 0

    def filtrar(self, a):
        if self.fv is None:
            self.fv = list(a)
        for k in range(3):
            self.fv[k] += 0.1 * (a[k] - self.fv[k])

    def aprender_reposo(self, rapido=False):
        k_ = 0.3 if rapido else 0.05
        for k in range(3):
            self.base[k] += k_ * (self.fv[k] - self.base[k])

    def cos(self):
        b, f = self.base, self.fv
        nb = math.sqrt(b[0] ** 2 + b[1] ** 2 + b[2] ** 2)
        nf = math.sqrt(f[0] ** 2 + f[1] ** 2 + f[2] ** 2)
        if nb == 0 or nf == 0:
            return 1.0
        return (b[0] * f[0] + b[1] * f[1] + b[2] * f[2]) / (nb * nf)

    def caminando(self, a):
        """Llamar en cada muestra mientras camina hacia adelante. Devuelve None, 'inclinacion' o 'atorado'."""
        self.pasos += 1
        if self.cos() < COS_MAX:
            return "inclinacion"
        self.axs[self.ia] = a[0]; self.ia = (self.ia + 1) % 15
        m = sum(self.axs) / 15
        fuerte = 1 if self.pasos > 25 and math.sqrt(sum((x - m) ** 2 for x in self.axs) / 15) > 2.5 else 0
        self.nf += fuerte - self.fuertes[self.ifu]; self.fuertes[self.ifu] = fuerte; self.ifu = (self.ifu + 1) % 75
        if self.nf >= 45:
            return "atorado"
        return None

    def cayendo(self):
        return self.fv is not None and self.cos() < COS_CAIDO


class Sonar:
    """Cuenta lecturas válidas seguidas por debajo de un límite (el hilo de main.py lee cada 80 ms, en cm;
    6142.3/6553.5 = no ve nada y se ignora)."""

    def __init__(self):
        self.ultimo = None; self.cerca = 0; self.dist = 9999

    def actualizar(self, s, limite):
        if s != self.ultimo:
            self.ultimo = s
            if 0 < s < 400:
                self.dist = s
                self.cerca = self.cerca + 1 if s < limite else 0
            elif s > 1000:
                self.dist = 9999          # no ve nada: libre
        return self.cerca >= 2


def revisar_bateria(g, ahora):
    """Lee la batería cada 2 s (mediana de 5: al caminar el voltaje cae un momento)."""
    global bateria_mv, bateria_critica, _t_bateria
    if _t_bateria is not None and time.ticks_diff(ahora, _t_bateria) < 2000:
        return
    _t_bateria = ahora
    try:
        mv = int(g["Hiwonder"].Battery_power())
    except Exception:
        return
    if not 3000 < mv < 9500:
        return
    _lecturas.append(mv)
    if len(_lecturas) > 5:
        _lecturas.pop(0)
    bateria_mv = sorted(_lecturas)[len(_lecturas) // 2]
    if len(_lecturas) < 3:
        return
    antes = bateria_critica
    bateria_critica = bateria_mv < (BATERIA_SALIR_MV if antes else BATERIA_CRITICA_MV)
    if bateria_critica and not antes:
        _avisar("bateria %d mV" % bateria_mv)
        try:
            g["i2csonar"].setRGB(0, 0xff, 0x00, 0x00)
        except Exception:
            pass


def _leer(imu):
    try:
        return imu.read_accel_data()
    except Exception:
        return None                     # el bus I2C a veces da ETIMEDOUT: se salta la muestra


def _esperar(sig):
    sig = time.ticks_add(sig, 20)
    espera = time.ticks_diff(sig, time.ticks_ms())
    if espera > 0:
        time.sleep_ms(espera)
        return sig
    return time.ticks_ms()


def vigilar(g, activo=lambda: True):
    """Protección mientras manejas con la app. g = globals() de main.py."""
    global estado
    imu = getattr(g["doghw"], "__imu")
    det = Detector(); son = Sonar()
    t_retro = None
    dur_retro = RETRO_CHOQUE_MS
    bloqueo_hasta = 0
    estado = "vigilando"
    sig = time.ticks_ms()
    while activo():
        ahora = time.ticks_ms()
        revisar_bateria(g, ahora)
        if g.get("_obstacle_avoidance_flag"):      # el paseo se cuida solo
            t_retro = None
            sig = _esperar(sig)
            continue
        a = _leer(imu)
        rd = g["_RUN_DIR"]
        if a is not None:
            det.filtrar(a)
            if t_retro is not None:
                if time.ticks_diff(ahora, t_retro) >= dur_retro or det.cayendo():
                    g["_RUN_DIR"] = 0
                    t_retro = None
                    bloqueo_hasta = time.ticks_add(ahora, 2000)
                else:
                    g["_RUN_DIR"] = ATRAS
            elif rd in ADELANTE:
                motivo = det.caminando(a)
                if motivo:
                    _avisar(motivo)
                    if not det.cayendo():
                        t_retro = ahora; dur_retro = RETRO_CHOQUE_MS
                        g["_RUN_DIR"] = ATRAS
                    else:
                        g["_RUN_DIR"] = 0
                        bloqueo_hasta = time.ticks_add(ahora, 2000)
                    det.reiniciar()
            else:
                det.reiniciar()
                if rd == 0:
                    det.aprender_reposo()

        cerca = son.actualizar(g["_SONER_DISTANCE"], SONAR_CM)
        if cerca and g["_RUN_DIR"] in DE_FRENTE and t_retro is None:
            # retrocede medio segundo; al terminar se detiene y no deja ir de frente 2 s
            g["_RUN_DIR"] = ATRAS
            t_retro = ahora; dur_retro = RETRO_SONAR_MS
            det.reiniciar()
            if estado != "ultrasonico":
                _avisar("ultrasonico")
        elif time.ticks_diff(bloqueo_hasta, ahora) > 0 and g["_RUN_DIR"] in DE_FRENTE:
            g["_RUN_DIR"] = 0
        elif not cerca and t_retro is None and time.ticks_diff(bloqueo_hasta, ahora) <= 0 and estado != "vigilando":
            estado = "vigilando"
        sig = _esperar(sig)
    estado = "apagada"


def paseo(g):
    """Modo paseo (botón "evitar obstáculos" de la app). Termina al apagarlo en la app, al perder el Bluetooth
    o si se está cayendo. g = globals() de main.py."""
    global estado
    perro = g["doghw"]; imu = getattr(perro, "__imu"); luz = g["i2csonar"]
    det = Detector(); son = Sonar()
    g["_obstacle_avoidance_flag"] = 1
    adelante_pose = [True]              # el firmware corre el cuerpo 1 cm al ir hacia atrás

    def pose(adelante):
        if adelante != adelante_pose[0]:
            adelante_pose[0] = adelante
            perro.transform([10 if adelante else -10, 0, 0], [0, 0, 0], 100)

    def color(r, v, a):
        try:
            luz.setRGB(0, r, v, a)
        except Exception:
            pass

    def seguir():
        return g["_RUN_STEP"] != 40 and g["_obstacle_avoidance_flag"] and g["_is_ble"] and not bateria_critica \
            and g.get("_SONAR_FALLAS", 0) < 12      # sin ultrasónico no pasea a ciegas

    if bateria_critica:                 # sin batería no pasea: parpadea rojo y sale
        for _ in range(3):
            color(0xff, 0, 0); time.sleep_ms(250); color(0, 0, 0); time.sleep_ms(250)
        color(0xff, 0, 0)
        g["_obstacle_avoidance_flag"] = 0
        return

    # 1 s quieto: aprender la postura en reposo
    perro.move(0, 0)
    t0 = time.ticks_ms(); sig = t0
    while time.ticks_diff(time.ticks_ms(), t0) < 1000:
        a = _leer(imu)
        if a is not None:
            det.filtrar(a); det.aprender_reposo(rapido=True)
        sig = _esperar(sig)

    fase = "avanzar"; t_fase = time.ticks_ms(); lado = 1; giros_seguidos = 0; ultimo_giro = 0
    estado = "paseo"
    color(0xcc, 0x33, 0xcc)
    try:
        while seguir():
            ahora = time.ticks_ms()
            a = _leer(imu)
            if a is not None:
                det.filtrar(a)
                if det.cayendo():
                    _avisar("cayendo")
                    break
            en_fase = time.ticks_diff(ahora, t_fase)
            cerca = son.actualizar(g["_SONER_DISTANCE"], SONAR_PASEO_CM)

            if fase == "avanzar":
                pose(True)
                perro.move(120, 0)
                motivo = det.caminando(a) if a is not None else None
                if motivo is None and cerca:
                    motivo = "ultrasonico"
                if motivo:
                    _avisar(motivo)
                    det.reiniciar()
                    # si choca otra vez poco después de girar, seguir girando hacia el mismo lado (esquinas)
                    if time.ticks_diff(ahora, ultimo_giro) > 6000:
                        lado = 1 if (ahora // 7) % 2 else -1
                        giros_seguidos = 0
                    if motivo == "ultrasonico":
                        fase = "girar"; color(0xff, 0xcc, 0x00)
                    else:
                        fase = "retroceder"; color(0xff, 0x00, 0x00)
                    t_fase = ahora
            elif fase == "retroceder":
                pose(False)
                perro.move(-120, 0)
                if en_fase >= 1000:
                    fase = "girar"; t_fase = ahora; color(0xff, 0xcc, 0x00)
            elif fase == "girar":
                pose(False)
                perro.move(-40, 20 * lado)       # como "atrás-izquierda/derecha" de la app
                if en_fase >= 2500 + 1000 * min(giros_seguidos, 3):
                    perro.move(0, 0)
                    giros_seguidos += 1; ultimo_giro = ahora
                    fase = "mirar"; t_fase = ahora
            elif fase == "mirar":
                # quieto un momento: ¿ya no hay nada cerca enfrente?
                if en_fase >= 400:
                    if son.dist >= LIBRE_CM:
                        det.reiniciar(); son.cerca = 0
                        fase = "avanzar"; t_fase = ahora; color(0xcc, 0x33, 0xcc)
                        estado = "paseo"
                    else:
                        fase = "girar"; t_fase = ahora; color(0xff, 0xcc, 0x00)
            sig = _esperar(sig)
    finally:
        perro.move(0, 0)
        pose(True)
        if bateria_critica:
            _avisar("paseo: bateria")
            color(0xff, 0x00, 0x00)
        else:
            color(0x33, 0x33, 0xff)
        g["_obstacle_avoidance_flag"] = 0
        estado = "vigilando"
