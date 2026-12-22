package mx.mexinlabs.mechdogvision

import android.content.Context
import android.content.SharedPreferences

/**
 * Cuánto se usa al perro (para cuidar sus servos) y su "ánimo", que se ve en la luz del ultrasónico.
 *
 * Descanso: si caminó más de 12 de los últimos 20 minutos se pide una pausa (los servos se calientan).
 * Ánimo: contento si jugaron con él hace poco, tranquilo, aburrido si nadie le hace caso, cansado con la
 * batería baja y apagado si está dormido.
 */
object Uso {
    private var prefs: SharedPreferences? = null
    private val tramos = ArrayDeque<Pair<Long, Long>>()   // (cuándo terminó, ms caminados)
    private const val VENTANA_MS = 20 * 60_000L
    private const val LIMITE_MS = 12 * 60_000L
    @Volatile var descansoAvisado = 0L
    @Volatile var ultimaInteraccion = System.currentTimeMillis()
    @Volatile var dormido = false

    fun iniciar(ctx: Context) {
        if (prefs == null) prefs = ctx.applicationContext.getSharedPreferences("iargos_uso", Context.MODE_PRIVATE)
    }

    private fun sumar(clave: String, v: Long) { prefs?.let { it.edit().putLong(clave, it.getLong(clave, 0) + v).apply() } }
    fun leer(clave: String) = prefs?.getLong(clave, 0) ?: 0

    /** Lo llama el Bluetooth cada vez que termina un tramo caminando. */
    @Synchronized fun caminado(ms: Long) {
        if (ms <= 0 || ms > 30 * 60_000L) return
        val ahora = System.currentTimeMillis()
        tramos.addLast(ahora to ms)
        while (tramos.isNotEmpty() && ahora - tramos.first().first > VENTANA_MS) tramos.removeFirst()
        sumar("caminado_ms", ms)
        toque()
    }

    fun truco() { sumar("trucos", 1); toque() }
    fun conexion() { sumar("conexiones", 1); toque() }
    fun toque() { ultimaInteraccion = System.currentTimeMillis(); if (dormido) dormido = false }

    /** Minutos caminados en los últimos 20 min. */
    @Synchronized fun recienteMin(): Float {
        val ahora = System.currentTimeMillis()
        return tramos.filter { ahora - it.first <= VENTANA_MS }.sumOf { it.second } / 60_000f
    }

    /** true una sola vez cada 20 min cuando ya caminó de más. */
    fun pedirDescanso(): Boolean {
        val ahora = System.currentTimeMillis()
        if (recienteMin() * 60_000 < LIMITE_MS || ahora - descansoAvisado < VENTANA_MS) return false
        descansoAvisado = ahora
        return true
    }

    fun record(clave: String) = prefs?.getLong(clave, 0) ?: 0
    /** Guarda un récord de tiempo (menor es mejor). Devuelve true si es nuevo récord. */
    fun nuevoRecord(clave: String, ms: Long): Boolean {
        val r = record(clave)
        if (r != 0L && ms >= r) return false
        prefs?.edit()?.putLong(clave, ms)?.apply()
        return true
    }

    enum class Animo(val nombre: String, val r: Int, val g: Int, val b: Int) {
        CONTENTO("contento", 0, 255, 70),
        TRANQUILO("tranquilo", 0, 170, 255),
        ABURRIDO("aburrido", 30, 30, 140),
        CANSADO("cansado", 255, 70, 0),
        DORMIDO("dormido", 0, 0, 0),
    }

    fun animo(): Animo {
        val sin = System.currentTimeMillis() - ultimaInteraccion
        return when {
            dormido -> Animo.DORMIDO
            Bateria.nivel == Bateria.Nivel.BAJA || Bateria.nivel == Bateria.Nivel.CRITICA -> Animo.CANSADO
            sin < 60_000 -> Animo.CONTENTO
            sin < 5 * 60_000 -> Animo.TRANQUILO
            else -> Animo.ABURRIDO
        }
    }
}
