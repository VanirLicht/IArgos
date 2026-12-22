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

    /** Fondo de pantalla: grafito con degradado. */
    fun fondoPantalla(): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(0x1E, 0x21, 0x26), Color.rgb(0x0D, 0x0E, 0x10)))

    /** Placa metálica (tarjetas): degradado grafito con filo de acero. */
    fun placa(c: Context, radio: Int = 14, filo: Int = ACERO_OSC): Drawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(GRAFITO_CLARO, NEGRO)).apply {
            cornerRadius = dp(c, radio).toFloat(); setStroke(dp(c, 1), filo)
        }

    private fun degradado(c: Context, arriba: Int, abajo: Int, filo: Int, radio: Int) =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(arriba, abajo)).apply {
            cornerRadius = dp(c, radio).toFloat(); setStroke(dp(c, 1), filo)
        }

    /** Fondo de botón con brillo arriba (reflejo metálico) y versión presionada. */
    fun fondoBoton(c: Context, estilo: Estilo, radio: Int = 12): Drawable {
        val (a, b, filo) = estilo.colores
        val normal = LayerDrawable(arrayOf(
            degradado(c, a, b, filo, radio),
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.argb(55, 255, 255, 255), Color.TRANSPARENT)).apply {
                cornerRadius = dp(c, radio).toFloat()
            })).apply { setLayerInset(1, dp(c, 2), dp(c, 2), dp(c, 2), dp(c, 18)) }
        val presionado = degradado(c, b, a, AMARILLO, radio)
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

    /** Título de sección con la barrita amarilla a la izquierda. */
    fun titulo(c: Context, t: String) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(c, 2), dp(c, 20), dp(c, 2), dp(c, 8))
        addView(android.view.View(c).apply {
            background = GradientDrawable().apply { setColor(AMARILLO); cornerRadius = dp(c, 2).toFloat() }
        }, LinearLayout.LayoutParams(dp(c, 4), dp(c, 18)).apply { rightMargin = dp(c, 10) })
        addView(TextView(c).apply {
            text = t.uppercase()
            setTextColor(ACERO)
            letterSpacing = 0.12f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = TITULO
        })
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
