package mx.mexinlabs.mechdogvision

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors

/**
 * Modo plática: IArgos contesta lo que sea con el modelo de lenguaje local.
 *  - Entra con "platicar", "hablemos", "conversar", "plática" (o "Argos" + algo que no es comando).
 *  - Mientras dura: el perro se queda quieto y la visión baja a ~1 cuadro por segundo para dejarle el CPU al modelo.
 *  - El oído escucha frases libres (sin lista de comandos). Sale con "adiós", "terminamos", "alto" o 45 s de silencio.
 */
object Platica {
    private const val TAG = "MechDogPlatica"
    private const val SILENCIO_MS = 45_000L
    private val main = Handler(Looper.getMainLooper())
    private val hilo = Executors.newSingleThreadExecutor()
    private var app: Context? = null

    @Volatile var activa = false; private set
    @Volatile var pensando = false; private set
    @Volatile var ultimo = ""; private set
    private var ultimaVoz = 0L

    private val SALIR = setOf("adios", "terminamos", "bye", "alto", "basta", "callate")

    fun iniciar(ctx: Context) {
        app = ctx.applicationContext
        Cerebro.app = ctx.applicationContext
        Habla.iniciar(ctx)
    }

    fun disponible(): Boolean = CerebroPC.activo || app?.let { Cerebro.modelo(it) != null } == true

    fun entrar() {
        val ctx = app ?: return
        if (activa) return
        activa = true
        ultimaVoz = System.currentTimeMillis()
        Fiesta.parar(); Piloto.activar(false)
        Log.i(TAG, "entro a la plática")
        Voz.modoLibre(true)
        hilo.execute {
            // Primero busca el cerebro grande de la PC; si no está, despierta el del teléfono.
            if (CerebroPC.buscar(forzar = true)) {
                Cerebro.reiniciar()
                main.post { Voz.decir("¡Listo, traigo mi cerebro grande! ¿De qué platicamos?") }
                return@execute
            }
            if (Cerebro.modelo(ctx) == null) {
                main.post { Voz.decir("Todavía no tengo cerebro para platicar. Prende el cerebro en la compu."); salir(false) }
                return@execute
            }
            if (!Cerebro.listo) {
                main.post { Voz.decir("Dame un segundo, estoy despertando mi cerebro.") }
                val ok = Cerebro.cargar(ctx)
                main.post {
                    if (!ok) { Voz.decir("No pude despertar mi cerebro."); salir(false); return@post }
                    Voz.decir("¡Listo! ¿De qué quieres platicar?")
                }
            } else {
                Cerebro.reiniciar()
                main.post { Voz.decir("¡Claro! ¿De qué quieres platicar?") }
            }
        }
        main.removeCallbacks(vigila)
        main.postDelayed(vigila, 5000)
    }

    fun salir(despedida: Boolean = true) {
        if (!activa) return
        activa = false
        Cerebro.cancelar()
        Voz.callarLibre()
        Voz.modoLibre(false)
        main.removeCallbacks(vigila)
        if (despedida) Voz.decir("Bueno, aquí ando si me necesitas.")
        Log.i(TAG, "salgo de la plática")
    }

    private val vigila = object : Runnable {
        override fun run() {
            if (!activa) return
            if (!pensando && !Habla.ocupado && !Voz.ocupadoLibre && System.currentTimeMillis() - ultimaVoz > SILENCIO_MS) { salir(); return }
            main.postDelayed(this, 3000)
        }
    }

    /** Lo que oyó en modo libre (texto tal cual, con acentos). */
    fun oir(texto: String) {
        val n = Voz.normalizar(texto)
        if (n.isBlank()) return
        ultimaVoz = System.currentTimeMillis()
        val palabras = n.split(' ')
        if (palabras.any { it in SALIR } && palabras.size <= 4) { salir(); return }
        if (pensando || (!Cerebro.listo && !CerebroPC.activo)) return // todavía contesta lo anterior
        // Frases de 1 palabra suelen ser ruido.
        if (palabras.size < 2 && n !in setOf("hola", "gracias", "si", "no")) return
        ultimo = texto
        pensando = true
        val piropo = palabras.any { it in setOf("bonito", "lindo", "guapo", "hermoso", "precioso", "quiero", "adorable", "tierno") }
        Cara.animo(if (piropo) Cara.Animo.VERGUENZA else Cara.Animo.SORPRESA, if (piropo) 6000 else 800)
        hilo.execute {
            try {
                Cerebro.responder(texto) { frase -> main.post { if (activa) Voz.decirLibre(frase) } }
            } catch (e: Throwable) {
                Log.e(TAG, "falló la respuesta", e)
            } finally {
                pensando = false
                ultimaVoz = System.currentTimeMillis()
            }
        }
    }
}
