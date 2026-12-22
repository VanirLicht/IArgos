package mx.mexinlabs.mechdogvision

import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min

/**
 * Un objeto seguido entre cuadros.
 * - La caja se suaviza (no salta).
 * - La clase se decide por votos acumulados (no cambia de "silla" a "sofá" en un cuadro).
 * - Si el detector lo pierde unos cuadros, se mantiene con su última velocidad.
 */
class Pista(val id: Int, caja: RectF, clase: Int, score: Float) {
    val caja = RectF(caja)
    private val votos = FloatArray(80).also { it[clase] = score }
    var score = score; private set
    var aciertos = 1; private set
    var perdidos = 0; private set
    private var vx = 0f
    private var vy = 0f

    val clase: Int get() = votos.indices.maxByOrNull { votos[it] } ?: 0
    /** Ya se vio en varios cuadros (o con mucha confianza): se muestra y se puede usar. */
    val confirmada: Boolean get() = aciertos >= 3 || score >= 0.6f
    val visible: Boolean get() = perdidos == 0

    fun actualizar(d: Deteccion) {
        val a = 0.55f // cuánto pesa la medición nueva frente a la anterior
        val cx0 = caja.centerX(); val cy0 = caja.centerY()
        caja.set(
            caja.left + a * (d.caja.left - caja.left),
            caja.top + a * (d.caja.top - caja.top),
            caja.right + a * (d.caja.right - caja.right),
            caja.bottom + a * (d.caja.bottom - caja.bottom),
        )
        vx = 0.5f * vx + 0.5f * (caja.centerX() - cx0)
        vy = 0.5f * vy + 0.5f * (caja.centerY() - cy0)
        for (i in votos.indices) votos[i] *= 0.85f
        votos[d.clase] += d.score
        score = 0.6f * score + 0.4f * d.score
        aciertos++
        perdidos = 0
    }

    fun perder() {
        perdidos++
        caja.offset(vx, vy)
        vx *= 0.7f; vy *= 0.7f
        score *= 0.9f
    }
}

/**
 * Rastreador por superposición (IoU), sin importar la clase, con histéresis:
 * para NACER una pista se pide confianza alta; para MANTENERLA basta una detección débil.
 */
class Rastreador(
    private val umbralNacer: Float = 0.40f,
    private val umbralIou: Float = 0.25f,
    private val maxPerdidos: Int = 10, // ~1 s a 10 FPS
) {
    private val pistas = ArrayList<Pista>()
    private var siguienteId = 1

    fun actualizar(dets: List<Deteccion>): List<Pista> {
        val libres = dets.sortedByDescending { it.score }.toMutableList()
        val usadas = HashSet<Pista>()
        // Emparejamiento voraz: el par con mayor IoU primero.
        val pares = ArrayList<Triple<Float, Pista, Deteccion>>()
        for (p in pistas) for (d in libres) {
            val v = iou(p.caja, d.caja)
            if (v >= umbralIou) pares.add(Triple(v, p, d))
        }
        pares.sortByDescending { it.first }
        val asignadas = HashSet<Deteccion>()
        for ((_, p, d) in pares) {
            if (p in usadas || d in asignadas) continue
            p.actualizar(d); usadas += p; asignadas += d
        }
        for (p in pistas) if (p !in usadas) p.perder()
        pistas.removeAll { it.perdidos > maxPerdidos }

        // Detecciones sin pista: nacen solo si son fuertes y no son un duplicado de algo ya seguido.
        for (d in libres) {
            if (d in asignadas || d.score < umbralNacer) continue
            if (pistas.any { iou(it.caja, d.caja) > 0.5f }) continue
            pistas += Pista(siguienteId++, d.caja, d.clase, d.score)
        }
        return pistas.filter { it.confirmada }
    }

    fun buscar(id: Int): Pista? = pistas.firstOrNull { it.id == id && it.confirmada }

    fun reiniciar() { pistas.clear() }

    companion object {
        fun iou(a: RectF, b: RectF): Float {
            val iw = min(a.right, b.right) - max(a.left, b.left)
            val ih = min(a.bottom, b.bottom) - max(a.top, b.top)
            if (iw <= 0 || ih <= 0) return 0f
            val inter = iw * ih
            return inter / (a.width() * a.height() + b.width() * b.height() - inter)
        }
    }
}
