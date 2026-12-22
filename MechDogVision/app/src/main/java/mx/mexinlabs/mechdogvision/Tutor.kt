package mx.mexinlabs.mechdogvision

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Modo tutor: oscurece la pantalla, ilumina un control y explica qué hace, paso a paso.
 * Los pasos con [Paso.espera] avanzan solos cuando el usuario hace la acción (p. ej. "mover").
 * Toques dentro del hueco iluminado pasan al control de abajo; fuera, se ignoran.
 */
@SuppressLint("ViewConstructor")
class Tutor(
    ctx: Context,
    private val scroll: ScrollView,
    private val pasos: List<Paso>,
    private val alTerminar: (completo: Boolean) -> Unit,
) : FrameLayout(ctx) {

    class Paso(val objetivo: View?, val titulo: String, val texto: String, val espera: String? = null)

    private var i = 0
    private val hueco = RectF()
    private val oscuro = Paint().apply { color = Color.argb(205, 8, 9, 11) }
    private val borrar = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    private val filo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Tema.AMARILLO; strokeWidth = Tema.dp(ctx, 3).toFloat() }
    private val tarjeta: LinearLayout
    private val tituloTxt: TextView
    private val textoTxt: TextView
    private val progreso: TextView
    private val siguiente: android.widget.Button
    private val pista: TextView

    init {
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_HARDWARE, null)
        val d = { v: Int -> Tema.dp(ctx, v) }
        tarjeta = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Tema.placa(ctx, 18, Tema.AMARILLO_OSC)
            setPadding(d(18), d(16), d(18), d(14))
            elevation = d(8).toFloat()
        }
        val cabecera = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        cabecera.addView(ImageView(ctx).apply { setImageResource(R.drawable.emblema_iargos) }, LinearLayout.LayoutParams(d(40), d(40)))
        tituloTxt = Tema.texto(ctx, "", 18f, Tema.AMARILLO, Tema.TITULO).apply { setPadding(d(10), 0, 0, 0) }
        cabecera.addView(tituloTxt, LinearLayout.LayoutParams(0, -2, 1f))
        progreso = Tema.texto(ctx, "", 12f, Tema.TEXTO_SUAVE)
        cabecera.addView(progreso)
        tarjeta.addView(cabecera)
        textoTxt = Tema.texto(ctx, "", 15f).apply { setPadding(0, d(10), 0, d(4)) }
        tarjeta.addView(textoTxt)
        pista = Tema.texto(ctx, "", 13f, Tema.AZUL, Tema.MEDIO).apply { setPadding(0, d(4), 0, d(4)) }
        tarjeta.addView(pista)
        val botones = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, d(10), 0, 0) }
        botones.addView(Tema.boton(ctx, "Omitir tutor", Tema.Estilo.GRAFITO, 14f) { terminar(false) },
            LinearLayout.LayoutParams(0, d(46), 1f).apply { rightMargin = d(8) })
        botones.addView(Tema.boton(ctx, "◀", Tema.Estilo.ACERO, 16f) { if (i > 0) mostrar(i - 1) },
            LinearLayout.LayoutParams(d(52), d(46)).apply { rightMargin = d(8) })
        siguiente = Tema.boton(ctx, "Siguiente ▶", Tema.Estilo.PRINCIPAL, 15f) { avanzar() }
        botones.addView(siguiente, LinearLayout.LayoutParams(0, d(46), 1.2f))
        tarjeta.addView(botones)
        addView(tarjeta, LayoutParams(-1, -2).apply { leftMargin = d(14); rightMargin = d(14) })
        post { mostrar(0) }
    }

    /** Lo llama la pantalla cuando el usuario hace algo ("mover", "alto", "emote", "conectar"...). */
    fun notificar(evento: String) {
        val p = pasos.getOrNull(i) ?: return
        if (p.espera == evento) {
            pista.text = "◆ ¡Muy bien!"
            pista.setTextColor(Tema.VERDE)
            postDelayed({ if (pasos.getOrNull(i) === p) avanzar() }, 900)
        }
    }

    private fun avanzar() { if (i < pasos.size - 1) mostrar(i + 1) else terminar(true) }

    private fun terminar(completo: Boolean) {
        (parent as? android.view.ViewGroup)?.removeView(this)
        alTerminar(completo)
    }

    private fun mostrar(n: Int) {
        i = n
        val p = pasos[n]
        tituloTxt.text = p.titulo
        textoTxt.text = p.texto
        progreso.text = "${n + 1}/${pasos.size}"
        pista.text = if (p.espera != null) "▸ Pruébalo ahora (o toca Siguiente)" else ""
        pista.setTextColor(Tema.AZUL)
        pista.visibility = if (p.espera != null) VISIBLE else GONE
        siguiente.text = if (n == pasos.size - 1) "¡Listo! ◆" else "Siguiente ▶"
        val obj = p.objetivo
        if (obj == null) { hueco.setEmpty(); colocarTarjeta(); invalidate(); return }
        // desplazar para que el control quede visible en el tercio superior
        val y = posicionEnScroll(obj)
        scroll.smoothScrollTo(0, (y - Tema.dp(context, 90)).coerceAtLeast(0))
        postDelayed({ medir(obj) }, 380)
    }

    private fun posicionEnScroll(v: View): Int {
        var y = 0; var a: View? = v
        while (a != null && a !== scroll) { y += a.top; a = a.parent as? View }
        return y
    }

    private fun medir(obj: View) {
        val yo = IntArray(2); getLocationInWindow(yo)
        val el = IntArray(2); obj.getLocationInWindow(el)
        val m = Tema.dp(context, 6).toFloat()
        hueco.set(el[0] - yo[0] - m, el[1] - yo[1] - m, el[0] - yo[0] + obj.width + m, el[1] - yo[1] + obj.height + m)
        colocarTarjeta()
        invalidate()
    }

    private fun colocarTarjeta() {
        val lp = tarjeta.layoutParams as LayoutParams
        if (hueco.isEmpty) {
            lp.gravity = Gravity.CENTER_VERTICAL; lp.topMargin = 0
        } else {
            tarjeta.measure(MeasureSpec.makeMeasureSpec(width - Tema.dp(context, 28), MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED)
            val alto = tarjeta.measuredHeight
            val abajo = height - hueco.bottom
            lp.gravity = Gravity.TOP
            lp.topMargin = if (abajo > alto + Tema.dp(context, 24)) (hueco.bottom + Tema.dp(context, 12)).toInt()
            else (hueco.top - alto - Tema.dp(context, 12)).toInt().coerceAtLeast(Tema.dp(context, 12))
        }
        tarjeta.layoutParams = lp
    }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), oscuro)
        if (!hueco.isEmpty) {
            val r = Tema.dp(context, 14).toFloat()
            c.drawRoundRect(hueco, r, r, borrar)
            c.drawRoundRect(hueco, r, r, filo)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        // dentro del hueco: el toque pasa al control de abajo (para que pueda probarlo)
        return !(!hueco.isEmpty && hueco.contains(e.x, e.y))
    }

    override fun onInterceptTouchEvent(e: MotionEvent) = false
}
