package mx.mexinlabs.mechdogvision

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Cara de IArgos estilo pantalla de robot: fondo azul-morado con ondas y estrellas, panel oscuro y
 * ojos de cuadro redondeado cian que brillan (franja de abajo más clara). Las expresiones se hacen con la forma
 * y los cortes de los ojos. Mientras habla aparece una boquita de luz que se mueve.
 * Se dibuja derecha aunque el teléfono vaya acostado.
 */
class Cara(ctx: Context) : View(ctx) {
    enum class Animo {
        NORMAL, FELIZ, TRISTE, DORMIDO, ENOJADO, SORPRESA,
        SOSPECHA, TIERNO, ENAMORADO, FASTIDIO, RISA, GATO, CANSADO, MAREADO, LLORA, GUINO, PENSANDO, ATENTO,
        ILUSION, EN_BLANCO, ASUSTADO,
        CANTANDO,  // ojos cerrados sintiendo la canción, boca al ritmo de la voz
        ESTRELLAS, // ojos de estrella
        DUDA,      // un ojo más chico y "?"
        VERGUENZA, // mira abajo, rubor fuerte
        NERVIOSO,  // gotita de sudor, ojos chiquitos que tiemblan
        ORGULLOSO, // ojos ‿ de satisfecho
    }

    companion object {
        @Volatile private var animoTemporal = Animo.NORMAL
        @Volatile private var hasta = 0L
        fun animo(a: Animo, ms: Long) { animoTemporal = a; hasta = System.currentTimeMillis() + ms }
        @Volatile var giro = 0
    }

    // ---------- Colores ----------
    private val cian = Color.rgb(70, 235, 255)
    private val cianClaro = Color.rgb(200, 255, 255)
    private val panelColor = Color.rgb(11, 12, 30)
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = panelColor }
    private val marco = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 60, 150); style = Paint.Style.STROKE }
    private val ojo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cian }
    private val trazo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cian; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val rubor = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 180, 90, 255) }
    private val rosa = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 90, 200) }
    private val lila = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(180, 150, 255) }
    private val lagrima = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(120, 170, 255) }
    private val estrella = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val texto = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(150, 170, 255); textAlign = Paint.Align.CENTER }

    // ---------- Fondo (se arma al cambiar de tamaño) ----------
    private var fondoW = 0; private var fondoH = 0
    private val ondas = ArrayList<Pair<Path, Paint>>()
    private val estrellas = ArrayList<FloatArray>() // x, y, fase

    private fun armarFondo(w: Int, h: Int) {
        fondoW = w; fondoH = h
        ondas.clear(); estrellas.clear()
        val tonos = intArrayOf(
            Color.rgb(8, 8, 40), Color.rgb(22, 18, 90), Color.rgb(34, 30, 150), Color.rgb(40, 60, 200),
            Color.rgb(35, 110, 230), Color.rgb(30, 170, 240), Color.rgb(40, 220, 245),
        )
        val n = tonos.size
        for (i in 0 until n) {
            val base = h * (i.toFloat() / n) - h * 0.05f
            val path = Path().apply {
                moveTo(0f, h.toFloat()); lineTo(0f, base)
                var x = 0f
                while (x <= w) {
                    val y = base + sin(x / w * 2 * PI * (1.2 + i * 0.3) + i * 1.7).toFloat() * h * 0.045f +
                        sin(x / w * 2 * PI * 3.1 + i).toFloat() * h * 0.015f
                    lineTo(x, y); x += w / 40f
                }
                lineTo(w.toFloat(), h.toFloat()); close()
            }
            ondas += path to Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tonos[i] }
        }
        val rnd = java.util.Random(7)
        repeat(45) { estrellas += floatArrayOf(rnd.nextFloat() * w, rnd.nextFloat() * h * 0.75f, rnd.nextFloat() * 6.28f) }
    }

    // ---------- Estado ----------
    private var mirar = 0f
    private var mirarY = 0f
    private var proximoParpadeo = System.currentTimeMillis() + 3000
    private var parpadeoIni = 0L
    private var proximaOcurrencia = System.currentTimeMillis() + 15_000
    private var ocurrencia = Animo.NORMAL
    private var ocurrenciaHasta = 0L

    private fun animoActual(ahora: Long): Animo {
        if (ahora < hasta) return animoTemporal
        val base = when {
            Platica.pensando -> Animo.PENSANDO
            Extras.dormido -> Animo.DORMIDO
            Extras.guardia -> Animo.ENOJADO
            Fiesta.sonando && Ritmo.activo -> caraMusical(ahora)
            Fiesta.bailando || Fiesta.sonando -> if ((ahora / 1500) % 3 == 2L) Animo.RISA else Animo.ILUSION
            Extras.aburrido -> Animo.FASTIDIO
            (Extras.porcentaje() ?: 100) < 25 -> Animo.CANSADO
            Platica.activa -> Animo.ATENTO
            else -> Animo.NORMAL
        }
        if (base != Animo.NORMAL) return base
        if (ahora > proximaOcurrencia) {
            ocurrencia = listOf(Animo.GUINO, Animo.GATO, Animo.SOSPECHA, Animo.TIERNO, Animo.ILUSION, Animo.ENAMORADO, Animo.FELIZ).random()
            ocurrenciaHasta = ahora + 2200
            proximaOcurrencia = ahora + 15_000 + (Math.random() * 25_000).toLong()
        }
        if (ahora < ocurrenciaHasta) return ocurrencia
        return if (Extras.vista?.objetivo != null) Animo.TIERNO else Animo.NORMAL
    }

    private var golpeVisto = 0
    private var caraCancion = Animo.CANTANDO

    /**
     * Con canción: partes suaves -> ojos cerrados cantando; partes fuertes -> cambia cada 4 golpes entre
     * estrellas, risa, ilusión y cantando.
     */
    private fun caraMusical(ahora: Long): Animo {
        if (Ritmo.nivel < 0.35f) return Animo.CANTANDO
        if (Ritmo.golpes != golpeVisto && Ritmo.golpes % 4 == 0) {
            golpeVisto = Ritmo.golpes
            caraCancion = if (Ritmo.agudos > 0.6f) Animo.ESTRELLAS
                else listOf(Animo.CANTANDO, Animo.RISA, Animo.ILUSION, Animo.ESTRELLAS, Animo.CANTANDO, Animo.GUINO).random()
        }
        return caraCancion
    }

    /** Rebote de los ojos en cada golpe (0..1, cae rápido). */
    private fun rebote(ahora: Long): Float {
        if (!(Fiesta.sonando && Ritmo.activo)) return 0f
        val t = (ahora - Ritmo.ultimoGolpe) / 180f
        return if (t in 0f..1f) 1f - t else 0f
    }

    override fun onDraw(c: Canvas) {
        val ahora = System.currentTimeMillis()
        if (width != fondoW || height != fondoH) armarFondo(width, height)
        // Fondo: ondas y estrellas (no se giran: es papel tapiz).
        c.drawColor(Color.rgb(6, 6, 30))
        for ((p, pa) in ondas) c.drawPath(p, pa)
        for (e in estrellas) {
            estrella.alpha = (120 + 135 * sin(ahora / 600.0 + e[2])).toInt().coerceIn(30, 255)
            c.drawCircle(e[0], e[1], 2.2f, estrella)
        }

        c.save()
        c.rotate(giro.toFloat(), width / 2f, height / 2f)
        val horizontal = giro % 180 != 0
        val w = if (horizontal) height.toFloat() else width.toFloat()
        val h = if (horizontal) width.toFloat() else height.toFloat()
        val cx = width / 2f
        val cy = height / 2f

        // Panel oscuro redondeado (la "pantalla" de la cara).
        val pw = minOf(w * 0.9f, h * 1.25f)
        val ph = minOf(h * 0.78f, pw * 0.8f)
        val pr = RectF(cx - pw / 2, cy - ph / 2, cx + pw / 2, cy + ph / 2)
        c.drawRoundRect(pr, ph * 0.22f, ph * 0.22f, panel)
        marco.strokeWidth = ph * 0.02f
        c.drawRoundRect(pr, ph * 0.22f, ph * 0.22f, marco)

        val v = Extras.vista
        val objX = if (v?.objetivo != null) v.errorX * 2f else sin(ahora / 1700.0).toFloat() * 0.6f
        mirar += (objX.coerceIn(-1f, 1f) - mirar) * 0.15f
        if (ahora > proximoParpadeo) { parpadeoIni = ahora; proximoParpadeo = ahora + 2500 + (Math.random() * 3500).toLong() }
        val p = ((ahora - parpadeoIni) / 110f).coerceIn(0f, 2f)
        val abierto = if (p < 1f) 1f - p else (p - 1f).coerceAtMost(1f)

        val a = animoActual(ahora)
        val objY = when (a) { Animo.PENSANDO -> -0.8f; Animo.TRISTE, Animo.LLORA, Animo.FASTIDIO, Animo.VERGUENZA -> 0.5f; else -> 0f }
        mirarY += (objY - mirarY) * 0.15f

        val ew = ph * 0.30f
        val eh = ph * 0.30f
        val sep = pw * 0.2f
        val ox = mirar * pw * 0.06f
        val rb = rebote(ahora)
        val oy = mirarY * ph * 0.08f - ph * 0.04f - rb * ph * 0.05f
        trazo.strokeWidth = ew * 0.16f

        if (a == Animo.VERGUENZA) { rubor.alpha = 200 } else rubor.alpha = 110
        if (a in setOf(Animo.TIERNO, Animo.ENAMORADO, Animo.RISA, Animo.FELIZ, Animo.ILUSION, Animo.GUINO, Animo.CANTANDO, Animo.VERGUENZA, Animo.ORGULLOSO))
            for (l in listOf(-1f, 1f)) c.drawOval(RectF(cx + l * sep * 1.35f + ox - ew * 0.35f, cy + eh * 0.45f + oy,
                cx + l * sep * 1.35f + ox + ew * 0.35f, cy + eh * 0.68f + oy), rubor)

        for (l in listOf(-1f, 1f)) dibujarOjo(c, a, l, cx + l * sep + ox, cy + oy, ew, eh, abierto, ahora)
        dibujarBoca(c, a, cx + ox, cy + eh * 0.85f + oy, ew, ahora)
        adornos(c, a, pr, ahora)

        texto.textSize = h * 0.035f
        val bat = Extras.porcentaje()?.let { "batería $it%" } ?: ""
        val oido = if (Voz.escuchar) Voz.oido_texto else "mic apagado"
        c.drawText(listOf(bat, oido).filter { it.isNotEmpty() }.joinToString("  ·  "), cx, pr.bottom + h * 0.06f, texto)
        c.restore()
        postInvalidateOnAnimation()
    }

    // ---------------- Ojos ----------------

    /** Cuadro redondeado brillante con franja de abajo más clara. */
    private fun cuadro(c: Canvas, r: RectF, color: Int = cian) {
        val rad = minOf(r.width(), r.height()) * 0.32f
        halo.color = color
        for ((k, al) in listOf(0.16f to 28, 0.08f to 50)) {
            halo.alpha = al
            val g = r.width() * k
            c.drawRoundRect(RectF(r.left - g, r.top - g, r.right + g, r.bottom + g), rad + g, rad + g, halo)
        }
        ojo.shader = LinearGradient(0f, r.top, 0f, r.bottom,
            intArrayOf(color, color, if (color == cian) cianClaro else Color.WHITE, if (color == cian) cianClaro else Color.WHITE),
            floatArrayOf(0f, 0.66f, 0.68f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, ojo)
        ojo.shader = null
    }

    /** Tapa con el color del panel lo que queda arriba de una línea (párpados triste/enojado/sospecha). */
    private fun tapar(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, alto: Float) {
        c.drawPath(Path().apply {
            moveTo(x0, y0); lineTo(x1, y1); lineTo(x1, y1 - alto); lineTo(x0, y0 - alto); close()
        }, panel)
    }

    private fun caja(ex: Float, ey: Float, ew: Float, eh: Float, ab: Float = 1f): RectF {
        val alto = eh * ab.coerceAtLeast(0.08f)
        return RectF(ex - ew / 2, ey - alto / 2, ex + ew / 2, ey + alto / 2)
    }

    private fun dibujarOjo(c: Canvas, a: Animo, l: Float, ex: Float, ey: Float, ew: Float, eh: Float, abierto: Float, ahora: Long) {
        trazo.color = cian
        when (a) {
            Animo.NORMAL -> cuadro(c, caja(ex, ey, ew, eh, abierto))
            Animo.TIERNO -> cuadro(c, caja(ex, ey, ew * 0.95f, eh * 1.12f, abierto))
            Animo.ATENTO -> cuadro(c, caja(ex, ey, ew * 1.12f, eh * 1.12f, abierto))
            Animo.SORPRESA -> cuadro(c, caja(ex, ey - eh * 0.05f, ew * 1.2f, eh * 1.3f))
            Animo.ASUSTADO -> cuadro(c, caja(ex + sin(ahora / 40.0).toFloat() * ew * 0.03f, ey, ew * 0.55f, eh * 0.65f))
            Animo.EN_BLANCO -> {
                trazo.strokeWidth = ew * 0.08f
                val r = caja(ex, ey, ew, eh, abierto)
                c.drawRoundRect(r, ew * 0.3f, ew * 0.3f, trazo)
                trazo.strokeWidth = ew * 0.16f
            }
            Animo.FELIZ, Animo.ILUSION -> arco(c, ex, ey + eh * 0.15f, ew * 0.95f, eh * 0.55f, true)
            Animo.DORMIDO -> { trazo.strokeWidth = ew * 0.12f; c.drawLine(ex - ew * 0.4f, ey + eh * 0.2f, ex + ew * 0.4f, ey + eh * 0.2f, trazo); trazo.strokeWidth = ew * 0.16f }
            Animo.RISA -> {
                val punta = ex - l * ew * 0.25f; val atras = ex + l * ew * 0.4f
                c.drawLine(atras, ey - eh * 0.35f, punta, ey, trazo); c.drawLine(punta, ey, atras, ey + eh * 0.35f, trazo)
            }
            Animo.GATO -> {
                c.drawLine(ex - ew * 0.42f, ey + eh * 0.2f, ex, ey - eh * 0.25f, trazo)
                c.drawLine(ex, ey - eh * 0.25f, ex + ew * 0.42f, ey + eh * 0.2f, trazo)
            }
            Animo.GUINO -> if (l < 0) arco(c, ex, ey + eh * 0.15f, ew * 0.95f, eh * 0.5f, true) else cuadro(c, caja(ex, ey, ew, eh, abierto))
            Animo.SOSPECHA, Animo.CANSADO -> {
                // medio cerrado con el párpado recto
                cuadro(c, caja(ex, ey + eh * 0.22f, ew, eh * 0.5f, abierto.coerceAtLeast(0.4f)))
            }
            Animo.FASTIDIO -> {
                val r = caja(ex, ey + eh * 0.2f, ew, eh * 0.6f, abierto.coerceAtLeast(0.4f))
                cuadro(c, r)
                tapar(c, r.left - 5, r.top + r.height() * 0.45f, r.right + 5, r.top + r.height() * 0.45f, eh)
            }
            Animo.TRISTE, Animo.LLORA -> {
                val r = caja(ex, ey + eh * 0.1f, ew, eh * 0.85f, abierto)
                cuadro(c, r)
                // corte inclinado: bajo hacia afuera
                tapar(c, ex - l * ew * 0.7f, r.top + r.height() * 0.05f, ex + l * ew * 0.7f, r.top + r.height() * 0.5f, eh)
                if (a == Animo.LLORA) {
                    val t = ((ahora + if (l < 0) 0 else 600) % 1400) / 1400f
                    val ty = r.bottom + t * eh * 0.7f
                    val tx = ex + l * ew * 0.3f
                    lagrima.alpha = (255 * (1f - t)).toInt()
                    c.drawCircle(tx, ty, ew * 0.1f, lagrima)
                    c.drawPath(Path().apply { moveTo(tx - ew * 0.09f, ty); lineTo(tx, ty - ew * 0.2f); lineTo(tx + ew * 0.09f, ty); close() }, lagrima)
                }
            }
            Animo.ENOJADO -> {
                val r = caja(ex, ey + eh * 0.05f, ew, eh * 0.9f, abierto)
                cuadro(c, r, Color.rgb(170, 120, 255))
                // corte inclinado: bajo hacia la nariz
                tapar(c, ex - l * ew * 0.7f, r.top + r.height() * 0.5f, ex + l * ew * 0.7f, r.top + r.height() * 0.02f, eh)
            }
            Animo.ENAMORADO -> {
                val s = ew * 0.42f * (1f + 0.08f * sin(ahora / 150.0).toFloat())
                halo.color = rosa.color; halo.alpha = 50
                corazon(c, ex, ey, s * 1.25f, halo)
                corazon(c, ex, ey, s, rosa)
            }
            Animo.MAREADO -> espiral(c, ex, ey, ew * 0.48f, ahora, l)
            Animo.PENSANDO -> cuadro(c, caja(ex, ey, ew * 0.9f, eh * 0.9f, abierto))
            Animo.CANTANDO -> arco(c, ex, ey + eh * 0.15f, ew * 0.9f, eh * (0.4f + 0.15f * Ritmo.agudos), true)
            Animo.ORGULLOSO -> arco(c, ex, ey - eh * 0.05f, ew * 0.9f, eh * 0.3f, false)
            Animo.ESTRELLAS -> {
                val s = ew * 0.55f * (1f + 0.12f * sin(ahora / 120.0).toFloat())
                halo.color = cian; halo.alpha = 45
                estrellaForma(c, ex, ey, s * 1.25f, ahora, halo)
                estrellaForma(c, ex, ey, s, ahora, ojo.apply { shader = null; color = cianClaro })
            }
            Animo.DUDA -> cuadro(c, if (l < 0) caja(ex, ey + eh * 0.05f, ew * 0.75f, eh * 0.6f, abierto) else caja(ex, ey - eh * 0.05f, ew * 1.1f, eh * 1.15f, abierto))
            Animo.VERGUENZA -> cuadro(c, caja(ex, ey + eh * 0.1f, ew * 0.85f, eh * 0.75f, abierto))
            Animo.NERVIOSO -> cuadro(c, caja(ex + sin(ahora / 35.0 + l).toFloat() * ew * 0.04f, ey, ew * 0.6f, eh * 0.8f, abierto))
        }
    }

    private fun arco(c: Canvas, ex: Float, ey: Float, ew: Float, alto: Float, arriba: Boolean) {
        val r = RectF(ex - ew * 0.45f, ey - alto, ex + ew * 0.45f, ey + alto)
        halo.color = cian; halo.alpha = 45
        val grueso = trazo.strokeWidth
        trazo.strokeWidth = grueso * 1.8f; trazo.alpha = 50
        if (arriba) c.drawArc(r, 180f, 180f, false, trazo) else c.drawArc(r, 0f, 180f, false, trazo)
        trazo.strokeWidth = grueso; trazo.alpha = 255
        if (arriba) c.drawArc(r, 180f, 180f, false, trazo) else c.drawArc(r, 0f, 180f, false, trazo)
    }

    private fun espiral(c: Canvas, ex: Float, ey: Float, r: Float, ahora: Long, l: Float) {
        val path = Path()
        val g0 = (ahora / 300.0) * l
        for (i in 0..70) {
            val t = i / 70.0
            val ang = g0 + t * 4 * PI
            val x = ex + (cos(ang) * r * t).toFloat(); val y = ey + (sin(ang) * r * t).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val g = trazo.strokeWidth
        trazo.strokeWidth = g * 0.6f
        c.drawPath(path, trazo)
        trazo.strokeWidth = g
    }

    private fun estrellaForma(c: Canvas, x: Float, y: Float, s: Float, ahora: Long, p: Paint) {
        val path = Path()
        val g0 = ahora / 1500.0
        for (i in 0 until 10) {
            val rr = if (i % 2 == 0) s else s * 0.45f
            val ang = g0 + i * PI / 5 - PI / 2
            val px = x + (cos(ang) * rr).toFloat(); val py = y + (sin(ang) * rr).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        c.drawPath(path, p)
    }

    private fun corazon(c: Canvas, x: Float, y: Float, s: Float, p: Paint) {
        c.drawPath(Path().apply {
            moveTo(x, y + s * 0.8f)
            cubicTo(x - s * 1.3f, y - s * 0.1f, x - s * 0.55f, y - s * 1.05f, x, y - s * 0.35f)
            cubicTo(x + s * 0.55f, y - s * 1.05f, x + s * 1.3f, y - s * 0.1f, x, y + s * 0.8f)
            close()
        }, p)
    }

    // ---------------- Boca (solo cuando hace falta) ----------------

    private fun dibujarBoca(c: Canvas, a: Animo, x: Float, y: Float, ew: Float, ahora: Long) {
        val s = ew * 0.22f
        trazo.color = cian
        val g = trazo.strokeWidth
        trazo.strokeWidth = ew * 0.08f
        if (Fiesta.sonando && Ritmo.activo && !Voz.estaHablando && a != Animo.DORMIDO) {
            // Canta: la boca sigue la energía de la voz de la canción.
            val ab = (Ritmo.voces * 1.3f).coerceIn(0.08f, 1f)
            cuadro(c, RectF(x - s * 1.1f, y - s * 0.5f * ab, x + s * 1.1f, y + s * 1.1f * ab + s * 0.15f))
        } else if (Voz.estaHablando && a != Animo.DORMIDO) {
            val ab = 0.2f + 0.8f * abs(sin(ahora / 90.0)).toFloat()
            cuadro(c, RectF(x - s * 1.4f, y - s * 0.35f * ab, x + s * 1.4f, y + s * 0.35f * ab + s * 0.2f))
        } else when (a) {
            Animo.RISA, Animo.FELIZ, Animo.GATO -> c.drawArc(RectF(x - s * 1.3f, y - s, x + s * 1.3f, y + s * 0.9f), 20f, 140f, false, trazo)
            Animo.ORGULLOSO, Animo.VERGUENZA -> c.drawArc(RectF(x - s * 0.8f, y - s * 0.5f, x + s * 0.8f, y + s * 0.5f), 20f, 140f, false, trazo)
            Animo.NERVIOSO -> c.drawPath(Path().apply {
                moveTo(x - s * 1.2f, y); for (i in 1..6) lineTo(x - s * 1.2f + i * s * 0.4f, y + if (i % 2 == 0) 0f else -s * 0.3f)
            }, trazo)
            Animo.DUDA -> c.drawLine(x - s * 0.6f, y + s * 0.1f, x + s * 0.6f, y - s * 0.15f, trazo)
            Animo.TRISTE, Animo.LLORA -> c.drawArc(RectF(x - s, y, x + s, y + s * 1.2f), 200f, 140f, false, trazo)
            Animo.SORPRESA, Animo.ASUSTADO -> c.drawOval(RectF(x - s * 0.5f, y - s * 0.4f, x + s * 0.5f, y + s * 0.8f), trazo)
            Animo.MAREADO -> c.drawPath(Path().apply {
                moveTo(x - s * 1.4f, y); for (i in 1..8) lineTo(x - s * 1.4f + i * s * 0.35f, y + if (i % 2 == 0) 0f else -s * 0.35f)
            }, trazo)
            else -> {}
        }
        trazo.strokeWidth = g
    }

    // ---------------- Adornos ----------------

    private fun adornos(c: Canvas, a: Animo, pr: RectF, ahora: Long) {
        val cx = pr.centerX(); val cy = pr.centerY(); val u = pr.height()
        when (a) {
            Animo.ILUSION, Animo.ENAMORADO -> for ((dx, dy, k) in listOf(Triple(-0.38f, -0.33f, 0), Triple(0.4f, -0.3f, 1), Triple(0.3f, 0.32f, 2))) {
                destello(c, cx + pr.width() * dx, cy + u * dy, u * 0.045f * (0.7f + 0.35f * sin(ahora / 200.0 + k).toFloat()))
            }
            Animo.DUDA -> {
                texto.textSize = u * 0.2f; texto.color = lila.color
                c.drawText("?", cx + pr.width() * 0.38f, cy - u * 0.18f, texto)
                texto.color = Color.rgb(150, 170, 255)
            }
            Animo.NERVIOSO -> { // gotita de sudor
                val x = cx + pr.width() * 0.36f; val y = cy - u * 0.28f + (ahora / 30 % 15)
                c.drawCircle(x, y, u * 0.035f, lagrima.apply { alpha = 220 })
                c.drawPath(Path().apply { moveTo(x - u * 0.033f, y); lineTo(x, y - u * 0.075f); lineTo(x + u * 0.033f, y); close() }, lagrima)
            }
            Animo.CANTANDO -> { // notas musicales que suben
                texto.color = lila.color
                for (k in 0..1) {
                    val t = ((ahora + k * 900) % 1800) / 1800f
                    texto.textSize = u * (0.1f + 0.03f * k); texto.alpha = (255 * (1 - t)).toInt()
                    c.drawText(if (k == 0) "♪" else "♫", cx + pr.width() * (0.3f + 0.08f * k) * (if (k == 0) 1 else -1), cy - u * 0.1f - t * u * 0.3f, texto)
                }
                texto.alpha = 255; texto.color = Color.rgb(150, 170, 255)
            }
            Animo.ASUSTADO -> {
                texto.textSize = u * 0.2f; texto.color = lila.color
                c.drawText("!", cx + pr.width() * 0.38f, cy - u * 0.18f, texto)
                texto.color = Color.rgb(150, 170, 255)
            }
            Animo.ATENTO -> for (l in listOf(-1f, 1f)) {
                val x = cx + l * pr.width() * 0.43f
                trazo.strokeWidth = u * 0.02f; trazo.color = lila.color
                c.drawLine(x, cy - u * 0.04f, x + l * u * 0.05f, cy - u * 0.1f, trazo)
                c.drawLine(x, cy + u * 0.04f, x + l * u * 0.05f, cy + u * 0.1f, trazo)
                trazo.color = cian
            }
            Animo.DORMIDO -> {
                texto.color = lila.color
                texto.textSize = u * 0.12f
                c.drawText("z", cx + pr.width() * 0.3f, cy - u * 0.15f - (ahora / 40 % 20), texto)
                texto.textSize = u * 0.08f
                c.drawText("z", cx + pr.width() * 0.38f, cy - u * 0.3f, texto)
                texto.color = Color.rgb(150, 170, 255)
            }
            Animo.PENSANDO -> for (i in 0..2) if ((ahora / 350) % 4 > i)
                c.drawCircle(cx + pr.width() * (0.28f + i * 0.05f), cy - u * 0.32f, u * 0.018f, lila)
            Animo.ENOJADO -> {
                texto.textSize = u * 0.14f; texto.color = Color.rgb(255, 90, 140)
                c.drawText("#", cx + pr.width() * 0.37f, cy - u * 0.25f, texto)
                texto.color = Color.rgb(150, 170, 255)
            }
            else -> {}
        }
    }

    private fun destello(c: Canvas, x: Float, y: Float, s: Float) {
        c.drawPath(Path().apply {
            moveTo(x, y - s); quadTo(x, y, x + s * 0.6f, y); quadTo(x, y, x, y + s)
            quadTo(x, y, x - s * 0.6f, y); quadTo(x, y, x, y - s); close()
        }, lila)
    }
}
