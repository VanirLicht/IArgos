package mx.mexinlabs.mechdogvision

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Convierte la decisión de la IA en órdenes de caminar para el MechDog, con capas de seguridad:
 *  - Solo actúa si "IA manda" está activado (por defecto apagado).
 *  - Watchdog: si la IA no entrega un cuadro en 600 ms, alto.
 *  - Ultrasónico: con algo a menos de 25 cm no avanza.
 *  - Siguiendo a alguien, una orden de movimiento se manda hasta que se repite 2 cuadros; el alto es inmediato.
 *  - Sin nadie a la vista: si "Explorar" está activo, tras 3 s camina esquivando obstáculos; si no, se queda quieto.
 */
object Piloto {
    private const val TAG = "MechDogPiloto"
    private const val WATCHDOG_MS = 600L
    private const val DIST_MIN_MM = 250
    /** Siguiendo a alguien: con el ultrasónico a menos de esto, ya llegó (más cerca que antes). */
    private const val DIST_LLEGADA_MM = 350

    // --- Exploración ---
    private const val ESPERA_EXPLORAR_MS = 3000L   // sin nadie este tiempo antes de echar a andar
    private const val DIST_ESQUIVAR_MM = 400       // a menos de esto, deja de avanzar y gira
    private const val DIST_LIBRE_MM = 700          // para volver a avanzar, el frente debe estar así de libre
    private const val LECTURA_VIEJA_MS = 1500L     // sin lectura reciente del ultrasónico no avanza
    private const val RETROCEDE_MS = 800L
    private const val GIRO_MIN_MS = 1200L
    private const val GIRO_MAX_MS = 7000L          // si en este tiempo no halla salida: atascado, alto

    // --- Al perder a la persona: voltea hacia el lado por donde se salió ---
    private const val VOLTEO_DESDE_MS = 300L       // pérdidas más cortas son parpadeos del detector
    private const val VOLTEO_HASTA_MS = 2800L      // gira hasta este tiempo sin verla
    private const val VOLTEO_BORDE = 0.15f         // solo si se fue hacia un lado (no si la tapó algo al centro)

    @Volatile var activo = false; private set
    @Volatile var explorar = true
    /** Paso lento: al ir adelante alterna caminar y pausar (el firmware no tiene orden de velocidad). */
    @Volatile var lento = false
    /** Dirección enviada al perro (código del firmware: 0 alto, 3 adelante, 1/2 derecha, 4/5 izquierda, 6/7/8 atrás). */
    @Volatile var actual = 0; private set
    @Volatile var motivo = "IA apagada"; private set

    /** Bitácora en archivo (el búfer de logcat del teléfono se borra solo). La fija la actividad. */
    @Volatile var bitacora: File? = null

    private var candidata = 0
    private var repeticiones = 0
    @Volatile private var ultimoCuadro = 0L
    private val main = Handler(Looper.getMainLooper())

    private enum class Fase { ESPERA, AVANZA, RETROCEDE, GIRA, ATASCADO }
    private var fase = Fase.ESPERA
    private var faseDesde = 0L
    private var ultimaPersona = 0L
    private var giro = 6
    private var giroIzq = false
    /** ¿Veía a alguien en el cuadro anterior? (para decir "te encontré" solo al reencontrar). */
    private var veiaPersona = false
    /** Dónde estaba la persona (−0.5 izquierda … 0.5 derecha) la última vez que se vio. */
    private var ultimoX = 0f

    // --- Rastreo: gira hacia donde se fue, avanza siguiendo el rastro y "olfatea" a los lados ---
    private enum class Rastro { NADA, GIRA, SIGUE, OLFATEA_1, OLFATEA_2 }
    private var rastro = Rastro.NADA
    private var rastroDesde = 0L
    private var rastroLado = 1f
    private var giroRastroMs = 1500L
    private val historialX = ArrayDeque<Pair<Long, Float>>()
    private const val SIGUE_MS = 2500L
    private const val OLFATEA_MS = 900L

    private fun fase(r: Rastro, ahora: Long) { rastro = r; rastroDesde = ahora; registrar("rastro=$r") }

    private val vigilante = object : Runnable {
        var tick = 0
        override fun run() {
            if (activo) {
                if (System.currentTimeMillis() - ultimoCuadro > WATCHDOG_MS && actual != 0) {
                    parar("watchdog: la IA no respondió en $WATCHDOG_MS ms")
                }
                if (tick % 2 == 0) MechDogBle.enviar("CMD|4|1|$") // distancia cada ~400 ms
                // Paso lento: 600 ms caminando, 400 ms quieto.
                if (lento && actual == 3) {
                    when (tick % 5) { 0 -> MechDogBle.enviar("CMD|3|3|$"); 3 -> MechDogBle.enviar("CMD|3|0|$") }
                }
                tick++
            }
            main.postDelayed(this, 200)
        }
    }

    init { main.post(vigilante) }

    fun activar(si: Boolean) {
        if (si && MechDogBle.estado != MechDogBle.Estado.CONECTADO) {
            motivo = "Sin Bluetooth: no se puede activar"
            registrar(motivo)
            return
        }
        val antes = activo
        activo = si
        if (si && !antes) Voz.decir("Modo autónomo.", "on", 2000)
        candidata = 0; repeticiones = 0
        veiaPersona = false
        ultimoX = 0f
        rastro = Rastro.NADA; historialX.clear()
        ultimoCuadro = System.currentTimeMillis()
        ultimaPersona = ultimoCuadro
        cambiarFase(Fase.ESPERA)
        parar(if (si) "IA activada" else "IA apagada")
    }

    fun fijarExplorar(si: Boolean) {
        explorar = si
        ultimoX = 0f
        rastro = Rastro.NADA
        ultimaPersona = System.currentTimeMillis()
        cambiarFase(Fase.ESPERA)
        registrar("explorar=$si")
    }

    /** Alto inmediato (botón, transmisión desde la PC o watchdog). */
    fun parar(por: String) {
        Fiesta.parar()
        actual = 0
        motivo = por
        MechDogBle.alto()
        registrar("ALTO: $por")
    }

    /**
     * Se llama en cada cuadro analizado con la orden de la IA, el error horizontal del objetivo (-0.5..0.5)
     * y si la cámara ve algo grande justo enfrente y abajo (obstáculo visual).
     */
    fun cuadro(orden: String, errorX: Float, obstaculoVisual: Boolean = false) {
        val ahora = System.currentTimeMillis()
        ultimoCuadro = ahora
        if (!activo) return
        if (MechDogBle.estado != MechDogBle.Estado.CONECTADO) {
            activo = false; actual = 0; motivo = "Se perdió el Bluetooth: IA apagada"
            registrar(motivo)
            Voz.decir("Perdí la conexión con el perro.", "ble", 5000, urgente = true)
            return
        }
        val dist = MechDogBle.distanciaMm

        val ve = orden != "PATROL_SCAN"
        if (ve && !veiaPersona) {
            // Solo celebra si llevaba rato sin ver a nadie (no por un parpadeo del detector).
            if (ahora - ultimaPersona > 2500) {
                Voz.decir("¡Te encontré!", "hallado", 6000, urgente = true)
                Extras.diario("encuentros")
                Cara.animo(Cara.Animo.SORPRESA, 1500)
            }
            else Voz.decir("¡Hola!", "hola", 60000)
        }
        veiaPersona = ve
        if (ve) {
            ultimoX = errorX
            historialX.addLast(ahora to errorX)
            while (historialX.size > 2 && ahora - historialX.first().first > 800) historialX.removeFirst()
            if (rastro != Rastro.NADA) { rastro = Rastro.NADA; registrar("rastro: la encontré") }
        }

        // Se le acaba de salir de la imagen por un lado: la rastrea como perro.
        val sinVer = ahora - ultimaPersona
        if (!ve && rastro == Rastro.NADA && sinVer in VOLTEO_DESDE_MS..VOLTEO_HASTA_MS && kotlin.math.abs(ultimoX) > VOLTEO_BORDE) {
            // Qué tan rápido se iba (fracción de imagen por segundo): si corría, gira más.
            val a = historialX.firstOrNull(); val b = historialX.lastOrNull()
            val vel = if (a != null && b != null && b.first > a.first) kotlin.math.abs(b.second - a.second) * 1000f / (b.first - a.first) else 0f
            giroRastroMs = (1200 + vel * 2500).toLong().coerceIn(1000L, 3500L)
            rastroLado = if (ultimoX < 0) -1f else 1f
            Voz.decir("¿A dónde fuiste?", "volteo", 15000)
            Cara.animo(Cara.Animo.SOSPECHA, giroRastroMs + SIGUE_MS + 2 * OLFATEA_MS)
            fase(Rastro.GIRA, ahora)
            registrar("rastro: vel=%.2f giro=%d ms lado=%s".format(vel, giroRastroMs, if (rastroLado < 0) "izq" else "der"))
        }
        if (!ve && rastro != Rastro.NADA) {
            val t = ahora - rastroDesde
            val fresca = dist != null && ahora - MechDogBle.distanciaT < LECTURA_VIEJA_MS
            val estorbo = obstaculoVisual || Profundidad.bloqueado || (fresca && dist!! < DIST_MIN_MM + 100)
            val izq = rastroLado < 0
            when (rastro) {
                Rastro.GIRA -> if (t > giroRastroMs) fase(Rastro.SIGUE, ahora)
                Rastro.SIGUE -> if (t > SIGUE_MS || estorbo) {
                    fase(Rastro.OLFATEA_1, ahora)
                    Voz.decir("Mmm… por aquí andaba.", "olfatea", 15000)
                }
                Rastro.OLFATEA_1 -> if (t > OLFATEA_MS) fase(Rastro.OLFATEA_2, ahora)
                Rastro.OLFATEA_2 -> if (t > OLFATEA_MS * 2) {
                    rastro = Rastro.NADA; ultimoX = 0f
                    registrar("rastro: no la hallé")
                }
                Rastro.NADA -> {}
            }
            val dir = when (rastro) {
                Rastro.GIRA -> if (izq) 5 else 1
                Rastro.SIGUE -> 3
                Rastro.OLFATEA_1 -> if (izq) 2 else 4   // voltea poquito al otro lado
                Rastro.OLFATEA_2 -> if (izq) 4 else 2   // y luego al lado por donde se fue
                Rastro.NADA -> 0
            }
            if (rastro != Rastro.NADA) {
                candidata = dir; repeticiones = 2
                aplicar(dir, "rastreo ${rastro.name.lowercase()} (${if (izq) "izq" else "der"})", ultimoX, dist)
                return
            }
        }

        if (orden == "PATROL_SCAN" && explorar) {
            val (dir, por) = explorando(ahora, dist, obstaculoVisual)
            candidata = dir; repeticiones = 2
            aplicar(dir, por, errorX, dist)
            return
        }
        if (orden != "PATROL_SCAN") { ultimaPersona = ahora; if (fase != Fase.ESPERA) cambiarFase(Fase.ESPERA) }

        var dir = when (orden) {
            "TURN_LEFT" -> if (errorX < -0.30f) 5 else 4
            "TURN_RIGHT" -> if (errorX > 0.30f) 1 else 2
            "WALK_FORWARD" -> 3
            else -> 0 // POSE_INTERACT (ya llegó) o PATROL_SCAN sin explorar: quieto
        }
        var por = orden
        val fresca = dist != null && ahora - MechDogBle.distanciaT < LECTURA_VIEJA_MS
        if (dir == 3 && fresca && dist!! < DIST_LLEGADA_MM) {
            dir = 0; por = "llegué (${dist / 10} cm)"
        } else if (dir != 0 && dist != null && dist < DIST_MIN_MM) {
            dir = 0; por = "obstáculo a ${dist / 10} cm"
        }
        // Llegó junto a la persona después de caminar hacia ella.
        if (dir == 0 && actual == 3 && (orden == "POSE_INTERACT" || por.startsWith("llegué")))
            Voz.decir("Aquí estoy.", "llegue", 12000)

        if (dir == candidata) repeticiones++ else { candidata = dir; repeticiones = 1 }
        val confirmada = dir == 0 || repeticiones >= 2
        if (confirmada) aplicar(dir, por, errorX, dist)
    }

    private fun aplicar(dir: Int, por: String, errorX: Float, dist: Int?) {
        motivo = por
        if (dir == actual) return
        actual = dir
        if (dir == 0) MechDogBle.alto() else MechDogBle.enviar("CMD|3|$dir|$")
        registrar("dir=$dir (${nombreDir(dir)}) por=$por errorX=%.2f dist=%s".format(errorX, dist?.toString() ?: "?"))
    }

    /** Máquina de estados de exploración: avanza, y ante un obstáculo retrocede un poco y gira hasta ver libre. */
    private fun explorando(ahora: Long, dist: Int?, visual: Boolean): Pair<Int, String> {
        val enFase = ahora - faseDesde
        val fresca = dist != null && ahora - MechDogBle.distanciaT < LECTURA_VIEJA_MS
        // La cámara también "mide" (MiDaS): sirve aunque el ultrasónico no vea la pata de una silla.
        val bloqueado = visual || Profundidad.bloqueado || (fresca && dist!! < DIST_ESQUIVAR_MM)
        val conProf = Profundidad.fresca
        when (fase) {
            Fase.ESPERA -> {
                val falta = ESPERA_EXPLORAR_MS - (ahora - ultimaPersona)
                if (falta > 0) return 0 to "sin nadie: exploro en %.1f s".format(falta / 1000f)
                cambiarFase(Fase.AVANZA)
                Voz.decir("¿Dónde estás? Voy a buscarte.", "buscar", 15000)
            }
            Fase.ATASCADO -> return 0 to "atascado: no hallé salida (apaga y prende la IA)"
            else -> {}
        }
        when (fase) {
            Fase.AVANZA -> {
                if (!fresca && !conProf) return 0 to "explorar: sin lectura del ultrasónico ni cámara"
                if (bloqueado) {
                    // Gira hacia donde la cámara ve más libre; si no sabe, alterna el lado.
                    giroIzq = if (conProf) Profundidad.ladoLibre() < 0 else !giroIzq
                    Extras.diario("choques")
                    Cara.animo(Cara.Animo.ASUSTADO, 1500)
                    giro = if (giroIzq) 6 else 8
                    if (Math.random() < 0.25) Voz.decir("¡Julios, coñooo!", "obst", 12000)
                    else Voz.decir("Uy, algo me estorba.", "obst", 12000)
                    cambiarFase(if (fresca && dist!! < DIST_MIN_MM) Fase.RETROCEDE else Fase.GIRA)
                    return explorando(ahora, dist, visual)
                }
                return 3 to "explorando (libre ${if (fresca) "${dist!! / 10} cm" else "según cámara"})"
            }
            Fase.RETROCEDE -> {
                if (enFase < RETROCEDE_MS) return 7 to "explorar: muy cerca, retrocedo"
                cambiarFase(Fase.GIRA)
                return giro to "explorar: giro para esquivar"
            }
            Fase.GIRA -> {
                // Solo vale una lectura tomada después de empezar a girar.
                val lecturaNueva = fresca && MechDogBle.distanciaT > faseDesde + 300
                val libreCamara = conProf && Profundidad.hora > faseDesde + 300 && !Profundidad.bloqueado
                val libreSonar = lecturaNueva && dist!! > DIST_LIBRE_MM
                if (enFase >= GIRO_MIN_MS && !visual && libreSonar && (libreCamara || !conProf) ||
                    enFase >= GIRO_MIN_MS && !visual && !lecturaNueva && libreCamara) {
                    cambiarFase(Fase.AVANZA)
                    return 3 to "explorar: libre, avanzo"
                }
                if (enFase > GIRO_MAX_MS) {
                    cambiarFase(Fase.ATASCADO)
                    Voz.decir("Estoy atorado. ¿Me ayudas?", "atorado", 10000)
                    Cara.animo(Cara.Animo.LLORA, 5000)
                    return 0 to "atascado: no hallé salida (apaga y prende la IA)"
                }
                return giro to "explorar: giro para esquivar (%s)".format(if (visual) "lo veo" else "${(dist ?: 0) / 10} cm")
            }
            else -> return 0 to motivo
        }
    }

    private fun cambiarFase(f: Fase) {
        if (f != fase) registrar("fase ${fase.name} -> ${f.name}")
        fase = f
        faseDesde = System.currentTimeMillis()
    }

    private val formato = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private fun registrar(m: String) {
        Log.i(TAG, m)
        val f = bitacora ?: return
        try {
            if (f.length() > 4_000_000) f.renameTo(File(f.parentFile, "piloto_anterior.log"))
            f.appendText("${formato.format(Date())} $m\n")
        } catch (_: Exception) {}
    }

    /** Ejecuta un truco del firmware (CMD|2|1|n), con el perro ya detenido. */
    private var ultimoTruco = 0L

    /**
     * Truco del firmware (CMD|2|1|n). Para cuidar los servos: si venía caminando, se detiene y espera a que
     * se asiente; y no encadena un truco encima de otro que apenas empezó.
     */
    fun accion(n: Int) {
        val ahora = System.currentTimeMillis()
        val caminaba = MechDogBle.dirActual != 0 || ahora - MechDogBle.dirDesde < 400
        MechDogBle.alto()
        var espera = if (caminaba) 900L else 250L
        val desdeTruco = ahora - ultimoTruco
        if (desdeTruco < 2500) espera = maxOf(espera, 2500 - desdeTruco)
        ultimoTruco = ahora + espera
        main.postDelayed({ MechDogBle.enviar("CMD|2|1|$n|$") }, espera)
        registrar("acción $n (espera $espera ms)")
    }

    fun nombreDir(d: Int = actual) = when (d) {
        0 -> "QUIETO"; 3 -> "ADELANTE"; 4 -> "CURVA IZQ"; 5 -> "GIRO IZQ"
        2 -> "CURVA DER"; 1 -> "GIRO DER"; 7 -> "ATRÁS"; 6 -> "ATRÁS IZQ"; 8 -> "ATRÁS DER"; else -> "dir $d"
    }
}
