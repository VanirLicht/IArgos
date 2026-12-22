package mx.mexinlabs.mechdogvision

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Estética de IArgos: los colores del MechDog real (amarillo del cuerpo, grafito y acero de las piezas,
 * azul de los LED del ultrasónico) con acabado metálico. Todo en código, como el resto de la interfaz.
 */
object Tema {
    val AMARILLO = Color.rgb(0xF2, 0xB7, 0x05)
    val AMARILLO_CLARO = Color.rgb(0xFF, 0xD5, 0x4A)
    val AMARILLO_OSC = Color.rgb(0xC9, 0x93, 0x00)
    val GRAFITO = Color.rgb(0x24, 0x27, 0x2C)
    val GRAFITO_CLARO = Color.rgb(0x3A, 0x3F, 0x46)
    val NEGRO = Color.rgb(0x11, 0x12, 0x14)
    val ACERO = Color.rgb(0xB9, 0xBE, 0xC4)
    val ACERO_CLARO = Color.rgb(0xF1, 0xF3, 0xF5)
    val ACERO_OSC = Color.rgb(0x6E, 0x74, 0x7C)
    val AZUL = Color.rgb(0x2F, 0x7B, 0xFF)
    val VERDE = Color.rgb(0x3F, 0xB9, 0x50)
    val ROJO = Color.rgb(0xE5, 0x48, 0x4D)
    val TEXTO = Color.rgb(0xE8, 0xEB, 0xEE)
    val TEXTO_SUAVE = Color.rgb(0x9A, 0xA1, 0xAA)

    val TITULO: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    val NORMAL: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val MEDIO: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    val MONO: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    /** Fondo de pantalla: grafito profundo con retícula de plano técnico (estilo consola industrial). */
    fun fondoPantalla(c: Context? = null): Drawable = FondoHud(c?.let { dp(it, 22).toFloat() } ?: 60f)

    /** Placa metálica (tarjetas): esquinas cortadas, filo de acero y escuadras amarillas. */
    fun placa(c: Context, radio: Int = 14, filo: Int = ACERO_OSC): Drawable =
        Chaflan(Color.rgb(0x2C, 0x30, 0x37), Color.rgb(0x13, 0x15, 0x18), filo, dp(c, radio).toFloat(), dp(c, 1).toFloat(),
            brillo = false, acento = AMARILLO, grosorAcento = dp(c, 2).toFloat())

    /** Fondo de botón metálico con esquinas cortadas, reflejo arriba y versión presionada. */
    fun fondoBoton(c: Context, estilo: Estilo, radio: Int = 12): Drawable {
        val (a, b, filo) = estilo.colores
        val corte = dp(c, radio).toFloat() * 0.9f
        val normal = Chaflan(a, b, filo, corte, dp(c, 1).toFloat())
        val presionado = Chaflan(b, a, AMARILLO, corte, dp(c, 2).toFloat(), brillo = false)
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), presionado)
            addState(intArrayOf(), normal)
        }
    }

    enum class Estilo(val colores: Triple<Int, Int, Int>, val texto: Int) {
        PRINCIPAL(Triple(AMARILLO_CLARO, AMARILLO_OSC, NEGRO), NEGRO),
        ACERO(Triple(ACERO_CLARO, ACERO_OSC, NEGRO), NEGRO),
        GRAFITO(Triple(GRAFITO_CLARO, NEGRO, ACERO_OSC), TEXTO),
        AZUL(Triple(Color.rgb(0x5A, 0x98, 0xFF), Color.rgb(0x1A, 0x4F, 0xC0), Color.rgb(0x0B, 0x1E, 0x44)), Color.WHITE),
        PELIGRO(Triple(Color.rgb(0xF0, 0x6A, 0x6E), Color.rgb(0xB3, 0x1E, 0x24), Color.rgb(0x4A, 0x08, 0x0B)), Color.WHITE),
        MOVER(Triple(GRAFITO_CLARO, NEGRO, AMARILLO_OSC), AMARILLO),
    }

    fun boton(c: Context, txt: String, estilo: Estilo, tam: Float = 15f, accion: (android.view.View) -> Unit) = Button(c).apply {
        text = txt
        isAllCaps = false
        setTextColor(estilo.texto)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, tam)
        typeface = MEDIO
        background = fondoBoton(c, estilo)
        stateListAnimator = null
        setPadding(dp(c, 6), dp(c, 4), dp(c, 6), dp(c, 4))
        setOnClickListener(accion)
    }

    /** Título de sección estilo consola: "▰ 01 // CAMINAR ────". Lleva la cuenta de secciones por pantalla. */
    private val cuentas = java.util.WeakHashMap<Context, Int>()
    fun titulo(c: Context, t: String) = LinearLayout(c).apply {
        val n = (cuentas[c] ?: 0) + 1; cuentas[c] = n
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(c, 2), dp(c, 22), dp(c, 2), dp(c, 9))
        addView(android.view.View(c).apply { background = Franjas(ancho = dp(c, 4).toFloat()) },
            LinearLayout.LayoutParams(dp(c, 22), dp(c, 12)).apply { rightMargin = dp(c, 10) })
        addView(TextView(c).apply {
            text = "%02d //".format(n); setTextColor(AMARILLO); typeface = MONO
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(c, 8) })
        addView(TextView(c).apply {
            text = t.uppercase()
            setTextColor(ACERO_CLARO)
            letterSpacing = 0.14f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = TITULO
            maxLines = 1
        })
        addView(android.view.View(c).apply { setBackgroundColor(Color.argb(70, 0xB9, 0xBE, 0xC4)) },
            LinearLayout.LayoutParams(0, dp(c, 1), 1f).apply { leftMargin = dp(c, 10) })
    }

    fun texto(c: Context, t: String, tam: Float = 15f, color: Int = TEXTO, fuente: Typeface = NORMAL) = TextView(c).apply {
        text = t; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, tam); typeface = fuente
        setLineSpacing(0f, 1.15f)
    }

    /**
     * Android 15+ dibuja la app detrás de la barra de estado y la de navegación (edge-to-edge obligatorio):
     * le da a [v] un relleno del tamaño de esas barras y quita la franja blanca de contraste de abajo.
     */
    fun respetarBarras(a: android.app.Activity, v: android.view.View) {
        a.window.statusBarColor = Color.rgb(0x1E, 0x21, 0x26)
        @Suppress("DEPRECATION")
        a.window.navigationBarColor = Color.rgb(0x0D, 0x0E, 0x10)
        if (android.os.Build.VERSION.SDK_INT >= 29) a.window.isNavigationBarContrastEnforced = false
        val base = intArrayOf(v.paddingLeft, v.paddingTop, v.paddingRight, v.paddingBottom)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(v) { vista, ins ->
            val b = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            vista.setPadding(base[0] + b.left, base[1] + b.top, base[2] + b.right, base[3] + b.bottom)
            ins
        }
        androidx.core.view.ViewCompat.requestApplyInsets(v)
    }

    /** Puntito tipo LED (estado de conexión). */
    fun led(c: Context, color: Int): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(color); setStroke(dp(c, 2), Color.argb(90, Color.red(color), Color.green(color), Color.blue(color)))
    }
}
