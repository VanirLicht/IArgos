package mx.mexinlabs.mechdogvision

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlin.random.Random

/**
 * Juegos y extras con el perro: quién maneja, animaciones propias del editor, Simón dice, adivina el truco,
 * congelados, carreras, presentación automática, dormir, medir distancias, color de la luz y estadísticas.
 * Todo usa las órdenes Bluetooth de fábrica (emotes, luz, marcha) salvo las animaciones propias.
 */
class JuegosActivity : ComponentActivity() {

    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("iargos", MODE_PRIVATE) }
    private lateinit var col: LinearLayout
    private lateinit var avisoConexion: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.rgb(0x1E, 0x21, 0x26)
        Dice.iniciar(this); Uso.iniciar(this); Fiesta.iniciar(this)

        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(30)) }
        val cab = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        cab.addView(Tema.boton(this, "◀", Tema.Estilo.GRAFITO, 18f) { finish() }, LinearLayout.LayoutParams(dp(52), dp(46)).apply { rightMargin = dp(12) })
        cab.addView(Tema.texto(this, "Juegos y extras", 24f, Tema.AMARILLO, Tema.TITULO))
        col.addView(cab)
        avisoConexion = Tema.texto(this, "", 14f, Color.WHITE, Tema.MEDIO).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply { setColor(Color.rgb(0x2A, 0x2F, 0x37)); cornerRadius = dp(12).toFloat(); setStroke(dp(1), Tema.ACERO_OSC) }
        }
        col.addView(avisoConexion, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        seccionNombre()
        seccionPropias()
        seccionSimon()
        seccionAdivina()
        seccionCongelados()
        seccionCarrera()
        seccionPresentacion()
        seccionDormir()
        seccionMedir()
        seccionLuz()
        seccionEstadisticas()

        val sv = ScrollView(this).apply { background = Tema.fondoPantalla(this@JuegosActivity); addView(col) }
        setContentView(sv)
        Tema.respetarBarras(this, sv)
    }

    // Distancia cada 0.5 s y batería cada 5 s mientras esta pantalla está abierta.
    private var tick = 0
    private val sondeo = object : Runnable {
        override fun run() {
            if (conectado()) {
                MechDogBle.enviar("CMD|4|1|$")
                if (tick % 10 == 0) MechDogBle.enviar("CMD|6|$")
                tick++
            }
            refrescar()
            main.postDelayed(this, 500)
        }
    }

    override fun onResume() {
        super.onResume()
        MechDogBle.alCambiar = { refrescar() }
        main.post(sondeo)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(sondeo)
        detenerTodo()
        if (Uso.dormido) Uso.toque()
        MechDogBle.alto()
    }

    private fun conectado() = MechDogBle.estado == MechDogBle.Estado.CONECTADO

    private fun requiere(): Boolean {
        if (conectado()) return true
        avisoConexion.text = "▲  Primero conecta al perro en la pantalla principal."
        avisoConexion.setTextColor(Tema.AMARILLO)
        return false
    }

    private fun refrescar() {
        if (conectado()) {
            avisoConexion.setTextColor(Tema.TEXTO)
            avisoConexion.text = "● Conectado a ${MechDogBle.nombre}" + (Bateria.mv?.let { " · BAT %.2f V".format(it / 1000f) } ?: "") +
                (Bateria.mensaje()?.let { "\n▲ $it" } ?: "")
        } else if (!avisoConexion.text.startsWith("▲")) {
            avisoConexion.setTextColor(Tema.TEXTO_SUAVE)
            avisoConexion.text = "○ Sin conexión: conecta al perro en la pantalla principal para jugar."
        }
        refrescarMedida()
    }

    private fun detenerTodo() {
        simonFase = 0; main.removeCallbacksAndMessages(simonToken)
        congelando = false; main.removeCallbacksAndMessages(congeladosToken); Fiesta.parar()
        presentando = false; main.removeCallbacksAndMessages(presentacionToken)
        main.removeCallbacksAndMessages(dormirToken)
        actualizarBotones()
    }

    private fun emote(n: Int) {
        MechDogBle.alto()
        MechDogBle.enviar("CMD|2|1|$n|$")
        Uso.truco()
    }

    // ───────────────────────────── utilidades de interfaz
    private fun dp(v: Int) = Tema.dp(this, v)

    private fun tarjeta(titulo: String, descripcion: String): LinearLayout {
        col.addView(Tema.titulo(this, titulo))
        val t = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Tema.placa(this@JuegosActivity)
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        if (descripcion.isNotEmpty()) t.addView(Tema.texto(this, descripcion, 14f, Tema.ACERO).apply { setPadding(0, 0, 0, dp(10)) })
        col.addView(t)
        return t
    }

    private fun fila(vararg botones: Button, alto: Int = 50): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        botones.forEachIndexed { i, b ->
            addView(b, LinearLayout.LayoutParams(0, dp(alto), 1f).apply { if (i < botones.size - 1) rightMargin = dp(8) })
        }
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun boton(t: String, e: Tema.Estilo = Tema.Estilo.GRAFITO, tam: Float = 15f, a: (View) -> Unit) = Tema.boton(this, t, e, tam, a)

    private fun resaltar(b: Button, e: Tema.Estilo, ms: Long = 900) {
        b.background = Tema.fondoBoton(this, Tema.Estilo.PRINCIPAL); b.setTextColor(Tema.NEGRO)
        main.postDelayed({ b.background = Tema.fondoBoton(this, e); b.setTextColor(e.texto) }, ms)
    }

    // ───────────────────────────── 👤 Quién maneja
    private fun seccionNombre() {
        val t = tarjeta("Quién maneja", "Escribe tu nombre: el perro te saluda al conectarse.")
        val campo = EditText(this).apply {
            setText(prefs.getString("nombre", "")); hint = "Tu nombre"
            setTextColor(Tema.TEXTO); setHintTextColor(Tema.TEXTO_SUAVE); textSize = 17f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            background = GradientDrawable().apply { setColor(Tema.NEGRO); cornerRadius = dp(10).toFloat(); setStroke(dp(1), Tema.ACERO_OSC) }
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        t.addView(campo, LinearLayout.LayoutParams(-1, -2))
        t.addView(fila(boton("Guardar", Tema.Estilo.PRINCIPAL) {
            val n = campo.text.toString().trim()
            prefs.edit().putString("nombre", n).apply()
            Dice.decir(if (n.isEmpty()) "Está bien, no sé tu nombre." else "¡Mucho gusto, $n! Soy IArgos.")
            if (conectado() && n.isNotEmpty()) emote(7)
        }))
    }

    // ───────────────────────────── 🎭 Animaciones propias
    private lateinit var listaPropias: LinearLayout
    private fun seccionPropias() {
        val t = tarjeta("Mis animaciones", "Las que creaste en el editor y subiste al perro (archivo mis_animaciones.json, necesita el firmware de IArgos).")
        listaPropias = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(fila(boton("⌕  Buscar en el perro", Tema.Estilo.ACERO) {
            if (!requiere()) return@boton
            listaPropias.removeAllViews()
            listaPropias.addView(Tema.texto(this, "Buscando…", 14f, Tema.TEXTO_SUAVE))
            MechDogBle.buscarPropias()
            main.postDelayed({ pintarPropias() }, 2000)
        }))
        t.addView(listaPropias)
    }

    private fun pintarPropias() {
        listaPropias.removeAllViews()
        val l = MechDogBle.propias.toSortedMap()
        if (l.isEmpty()) {
            listaPropias.addView(Tema.texto(this, "No encontré animaciones. En el editor toca Exportar y súbelo al perro como /mis_animaciones.json (instrucciones en la guía).", 14f, Tema.TEXTO_SUAVE))
            return
        }
        val g = GridLayout(this).apply { columnCount = 2 }
        for ((n, nombre) in l) g.addView(boton("▶ $nombre", Tema.Estilo.GRAFITO, 14f) { if (requiere()) MechDogBle.propia(n) }.apply {
            setTextColor(Tema.AMARILLO_CLARO)
        }, GridLayout.LayoutParams().apply { width = 0; height = dp(50); columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(dp(3), dp(3), dp(3), dp(3)) })
        listaPropias.addView(g)
    }

    // ───────────────────────────── 🧠 Simón dice
    private val simonToken = Any()
    private val SIMON = listOf("◆ Pata" to 7, "◑ Asentir" to 9, "◣ Patada" to 1, "Patada ◢" to 2)
    private val simonBotones = mutableListOf<Button>()
    private val simonSec = mutableListOf<Int>()
    private var simonFase = 0          // 0 = parado, 1 = el perro muestra, 2 = tu turno
    private var simonPos = 0
    private lateinit var simonTxt: TextView
    private lateinit var simonIniciar: Button

    private fun seccionSimon() {
        val t = tarjeta("Simón dice", "El perro hace una serie de trucos; repítela tocando los botones en el mismo orden. Cada nivel agrega uno.")
        simonTxt = Tema.texto(this, "Récord: nivel ${prefs.getInt("simon_record", 0)}", 16f, Tema.AMARILLO_CLARO, Tema.MEDIO)
        t.addView(simonTxt)
        simonBotones.clear()
        val b = SIMON.mapIndexed { i, (txt, _) -> boton(txt, Tema.Estilo.GRAFITO, 14f) { simonToque(i) }.also { simonBotones += it } }
        t.addView(fila(b[0], b[1], alto = 54)); t.addView(fila(b[2], b[3], alto = 54))
        simonIniciar = boton("▶  Jugar", Tema.Estilo.PRINCIPAL) {
            if (simonFase != 0) { simonFase = 0; main.removeCallbacksAndMessages(simonToken); simonTxt.text = "Juego detenido."; actualizarBotones(); return@boton }
            if (!requiere()) return@boton
            simonSec.clear(); simonSec += Random.nextInt(SIMON.size)
            Dice.decir("¡Juguemos Simón dice! Mira bien.")
            simonMostrar()
        }
        t.addView(fila(simonIniciar))
    }

    private fun simonMostrar() {
        simonFase = 1; simonPos = 0; actualizarBotones()
        simonTxt.text = "Nivel ${simonSec.size}: mira al perro…"
        simonSec.forEachIndexed { k, i ->
            main.postAtTime({
                if (simonFase != 1) return@postAtTime
                resaltar(simonBotones[i], Tema.Estilo.GRAFITO, 1500)
                emote(SIMON[i].second)
            }, simonToken, android.os.SystemClock.uptimeMillis() + 1800 + k * 5200L)
        }
        main.postAtTime({
            if (simonFase != 1) return@postAtTime
            simonFase = 2
            simonTxt.text = "¡Tu turno! Repite los ${simonSec.size} trucos."
            Dice.decir("¡Tu turno!")
        }, simonToken, android.os.SystemClock.uptimeMillis() + 1800 + simonSec.size * 5200L)
    }

    private fun simonToque(i: Int) {
        if (simonFase != 2) return
        resaltar(simonBotones[i], Tema.Estilo.GRAFITO, 300)
        if (simonSec[simonPos] != i) {
            val nivel = simonSec.size - 1
            simonFase = 0; actualizarBotones()
            val record = nivel > prefs.getInt("simon_record", 0)
            if (record) prefs.edit().putInt("simon_record", nivel).apply()
            simonTxt.text = "Era ${SIMON[simonSec[simonPos]].first}. Llegaste al nivel $nivel." + if (record) " ¡Nuevo récord!" else ""
            Dice.decir(if (record) "¡Nuevo récord! Nivel $nivel." else "¡Uy! Te equivocaste. Llegaste al nivel $nivel.")
            MechDogBle.luz(255, 0, 0)
            emote(5)
            return
        }
        simonPos++
        if (simonPos == simonSec.size) {
            simonFase = 1
            simonTxt.text = "¡Muy bien! Sigue el nivel ${simonSec.size + 1}."
            Dice.decir("¡Muy bien!")
            MechDogBle.luz(0, 255, 70)
            simonSec += Random.nextInt(SIMON.size)
            main.postAtTime({ simonMostrar() }, simonToken, android.os.SystemClock.uptimeMillis() + 1500)
        }
    }

    // ───────────────────────────── ❓ Adivina el truco
    private var trucoSecreto = 0
    private fun seccionAdivina() {
        val t = tarjeta("Adivina el truco", "El perro hace un truco al azar y los demás adivinan cuál es.")
        val res = Tema.texto(this, "", 18f, Tema.AMARILLO, Tema.TITULO).apply { gravity = Gravity.CENTER }
        t.addView(fila(boton("▶  Hacer un truco", Tema.Estilo.PRINCIPAL) {
            if (!requiere()) return@boton
            trucoSecreto = (1..15).filter { it != 3 }.random()
            res.text = "¿Qué truco hizo?"
            emote(trucoSecreto)
        }, boton("◉  Revelar", Tema.Estilo.ACERO) {
            if (trucoSecreto == 0) return@boton
            val n = ControlActivity.EMOTES[trucoSecreto - 1]
            res.text = n; Dice.decir("Era: $n")
        }))
        t.addView(res, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    // ───────────────────────────── 🧊 Congelados
    private val congeladosToken = Any()
    private var congelando = false
    private lateinit var congeladosBoton: Button
    private lateinit var congeladosTxt: TextView
    private val COLORES = listOf(intArrayOf(255, 0, 0), intArrayOf(255, 200, 0), intArrayOf(0, 255, 70), intArrayOf(0, 170, 255), intArrayOf(200, 50, 200))

    private val pedirMusica = registerForActivityResult(ActivityResultContracts.RequestPermission()) { congeladosIniciar() }

    private fun seccionCongelados() {
        val t = tarjeta("Congelados", "Todos bailan mientras el perro baila con música (de Música/IArgos). Cuando se detiene y se pone rojo… ¡congelados! El que se mueva, pierde.")
        congeladosTxt = Tema.texto(this, "", 18f, Tema.AMARILLO, Tema.TITULO).apply { gravity = Gravity.CENTER }
        congeladosBoton = boton("▶  Empezar", Tema.Estilo.PRINCIPAL) {
            if (congelando) { congelando = false; main.removeCallbacksAndMessages(congeladosToken); Fiesta.parar(); MechDogBle.luz(51, 51, 255); congeladosTxt.text = ""; actualizarBotones(); return@boton }
            if (!requiere()) return@boton
            val permiso = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
            if (ContextCompat.checkSelfPermission(this, permiso) != PackageManager.PERMISSION_GRANTED) pedirMusica.launch(permiso) else congeladosIniciar()
        }
        t.addView(fila(congeladosBoton))
        t.addView(congeladosTxt, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun congeladosIniciar() {
        congelando = true; actualizarBotones()
        Dice.decir("¡Juguemos congelados!")
        main.postAtTime({ congeladosBailar() }, congeladosToken, android.os.SystemClock.uptimeMillis() + 2000)
    }

    private fun congeladosBailar() {
        if (!congelando) return
        congeladosTxt.text = "» ¡A BAILAR! «"; congeladosTxt.setTextColor(Tema.VERDE)
        Fiesta.canciones().randomOrNull()?.let { Fiesta.tocar(it) } ?: Dice.decir("¡A bailar!")
        Fiesta.bailar()
        val dura = Random.nextLong(7_000, 20_000)
        val inicio = android.os.SystemClock.uptimeMillis()
        var k = 0
        val luces = object : Runnable {
            override fun run() {
                if (!congelando || android.os.SystemClock.uptimeMillis() - inicio > dura) return
                val c = COLORES[k++ % COLORES.size]; MechDogBle.luz(c[0], c[1], c[2])
                main.postAtTime(this, congeladosToken, android.os.SystemClock.uptimeMillis() + 700)
            }
        }
        main.postAtTime(luces, congeladosToken, inicio + 300)
        main.postAtTime({ congeladosParar() }, congeladosToken, inicio + dura)
    }

    private fun congeladosParar() {
        if (!congelando) return
        Fiesta.parar()
        MechDogBle.luz(255, 0, 0)
        congeladosTxt.text = "■ ¡CONGELADOS! ■"; congeladosTxt.setTextColor(Tema.ROJO)
        Dice.decir("¡Congelados!")
        main.postAtTime({ congeladosBailar() }, congeladosToken, android.os.SystemClock.uptimeMillis() + Random.nextLong(4_000, 7_000))
    }

    // ───────────────────────────── ⏱ Carreras
    private var carreraInicio = 0L
    private var carreraCorriendo = false
    private val vueltas = mutableListOf<Long>()
    private lateinit var reloj: TextView
    private lateinit var vueltasTxt: TextView
    private val relojTick = object : Runnable {
        override fun run() {
            if (!carreraCorriendo) return
            reloj.text = formato(System.currentTimeMillis() - carreraInicio)
            main.postDelayed(this, 50)
        }
    }

    private fun formato(ms: Long) = "%02d:%02d.%d".format(ms / 60000, (ms / 1000) % 60, (ms / 100) % 10)

    private fun seccionCarrera() {
        val t = tarjeta("Carreras", "Cronómetro para carreras con el perro (o contra otro perro). El perro da la salida con su luz: rojo, amarillo, ¡verde!")
        reloj = Tema.texto(this, "00:00.0", 44f, Tema.AMARILLO, Tema.TITULO).apply { gravity = Gravity.CENTER }
        t.addView(reloj, LinearLayout.LayoutParams(-1, -2))
        vueltasTxt = Tema.texto(this, recordTxt(), 14f, Tema.ACERO).apply { gravity = Gravity.CENTER }
        t.addView(vueltasTxt, LinearLayout.LayoutParams(-1, -2))
        t.addView(fila(boton("◉ Salida", Tema.Estilo.PRINCIPAL) {
            if (carreraCorriendo) return@boton
            vueltas.clear(); reloj.text = "3"
            val pasos = listOf(Triple("3", intArrayOf(255, 0, 0), "Tres"), Triple("2", intArrayOf(255, 0, 0), "Dos"),
                Triple("1", intArrayOf(255, 200, 0), "Uno"))
            pasos.forEachIndexed { i, (n, c, voz) ->
                main.postDelayed({ reloj.text = n; if (conectado()) MechDogBle.luz(c[0], c[1], c[2]); Dice.decir(voz) }, i * 1000L)
            }
            main.postDelayed({
                if (conectado()) MechDogBle.luz(0, 255, 70)
                Dice.decir("¡Fuera!")
                carreraInicio = System.currentTimeMillis(); carreraCorriendo = true; main.post(relojTick)
            }, 3000)
        }, boton("Vuelta") {
            if (!carreraCorriendo) return@boton
            vueltas += System.currentTimeMillis() - carreraInicio
            vueltasTxt.text = vueltas.mapIndexed { i, v -> "Vuelta ${i + 1}: ${formato(v)}" }.joinToString("\n")
        }, boton("▣ Meta", Tema.Estilo.ACERO) {
            if (!carreraCorriendo) return@boton
            carreraCorriendo = false
            val ms = System.currentTimeMillis() - carreraInicio
            reloj.text = formato(ms)
            val nuevo = Uso.nuevoRecord("record_carrera", ms)
            vueltasTxt.text = (if (vueltas.isEmpty()) "" else vueltas.mapIndexed { i, v -> "Vuelta ${i + 1}: ${formato(v)}" }.joinToString("\n", postfix = "\n")) +
                if (nuevo) "◆ ¡Nuevo récord!" else recordTxt()
            Dice.decir(if (nuevo) "¡Nuevo récord!" else "¡Llegamos!")
            if (conectado()) { MechDogBle.luz(0, 170, 255); if (nuevo) emote(8) }
        }))
    }

    private fun recordTxt() = Uso.record("record_carrera").let { if (it == 0L) "Sin récord todavía" else "Récord: ${formato(it)}" }

    // ───────────────────────────── 🎤 Presentación
    private val presentacionToken = Any()
    private var presentando = false
    private lateinit var presentacionBoton: Button
    private lateinit var presentacionTxt: TextView

    private data class Escena(val texto: String, val emote: Int?, val luz: IntArray?, val ms: Long)
    private val GUION = listOf(
        Escena("¡Hola! Soy IArgos, un perro robot MechDog con inteligencia artificial.", 8, intArrayOf(0, 170, 255), 7000),
        Escena("Tengo ocho servomotores, un sensor de movimiento, y un ultrasónico que son mis ojos.", 9, intArrayOf(0, 255, 200), 7000),
        Escena("Me cuido solo: si veo una pared me detengo, y si choco, retrocedo.", null, intArrayOf(255, 200, 0), 5500),
        Escena("Con un celular encima puedo ver personas, platicar y obedecer comandos de voz.", 14, intArrayOf(200, 50, 200), 7000),
        Escena("También sé trucos. ¡Mira, te doy la pata!", 7, intArrayOf(0, 255, 70), 6000),
        Escena("¡Boxeo!", 10, intArrayOf(255, 0, 0), 5500),
        Escena("¡Y hago ejercicio!", 13, intArrayOf(255, 120, 0), 6500),
        Escena("Mi forma de caminar la entrené con inteligencia artificial en una simulación.", 11, intArrayOf(0, 170, 255), 7000),
        Escena("Gracias por verme. ¡Escanea mi código QR para conocer más!", 8, intArrayOf(0, 255, 70), 6500),
    )

    private fun seccionPresentacion() {
        val t = tarjeta("Modo presentación", "Demo automática de ~1 minuto para enseñar al perro: se presenta, explica qué sabe hacer y hace trucos. Sube el volumen del celular.")
        presentacionTxt = Tema.texto(this, "", 15f, Tema.AMARILLO_CLARO, Tema.MEDIO)
        presentacionBoton = boton("▶  Presentar", Tema.Estilo.PRINCIPAL) {
            if (presentando) { presentando = false; main.removeCallbacksAndMessages(presentacionToken); MechDogBle.alto(); presentacionTxt.text = ""; actualizarBotones(); return@boton }
            if (!requiere()) return@boton
            presentando = true; actualizarBotones()
            var t0 = android.os.SystemClock.uptimeMillis() + 300
            GUION.forEachIndexed { i, e ->
                main.postAtTime({
                    if (!presentando) return@postAtTime
                    presentacionTxt.text = "${i + 1}/${GUION.size} · ${e.texto}"
                    e.luz?.let { MechDogBle.luz(it[0], it[1], it[2]) }
                    Dice.decir(e.texto)
                    e.emote?.let { n -> main.postAtTime({ if (presentando) emote(n) }, presentacionToken, android.os.SystemClock.uptimeMillis() + 600) }
                }, presentacionToken, t0)
                t0 += e.ms
            }
            main.postAtTime({ presentando = false; presentacionTxt.text = "¡Listo!"; MechDogBle.luz(51, 51, 255); actualizarBotones() }, presentacionToken, t0)
        }
        t.addView(fila(presentacionBoton))
        t.addView(presentacionTxt, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    // ───────────────────────────── 😴 Dormir
    private val dormirToken = Any()
    private fun seccionDormir() {
        val t = tarjeta("Hora de dormir", "Se echa, apaga su luz y ronca de vez en cuando. Despertar lo pone de pie.")
        t.addView(fila(boton("◑  Dormir", Tema.Estilo.AZUL) {
            if (!requiere()) return@boton
            emote(5)
            Uso.dormido = true
            Dice.decir("Buenas noches. Zzz.")
            main.postDelayed({ MechDogBle.luz(0, 0, 0) }, 2500)
            val ronquido = object : Runnable {
                override fun run() {
                    if (!Uso.dormido) return
                    Dice.decir(listOf("Zzz…", "Zzz… huesitos…", "Ronc… zzz…").random())
                    main.postAtTime(this, dormirToken, android.os.SystemClock.uptimeMillis() + 25_000)
                }
            }
            main.postAtTime(ronquido, dormirToken, android.os.SystemClock.uptimeMillis() + 20_000)
        }, boton("○  Despertar", Tema.Estilo.ACERO) {
            main.removeCallbacksAndMessages(dormirToken)
            Uso.toque()
            if (!requiere()) return@boton
            emote(3); MechDogBle.luz(0, 255, 70); Dice.decir("¡Ya desperté! ¿Jugamos?")
        }))
    }

    // ───────────────────────────── 📏 Medir
    private lateinit var medida: TextView
    private fun seccionMedir() {
        val t = tarjeta("Medir distancias", "Apunta la cara del perro hacia una pared o un mueble. El ultrasónico mide de ~3 cm a ~4 m.")
        medida = Tema.texto(this, "– cm", 44f, Tema.AMARILLO, Tema.TITULO).apply { gravity = Gravity.CENTER }
        t.addView(medida, LinearLayout.LayoutParams(-1, -2))
        t.addView(fila(boton("▶  Decir medida", Tema.Estilo.ACERO) {
            val d = distanciaFresca()
            Dice.decir(when { d == null -> "No veo nada enfrente."; d >= 1000 -> "Hay %.1f metros.".format(d / 1000f); else -> "Hay ${d / 10} centímetros." })
        }))
    }

    private fun distanciaFresca(): Int? = MechDogBle.distanciaMm?.takeIf { System.currentTimeMillis() - MechDogBle.distanciaT < 1500 && it in 20..4500 }

    private fun refrescarMedida() {
        if (!::medida.isInitialized) return
        val d = distanciaFresca()
        medida.text = when { !conectado() -> "– cm"; d == null -> "nada"; d >= 1000 -> "%.2f m".format(d / 1000f); else -> "%.1f cm".format(d / 10f) }
    }

    // ───────────────────────────── 💡 Luz
    private fun seccionLuz() {
        val t = tarjeta("Luz del perro", "Elige un color, o deja la luz de ánimo: verde contento, celeste tranquilo, azul oscuro aburrido, naranja cansado (batería baja). En paseo la luz la controla el perro.")
        val g = GridLayout(this).apply { columnCount = 4 }
        val colores = listOf(Triple("Rojo", Color.rgb(255, 60, 60), intArrayOf(255, 0, 0)), Triple("Verde", Color.rgb(60, 220, 100), intArrayOf(0, 255, 70)),
            Triple("Azul", Color.rgb(80, 130, 255), intArrayOf(0, 60, 255)), Triple("Amarillo", Tema.AMARILLO, intArrayOf(255, 200, 0)),
            Triple("Morado", Color.rgb(200, 80, 200), intArrayOf(200, 50, 200)), Triple("Celeste", Color.rgb(80, 200, 255), intArrayOf(0, 170, 255)),
            Triple("Blanco", Color.WHITE, intArrayOf(255, 255, 255)), Triple("Apagar", Tema.ACERO_OSC, intArrayOf(0, 0, 0)))
        for ((nombre, vista, rgb) in colores) {
            g.addView(Button(this).apply {
                text = nombre; isAllCaps = false; textSize = 13f; stateListAnimator = null
                setTextColor(if (nombre == "Apagar") Tema.TEXTO else Tema.NEGRO)
                background = GradientDrawable().apply { setColor(vista); cornerRadius = dp(10).toFloat(); setStroke(dp(1), Tema.NEGRO) }
                setOnClickListener {
                    if (!requiere()) return@setOnClickListener
                    prefs.edit().putBoolean("luz_animo", false).apply(); animoBoton.text = animoTexto()
                    MechDogBle.luz(rgb[0], rgb[1], rgb[2]); Uso.toque()
                }
            }, GridLayout.LayoutParams().apply { width = 0; height = dp(46); columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }
        t.addView(g)
        animoBoton = boton(animoTexto(), Tema.Estilo.GRAFITO) {
            prefs.edit().putBoolean("luz_animo", !prefs.getBoolean("luz_animo", true)).apply()
            animoBoton.text = animoTexto()
        }
        t.addView(fila(animoBoton))
    }
    private lateinit var animoBoton: Button
    private fun animoTexto() = if (prefs.getBoolean("luz_animo", true)) "Luz de ánimo: SÍ (ahora ${Uso.animo().nombre})" else "Luz de ánimo: NO"

    // ───────────────────────────── 📊 Estadísticas
    private fun seccionEstadisticas() {
        val t = tarjeta("Estadísticas", "")
        val txt = Tema.texto(this, "", 15f, Tema.TEXTO)
        fun pintar() {
            val min = Uso.leer("caminado_ms") / 60_000f
            txt.text = "▸ Caminado en total   %.1f min\n▸ Últimos 20 min      %.1f min  (descanso al pasar de 12)\n▸ Trucos hechos       %d\n▸ Conexiones          %d\n▸ %s\n▸ Simón dice          nivel %d".format(
                min, Uso.recienteMin(), Uso.leer("trucos"), Uso.leer("conexiones"), recordTxt(), prefs.getInt("simon_record", 0))
        }
        pintar()
        t.addView(txt)
        t.addView(fila(boton("⟳  Actualizar", Tema.Estilo.ACERO) { pintar() }))
    }

    private fun actualizarBotones() {
        if (::simonIniciar.isInitialized) simonIniciar.text = if (simonFase != 0) "■  Detener" else "▶  Jugar"
        if (::congeladosBoton.isInitialized) congeladosBoton.text = if (congelando) "■  Terminar" else "▶  Empezar"
        if (::presentacionBoton.isInitialized) presentacionBoton.text = if (presentando) "■  Detener" else "▶  Presentar"
    }
}
