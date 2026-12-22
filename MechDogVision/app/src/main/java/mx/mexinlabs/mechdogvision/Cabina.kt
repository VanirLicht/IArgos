package mx.mexinlabs.mechdogvision

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/*
 * "Cabina" de IArgos: piezas de interfaz dibujadas a mano con el estilo de una consola industrial
 * (paneles con esquinas cortadas, franjas de peligro, telemetría en letra de máquina) y con personalidad
 * (la cabeza del perro parpadea, mira hacia donde lo manejas y cambia con su ánimo).
 */

private fun Context.px(v: Float) = v * resources.displayMetrics.density
private val MONO: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

/** Contorno con las esquinas superior izquierda e inferior derecha cortadas en diagonal. */
fun caminoChaflan(r: RectF, corte: Float, p: Path = Path()): Path = p.apply {
    reset()
    moveTo(r.left + corte, r.top); lineTo(r.right, r.top); lineTo(r.right, r.bottom - corte)
    lineTo(r.right - corte, r.bottom); lineTo(r.left, r.bottom); lineTo(r.left, r.top + corte); close()
}

/** Panel o botón metálico con esquinas cortadas, reflejo arriba y (opcional) escuadras de acento. */
class Chaflan(
    private val arriba: Int, private val abajo: Int, private val filo: Int,
    private val corte: Float, private val grosor: Float,
    private val brillo: Boolean = true, private val acento: Int? = null, private val grosorAcento: Float = grosor * 2,
) : Drawable() {
    private val relleno = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borde = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val luz = Paint(Paint.ANTI_ALIAS_FLAG)
    private val camino = Path()
    private val r = RectF()

    override fun draw(c: Canvas) {
        val b = bounds
        r.set(b.left + grosor / 2, b.top + grosor / 2, b.right - grosor / 2, b.bottom - grosor / 2)
        caminoChaflan(r, corte, camino)
        relleno.shader = LinearGradient(0f, r.top, 0f, r.bottom, arriba, abajo, Shader.TileMode.CLAMP)
        c.drawPath(camino, relleno)
        if (brillo) {
            luz.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * 0.5f, Color.argb(60, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.save(); c.clipPath(camino); c.drawRect(r.left, r.top, r.right, r.top + r.height() * 0.5f, luz); c.restore()
        }
        borde.color = filo; borde.strokeWidth = grosor
        c.drawPath(camino, borde)
        acento?.let { a ->
            // escuadras en las dos esquinas sin cortar, como marcas de una consola
            borde.color = a; borde.strokeWidth = grosorAcento
            val l = min(corte * 1.6f, min(r.width(), r.height()) / 3)
            c.drawLine(r.right - l, r.top, r.right, r.top, borde); c.drawLine(r.right, r.top, r.right, r.top + l, borde)
            c.drawLine(r.left, r.bottom - l, r.left, r.bottom, borde); c.drawLine(r.left, r.bottom, r.left + l, r.bottom, borde)
        }
    }

    override fun setAlpha(a: Int) { relleno.alpha = a }
    override fun setColorFilter(cf: ColorFilter?) { relleno.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Franjas diagonales amarillo/negro de peligro. */
class Franjas(private val a: Int = Tema.AMARILLO, private val b: Int = Tema.NEGRO, private val ancho: Float = 14f) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        val r = bounds
        c.save(); c.clipRect(r)
        p.color = b; c.drawRect(r, p)
        p.color = a
        val path = Path()
        var x = r.left - r.height().toFloat()
        while (x < r.right) {
            path.reset()
            path.moveTo(x, r.bottom.toFloat()); path.lineTo(x + ancho, r.bottom.toFloat())
            path.lineTo(x + ancho + r.height(), r.top.toFloat()); path.lineTo(x + r.height(), r.top.toFloat()); path.close()
            c.drawPath(path, p)
            x += ancho * 2
        }
        c.restore()
    }
    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
}

/** Fondo de pantalla: grafito profundo, retícula tenue de plano técnico y un resplandor azul arriba. */
class FondoHud(private val paso: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        val r = bounds
        p.shader = LinearGradient(0f, 0f, 0f, r.height().toFloat(), Color.rgb(0x1A, 0x1D, 0x22), Color.rgb(0x0A, 0x0B, 0x0D), Shader.TileMode.CLAMP)
        c.drawRect(r, p); p.shader = null
        p.color = Color.argb(14, 0xB9, 0xBE, 0xC4); p.strokeWidth = 1f
        var x = 0f; while (x < r.width()) { c.drawLine(x, 0f, x, r.height().toFloat(), p); x += paso }
        var y = 0f; while (y < r.height()) { c.drawLine(0f, y, r.width().toFloat(), y, p); y += paso }
        p.shader = RadialGradient(r.width() * 0.75f, 0f, r.width() * 0.9f, Color.argb(40, 0x2F, 0x7B, 0xFF), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(r, p); p.shader = null
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
}

/**
 * La cabeza de IArgos, viva: parpadea, mira a su alrededor o hacia donde lo manejas, entrecierra los ojos
 * de gusto si la tocas, duerme, y sus ojos toman el color de su ánimo. Las ondas de radar laten al buscarlo.
 */
class CaraIArgos(c: Context) : View(c) {
    enum class Modo { APAGADO, BUSCANDO, DESPIERTO, DORMIDO }
    var modo = Modo.APAGADO
    var colorOjos = Tema.AZUL
    var alTocar: (() -> Unit)? = null

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trazo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val brilloOjo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val camino = Path()
    private var miraX = 0f; private var miraY = 0f          // a dónde mira (-1..1)
    private var objX = 0f; private var objY = 0f
    private var siguienteVistazo = 0L
    private var dirigido = false
    private var parpadeoT = 0L; private var siguienteParpadeo = 0L
    private var felizHasta = 0L

    /** Mira hacia la dirección de marcha del firmware (0 = libre, mira a su alrededor). */
    fun mirar(dir: Int) {
        dirigido = dir != 0
        val (x, y) = when (dir) {
            3 -> 0f to -0.6f; 2 -> 0.6f to -0.5f; 4 -> -0.6f to -0.5f; 1 -> 1f to 0f; 5 -> -1f to 0f
            7 -> 0f to 0.8f; 6 -> -0.6f to 0.7f; 8 -> 0.6f to 0.7f; else -> 0f to 0f
        }
        objX = x; objY = y
    }

    fun feliz(ms: Long = 1600) { felizHasta = SystemClock.uptimeMillis() + ms; invalidate() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) { feliz(); alTocar?.invoke(); performClick() }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }

    /** Polígono en coordenadas del logo (200×200), escalado a la vista. */
    private fun poli(c: Canvas, pt: FloatArray, pintura: Paint, ox: Float, oy: Float, u: Float) {
        camino.reset()
        camino.moveTo(ox + (pt[0] - 100) * u, oy + pt[1] * u)
        var i = 2
        while (i < pt.size) { camino.lineTo(ox + (pt[i] - 100) * u, oy + pt[i + 1] * u); i += 2 }
        camino.close(); c.drawPath(camino, pintura)
    }

    override fun onDraw(c: Canvas) {
        val ahora = SystemClock.uptimeMillis()
        val w = width.toFloat(); val h = height.toFloat()
        val s = min(w, h)
        val u = s / 204f
        val cx = w / 2; val oy = (h - s) / 2 + 0f
        // movimiento del ojo: suave hacia el objetivo; si nadie lo maneja, vistazos al azar
        if (!dirigido && modo == Modo.DESPIERTO && ahora > siguienteVistazo) {
            objX = Random.nextFloat() * 1.4f - 0.7f; objY = Random.nextFloat() * 0.8f - 0.4f
            if (Random.nextInt(3) == 0) { objX = 0f; objY = 0f }
            siguienteVistazo = ahora + Random.nextLong(1200, 3500)
        }
        miraX += (objX - miraX) * 0.18f; miraY += (objY - miraY) * 0.18f
        if (ahora > siguienteParpadeo) { parpadeoT = ahora; siguienteParpadeo = ahora + Random.nextLong(2200, 5500) }
        val fase = (ahora - parpadeoT) / 160f
        val abierto = if (fase < 1f) Math.abs(1f - fase * 2f).coerceIn(0.1f, 1f) else 1f
        val colorOjo = if (modo == Modo.APAGADO) Tema.ACERO_OSC else colorOjos

        // anillo hexagonal de mira: gira buscando, quieto despierto
        val alfaAnillo = when (modo) {
            Modo.BUSCANDO -> (120 + 100 * sin(ahora / 300.0)).toInt(); Modo.DESPIERTO -> 200; else -> 80
        }
        val giroAnillo = if (modo == Modo.BUSCANDO) (ahora % 6000) / 6000f * 60f else 0f
        trazo.strokeCap = Paint.Cap.SQUARE; trazo.strokeWidth = 3 * u
        trazo.color = Color.argb(alfaAnillo, Color.red(Tema.ACERO), Color.green(Tema.ACERO), Color.blue(Tema.ACERO))
        p.color = if (modo == Modo.DESPIERTO) Color.argb(alfaAnillo, Color.red(colorOjo), Color.green(colorOjo), Color.blue(colorOjo)) else trazo.color
        val hx = FloatArray(12)
        for (k in 0..5) {
            val a = Math.toRadians((-90.0 + k * 60 + giroAnillo))
            hx[k * 2] = cx + (94 * u * kotlin.math.cos(a)).toFloat(); hx[k * 2 + 1] = oy + 104 * u + (94 * u * sin(a)).toFloat()
        }
        for (k in 0..5) {
            val x1 = hx[k * 2]; val y1 = hx[k * 2 + 1]; val x2 = hx[(k + 1) % 6 * 2]; val y2 = hx[(k + 1) % 6 * 2 + 1]
            c.drawLine(x1 + (x2 - x1) * 0.16f, y1 + (y2 - y1) * 0.16f, x1 + (x2 - x1) * 0.84f, y1 + (y2 - y1) * 0.84f, trazo)
            c.save(); c.rotate(45f, x1, y1); c.drawRect(x1 - 3 * u, y1 - 3 * u, x1 + 3 * u, y1 + 3 * u, p); c.restore()
        }
        trazo.strokeCap = Paint.Cap.ROUND

        // orejas en cuchilla
        trazo.color = Tema.NEGRO; trazo.strokeWidth = 3 * u; trazo.strokeJoin = Paint.Join.ROUND
        p.shader = LinearGradient(0f, oy + 22 * u, 0f, oy + 174 * u, Tema.AMARILLO_CLARO, Tema.AMARILLO_OSC, Shader.TileMode.CLAMP)
        for (o in arrayOf(OREJA_I, OREJA_D, CABEZA)) { poli(c, o, p, cx, oy, u); c.drawPath(camino, trazo) }
        p.shader = null
        p.color = Tema.GRAFITO
        poli(c, floatArrayOf(54f, 80f, 46f, 40f, 74f, 64f), p, cx, oy, u); poli(c, floatArrayOf(146f, 80f, 154f, 40f, 126f, 64f), p, cx, oy, u)
        // facetas
        p.color = Color.argb(140, 0xFF, 0xE0, 0x7A); poli(c, floatArrayOf(62f, 60f, 138f, 60f, 122f, 88f, 78f, 88f), p, cx, oy, u)
        p.color = Color.argb(110, 0x8A, 0x62, 0x00); poli(c, floatArrayOf(38f, 98f, 52f, 148f, 80f, 174f, 86f, 138f, 56f, 118f), p, cx, oy, u)
        p.color = Color.argb(70, 0x8A, 0x62, 0x00); poli(c, floatArrayOf(162f, 98f, 148f, 148f, 120f, 174f, 114f, 138f, 144f, 118f), p, cx, oy, u)
        p.color = Tema.GRAFITO; poli(c, floatArrayOf(86f, 140f, 114f, 140f, 120f, 174f, 80f, 174f), p, cx, oy, u)
        trazo.strokeWidth = 2 * u; c.drawPath(camino, trazo)
        p.color = Tema.AMARILLO
        c.drawRect(cx - 8 * u, oy + 150 * u, cx + 8 * u, oy + 153 * u, p); c.drawRect(cx - 6 * u, oy + 158 * u, cx + 6 * u, oy + 161 * u, p)
        p.color = Tema.GRAFITO; poli(c, floatArrayOf(94f, 72f, 100f, 64f, 106f, 72f, 100f, 80f), p, cx, oy, u)
        // visor en chevrón
        p.color = Tema.NEGRO; poli(c, VISOR, p, cx, oy, u)
        // línea de luz del visor
        val feliz = ahora < felizHasta
        val alfaLuz = when (modo) { Modo.APAGADO -> 120; Modo.DORMIDO -> (60 + 40 * sin(ahora / 900.0)).toInt(); else -> 230 }
        val col = Color.argb(alfaLuz, Color.red(colorOjo), Color.green(colorOjo), Color.blue(colorOjo))
        brilloOjo.color = col; brilloOjo.style = Paint.Style.STROKE; brilloOjo.strokeWidth = 3.5f * u; brilloOjo.strokeCap = Paint.Cap.SQUARE
        brilloOjo.setShadowLayer(6 * u, 0f, 0f, colorOjo)
        fun yChevron(x: Float) = 124f - kotlin.math.abs(x - 100f) * 0.35f
        c.drawLine(cx - 40 * u, oy + 110 * u, cx, oy + 124 * u, brilloOjo)
        c.drawLine(cx, oy + 124 * u, cx + 40 * u, oy + 110 * u, brilloOjo)
        // el ojo: rombo que recorre el chevrón
        val ex = 100f + miraX * 26f
        val ey = yChevron(ex) + miraY * 3f
        brilloOjo.style = Paint.Style.FILL
        when {
            modo == Modo.DORMIDO -> {}
            feliz -> {   // ojos de gusto: dos chevrones hacia arriba
                brilloOjo.style = Paint.Style.STROKE; brilloOjo.strokeWidth = 4 * u; brilloOjo.color = Color.WHITE
                for (d in arrayOf(-22f, 22f)) {
                    val x0 = cx + d * u; val y0 = oy + (yChevron(100f + d) - 4f) * u
                    c.drawLine(x0 - 8 * u, y0 + 6 * u, x0, y0, brilloOjo); c.drawLine(x0, y0, x0 + 8 * u, y0 + 6 * u, brilloOjo)
                }
            }
            else -> {
                val r = 10f * u; val rv = r * abierto
                val x0 = cx + (ex - 100f) * u; val y0 = oy + ey * u
                brilloOjo.color = Color.argb(230, 0x9C, 0xC2, 0xFF)
                if (modo != Modo.APAGADO) brilloOjo.color = Color.argb(230, (Color.red(colorOjo) + 255) / 2, (Color.green(colorOjo) + 255) / 2, (Color.blue(colorOjo) + 255) / 2)
                camino.reset(); camino.moveTo(x0, y0 - rv); camino.lineTo(x0 + r, y0); camino.lineTo(x0, y0 + rv); camino.lineTo(x0 - r, y0); camino.close()
                c.drawPath(camino, brilloOjo)
                brilloOjo.clearShadowLayer(); brilloOjo.color = Color.WHITE
                val r2 = r * 0.5f; val rv2 = rv * 0.5f
                camino.reset(); camino.moveTo(x0, y0 - rv2); camino.lineTo(x0 + r2, y0); camino.lineTo(x0, y0 + rv2); camino.lineTo(x0 - r2, y0); camino.close()
                c.drawPath(camino, brilloOjo)
            }
        }
        brilloOjo.clearShadowLayer()
        // dormido: zzz
        if (modo == Modo.DORMIDO) {
            p.color = Tema.ACERO_CLARO; p.typeface = MONO
            val k = ((ahora / 600) % 3).toInt()
            for (i in 0..k) { p.textSize = s * (0.08f + i * 0.03f); c.drawText("z", cx + s * (0.33f + i * 0.06f), oy + s * (0.30f - i * 0.09f), p) }
        }
        if (isAttachedToWindow) postInvalidateDelayed(33)
    }

    private companion object {
        val OREJA_I = floatArrayOf(52f, 92f, 38f, 22f, 88f, 66f)
        val OREJA_D = floatArrayOf(148f, 92f, 162f, 22f, 112f, 66f)
        val CABEZA = floatArrayOf(62f, 60f, 138f, 60f, 162f, 98f, 148f, 148f, 120f, 174f, 80f, 174f, 52f, 148f, 38f, 98f)
        val VISOR = floatArrayOf(48f, 100f, 100f, 116f, 152f, 100f, 146f, 122f, 100f, 138f, 54f, 122f)
    }
}

/**
 * Palanca circular para caminar. 8 direcciones del firmware (3 adelante, 2/4 curvas, 1/5 giro cerrado,
 * 6/7/8 reversa). Al soltar regresa al centro y manda alto.
 */
class Palanca(c: Context, private val alCambiar: (Int) -> Unit) : View(c) {
    var dir = 0; private set
    private var kx = 0f; private var ky = 0f   // perilla (-1..1)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trazo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = MONO }
    private val SECTORES = intArrayOf(1, 8, 7, 6, 5, 4, 3, 2)     // empezando a la derecha, en sentido horario
    private val ETIQUETAS = arrayOf("⟳", "↘", "▼", "↙", "⟲", "↖", "▲", "↗")

    override fun onMeasure(wm: Int, hm: Int) {
        val w = MeasureSpec.getSize(wm); setMeasuredDimension(w, w)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val r = width / 2f * 0.78f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                var x = (e.x - width / 2f) / r; var y = (e.y - height / 2f) / r
                val m = hypot(x, y); if (m > 1f) { x /= m; y /= m }
                kx = x; ky = y
                val nuevo = if (m < 0.28f) 0 else {
                    var ang = Math.toDegrees(atan2(y.toDouble(), x.toDouble()))
                    if (ang < 0) ang += 360.0
                    SECTORES[(((ang + 22.5) / 45).toInt()) % 8]
                }
                if (nuevo != dir) { dir = nuevo; alCambiar(nuevo); if (nuevo != 0) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                kx = 0f; ky = 0f
                if (dir != 0) { dir = 0; alCambiar(0) }
                invalidate()
            }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val R = width / 2f * 0.96f
        // base: anillo de acero oscuro con marcas
        p.shader = RadialGradient(cx, cy - R * 0.3f, R * 1.2f, Tema.GRAFITO_CLARO, Tema.NEGRO, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, R, p); p.shader = null
        trazo.color = Tema.ACERO_OSC; trazo.strokeWidth = context.px(1.5f); c.drawCircle(cx, cy, R, trazo)
        trazo.color = Color.argb(80, 0xF2, 0xB7, 0x05); c.drawCircle(cx, cy, R * 0.28f, trazo)
        // sector activo
        if (dir != 0) {
            val i = SECTORES.indexOf(dir)
            p.color = Color.argb(if (dir in 6..8) 90 else 110, 0xF2, 0xB7, 0x05)
            c.drawArc(cx - R, cy - R, cx + R, cy + R, i * 45f - 22.5f, 45f, true, p)
        }
        for (k in 0 until 72) {
            val a = Math.toRadians(k * 5.0)
            val largo = if (k % 9 == 0) 0.1f else 0.045f
            trazo.color = if (k % 9 == 0) Tema.AMARILLO else Color.argb(90, 0xB9, 0xBE, 0xC4)
            trazo.strokeWidth = context.px(if (k % 9 == 0) 2f else 1f)
            c.drawLine(cx + cos(a).toFloat() * R * (0.98f - largo), cy + sin(a).toFloat() * R * (0.98f - largo),
                cx + cos(a).toFloat() * R * 0.98f, cy + sin(a).toFloat() * R * 0.98f, trazo)
        }
        txt.textSize = R * 0.14f
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            txt.color = if (SECTORES[i] == dir) Tema.NEGRO else if (i in 1..3) Tema.ACERO_OSC else Tema.AMARILLO
            c.drawText(ETIQUETAS[i], cx + cos(a).toFloat() * R * 0.72f, cy + sin(a).toFloat() * R * 0.72f + txt.textSize * 0.35f, txt)
        }
        // perilla metálica
        val r = width / 2f * 0.78f
        val px = cx + kx * r * 0.62f; val py = cy + ky * r * 0.62f
        val kr = R * 0.27f
        p.color = Color.argb(120, 0, 0, 0); c.drawCircle(px, py + kr * 0.12f, kr * 1.05f, p)
        p.shader = RadialGradient(px - kr * 0.3f, py - kr * 0.4f, kr * 1.4f, Tema.ACERO_CLARO, Tema.ACERO_OSC, Shader.TileMode.CLAMP)
        c.drawCircle(px, py, kr, p); p.shader = null
        trazo.color = if (dir != 0) Tema.AMARILLO else Tema.AMARILLO_OSC; trazo.strokeWidth = kr * 0.14f
        c.drawCircle(px, py, kr * 0.86f, trazo)
        p.color = Color.argb(70, 0, 0, 0)
        for (k in -1..1) c.drawRoundRect(RectF(px - kr * 0.35f, py + k * kr * 0.22f - kr * 0.05f, px + kr * 0.35f, py + k * kr * 0.22f + kr * 0.05f), kr * 0.05f, kr * 0.05f, p)
    }
}

/** Botón de paro de emergencia: hongo rojo sobre un anillo de franjas de peligro. */
class BotonParo(c: Context, private val accion: () -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Tema.TITULO; color = Color.WHITE }
    private var presionado = false

    override fun onMeasure(wm: Int, hm: Int) { val w = MeasureSpec.getSize(wm); setMeasuredDimension(w, w) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { presionado = true; performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); accion(); invalidate() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { presionado = false; if (e.actionMasked == MotionEvent.ACTION_UP) performClick(); invalidate() }
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val R = width / 2f * 0.97f
        // anillo de franjas
        c.save()
        val anillo = Path().apply { addCircle(cx, cy, R, Path.Direction.CW); addCircle(cx, cy, R * 0.8f, Path.Direction.CCW) }
        c.clipPath(anillo)
        p.color = Tema.NEGRO; c.drawCircle(cx, cy, R, p)
        p.color = Tema.AMARILLO
        for (k in 0 until 16) {
            val a = k * 22.5f
            if (k % 2 == 0) c.drawArc(cx - R, cy - R, cx + R, cy + R, a, 11.25f, true, p)
        }
        c.restore()
        // hongo rojo
        val r = R * 0.74f * if (presionado) 0.95f else 1f
        p.color = Color.argb(140, 0, 0, 0); c.drawCircle(cx, cy + r * 0.08f, r, p)
        p.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.45f, r * 1.5f,
            if (presionado) Color.rgb(0xB0, 0x20, 0x26) else Color.rgb(0xFF, 0x6A, 0x6E), Color.rgb(0x7A, 0x0A, 0x10), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, p); p.shader = null
        p.color = Color.argb(if (presionado) 20 else 60, 255, 255, 255)
        c.drawOval(RectF(cx - r * 0.6f, cy - r * 0.85f, cx + r * 0.6f, cy - r * 0.25f), p)
        txt.textSize = r * 0.42f; txt.letterSpacing = 0.08f
        c.drawText("ALTO", cx, cy + txt.textSize * 0.36f, txt)
    }
}

/** Batería en 6 celdas, con voltaje y porcentaje en letra de máquina. */
class BateriaCeldas(c: Context) : View(c) {
    private var pct: Int? = null; private var mv: Int? = null; private var color = Tema.VERDE
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = MONO }
    fun fijar(mv: Int?, pct: Int?, nivel: Bateria.Nivel) {
        this.mv = mv; this.pct = pct
        color = when (nivel) { Bateria.Nivel.CRITICA -> Tema.ROJO; Bateria.Nivel.BAJA -> Tema.AMARILLO; else -> Tema.VERDE }
        invalidate()
    }
    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val celdas = 6
        val ancho = min(width * 0.42f, h * 3.4f); val alto = h * 0.5f; val y0 = (h - alto) / 2
        val gap = context.px(2f); val cw = (ancho - gap * (celdas - 1)) / celdas
        val llenas = pct?.let { Math.round(it / 100f * celdas) } ?: 0
        val t = SystemClock.uptimeMillis()
        for (i in 0 until celdas) {
            val x = i * (cw + gap)
            p.color = if (i < llenas) color else Color.argb(50, 0xB9, 0xBE, 0xC4)
            if (i == llenas - 1 && color == Tema.ROJO && (t / 400) % 2 == 0L) p.color = Color.argb(90, 0xE5, 0x48, 0x4D)
            c.drawPath(caminoChaflan(RectF(x, y0, x + cw, y0 + alto), cw * 0.3f), p)
        }
        p.color = Tema.ACERO_OSC; c.drawRect(ancho + gap, y0 + alto * 0.3f, ancho + gap * 2.5f, y0 + alto * 0.7f, p)
        txt.color = Tema.TEXTO; txt.textSize = h * 0.42f
        val s = mv?.let { "%.2fV %3d%%".format(it / 1000f, pct ?: 0) } ?: "--.--V ---%"
        c.drawText(s, ancho + gap * 4 + context.px(4f), h / 2 + txt.textSize * 0.36f, txt)
        if (color == Tema.ROJO) postInvalidateDelayed(400)
    }
}

/** Radar del ultrasónico: media luna con escala de 5 cm a 4 m, barrido y el punto de lo que ve. */
class Radar(c: Context) : View(c) {
    private var mm: Int? = null; private var activo = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trazo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = MONO }
    fun fijar(mm: Int?, activo: Boolean) { this.mm = mm; this.activo = activo; invalidate() }

    private fun escala(d: Float) = ((log10(max(d, 50f)) - log10(50f)) / (log10(4000f) - log10(50f))).coerceIn(0f, 1f)

    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val R = min(h * 0.92f, width * 0.32f)
        val cx = R + context.px(2f); val cy = h * 0.96f
        trazo.strokeWidth = context.px(1f)
        for (d in listOf(200f, 500f, 1000f, 4000f)) {
            val r = R * (0.15f + 0.85f * escala(d))
            trazo.color = if (d == 200f) Color.argb(110, 0xE5, 0x48, 0x4D) else Color.argb(60, 0xB9, 0xBE, 0xC4)
            c.drawArc(cx - r, cy - r, cx + r, cy + r, 180f, 180f, false, trazo)
        }
        trazo.color = Color.argb(60, 0xB9, 0xBE, 0xC4)
        c.drawLine(cx - R, cy, cx + R, cy, trazo)
        val d = mm
        val col = when { d == null -> Tema.ACERO_OSC; d < 200 -> Tema.ROJO; d < 500 -> Tema.AMARILLO; else -> Tema.VERDE }
        if (activo) {
            val a = ((SystemClock.uptimeMillis() / 8) % 180).toFloat()
            p.shader = null; p.color = Color.argb(40, Color.red(col), Color.green(col), Color.blue(col))
            c.drawArc(cx - R, cy - R, cx + R, cy + R, 180f + a - 20f, 20f, true, p)
            postInvalidateDelayed(40)
        }
        if (d != null) {
            val r = R * (0.15f + 0.85f * escala(d.toFloat()))
            p.color = col; p.maskFilter = BlurMaskFilter(context.px(4f), BlurMaskFilter.Blur.SOLID)
            c.drawCircle(cx, cy - r, context.px(4.5f), p); p.maskFilter = null
            trazo.color = col; trazo.strokeWidth = context.px(2f)
            c.drawArc(cx - r, cy - r, cx + r, cy + r, 250f, 40f, false, trazo)
        }
        txt.color = col; txt.textSize = h * 0.34f
        val s = when { !activo -> "SONAR --"; d == null -> "LIBRE"; d >= 1000 -> "%.2f m".format(d / 1000f); else -> "%d cm".format(d / 10) }
        c.drawText(s, cx + R + context.px(10f), cy - h * 0.12f, txt)
        txt.color = Tema.TEXTO_SUAVE; txt.textSize = h * 0.2f
        c.drawText("ULTRASÓNICO", cx + R + context.px(10f), cy - h * 0.12f - h * 0.38f, txt)
    }
}

/** Para que el texto de un panel tenga el filo de franjas a la izquierda (avisos). */
class AvisoFranjas(private val fondo: Int, private val franjaAncho: Float) : Drawable() {
    private val franjas = Franjas(ancho = franjaAncho / 2.2f)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        val b = bounds
        p.color = fondo
        c.drawPath(caminoChaflan(RectF(b), franjaAncho * 0.8f), p)
        franjas.bounds = Rect(b.left, b.top, b.left + franjaAncho.toInt(), b.bottom)
        c.save(); c.clipPath(caminoChaflan(RectF(b), franjaAncho * 0.8f)); franjas.draw(c); c.restore()
    }
    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
