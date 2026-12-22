package mx.mexinlabs.mechdogvision

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Pantalla principal: control manual del MechDog (IArgos) por Bluetooth.
 * Caminar: mantener presionada una flecha; al soltar se manda el alto.
 * Incluye modo tutor (se abre solo la primera vez), modo paseo, avisos de batería y la pantalla de información/QR.
 */
class ControlActivity : ComponentActivity() {

    private lateinit var raiz: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var estadoTxt: TextView
    private lateinit var ledVista: View
    private lateinit var bateriaTxt: TextView
    private lateinit var bateriaBarra: View
    private lateinit var bateriaResto: View
    private lateinit var distanciaTxt: TextView
    private lateinit var avisoBateria: TextView
    private lateinit var botonConectar: Button
    private lateinit var botonPaseo: Button
    private lateinit var botonVision: Button
    private lateinit var botonTutor: Button
    private lateinit var botonInfo: Button
    private lateinit var tarjetaEstado: View
    private lateinit var pad: GridLayout
    private lateinit var altoGrande: Button
    private lateinit var postura: GridLayout
    private lateinit var emotes: GridLayout
    private lateinit var botonJuegos: Button
    private lateinit var filaVelocidad: LinearLayout
    private val botonesVel = mutableListOf<Button>()
    private var estadoAnterior = MechDogBle.Estado.DESCONECTADO
    private var animoEnviado: Uso.Animo? = null
    private val main = Handler(Looper.getMainLooper())
    private var equilibrio = false
    private var paseo = false
    private var tutor: Tutor? = null
    private val prefs by lazy { getSharedPreferences("iargos", MODE_PRIVATE) }

    private val permisos: Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private val pedirPermisos =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
            val bt = permisos.all { r[it] ?: (ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED) }
            if (bt) conectar() else mostrar("Sin permiso de Bluetooth/ubicación: no puedo buscar al perro")
        }

    private val encenderBt =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { conectar() }

    // Batería cada 5 s y distancia cada 1 s mientras haya conexión.
    private var tick = 0
    private val sondeo = object : Runnable {
        override fun run() {
            if (MechDogBle.estado == MechDogBle.Estado.CONECTADO) {
                MechDogBle.enviar("CMD|4|1|$")
                if (tick % 5 == 0) MechDogBle.enviar("CMD|6|$")
                if (tick % 10 == 5) cadaDiezSegundos()
                tick++
            }
            main.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.rgb(0x1E, 0x21, 0x26)
        Dice.iniciar(this); Uso.iniciar(this)
        // Con la batería baja el perro "pide comida".
        Bateria.alEmpeorar = { n ->
            main.post {
                Dice.decir(if (n == Bateria.Nivel.CRITICA) "¡Ya casi me apago! Cárgame ya, por favor."
                else listOf("Tengo hambre… ¿me cargas pronto?", "Se me está acabando la energía. Cárgame pronto.").random())
            }
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(28))
        }

        // ── Encabezado con el logo
        col.addView(ImageView(this).apply {
            setImageResource(R.drawable.logo_iargos)
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_START
        }, LinearLayout.LayoutParams(-2, dp(58)).apply { bottomMargin = dp(10) })

        // ── Aviso de batería (oculto si está bien)
        avisoBateria = Tema.texto(this, "", 14f, Color.WHITE, Tema.MEDIO).apply {
            setPadding(dp(14), dp(12), dp(14), dp(12)); visibility = View.GONE
        }
        col.addView(avisoBateria, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        // ── Tarjeta de estado: conexión, batería y distancia
        val tarjeta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Tema.placa(this@ControlActivity)
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        tarjetaEstado = tarjeta
        val filaEstado = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        ledVista = View(this)
        filaEstado.addView(ledVista, LinearLayout.LayoutParams(dp(14), dp(14)).apply { rightMargin = dp(10) })
        estadoTxt = Tema.texto(this, "", 15f, Tema.TEXTO, Tema.MEDIO)
        filaEstado.addView(estadoTxt, LinearLayout.LayoutParams(0, -2, 1f))
        tarjeta.addView(filaEstado)
        val filaDatos = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0) }
        filaDatos.addView(Tema.texto(this, "🔋", 15f), LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        val barra = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply { setColor(Tema.NEGRO); cornerRadius = dp(5).toFloat(); setStroke(dp(1), Tema.ACERO_OSC) }
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        bateriaBarra = View(this); bateriaResto = View(this)
        barra.addView(bateriaBarra, LinearLayout.LayoutParams(0, -1, 0f))
        barra.addView(bateriaResto, LinearLayout.LayoutParams(0, -1, 1f))
        filaDatos.addView(barra, LinearLayout.LayoutParams(dp(84), dp(14)).apply { rightMargin = dp(8) })
        bateriaTxt = Tema.texto(this, "–", 14f, Tema.ACERO)
        filaDatos.addView(bateriaTxt, LinearLayout.LayoutParams(0, -2, 1f))
        distanciaTxt = Tema.texto(this, "📡 –", 14f, Tema.ACERO)
        filaDatos.addView(distanciaTxt)
        tarjeta.addView(filaDatos)
        col.addView(tarjeta)

        // ── Acciones
        val fila1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        botonConectar = Tema.boton(this, "Conectar", Tema.Estilo.PRINCIPAL, 16f) {
            if (MechDogBle.estado == MechDogBle.Estado.DESCONECTADO) pedirYConectar() else MechDogBle.desconectar()
        }
        fila1.addView(botonConectar, LinearLayout.LayoutParams(0, dp(54), 1f).apply { rightMargin = dp(8) })
        botonVision = Tema.boton(this, "👁  Visión y voz", Tema.Estilo.GRAFITO, 15f) {
            startActivity(Intent(this, MainActivity::class.java))
        }
        fila1.addView(botonVision, LinearLayout.LayoutParams(0, dp(54), 1f))
        col.addView(fila1)
        val fila2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        botonPaseo = Tema.boton(this, "🐾  Paseo", Tema.Estilo.AZUL, 15f) { alternarPaseo() }
        fila2.addView(botonPaseo, LinearLayout.LayoutParams(0, dp(50), 1.2f).apply { rightMargin = dp(8) })
        botonTutor = Tema.boton(this, "🎓  Tutor", Tema.Estilo.ACERO, 15f) { abrirTutor() }
        fila2.addView(botonTutor, LinearLayout.LayoutParams(0, dp(50), 1f).apply { rightMargin = dp(8) })
        botonInfo = Tema.boton(this, "ⓘ  Info · QR", Tema.Estilo.ACERO, 15f) {
            startActivity(Intent(this, InfoActivity::class.java))
        }
        fila2.addView(botonInfo, LinearLayout.LayoutParams(0, dp(50), 1.1f))
        col.addView(fila2)
        botonJuegos = Tema.boton(this, "🎲  Juegos y extras", Tema.Estilo.ACERO, 15f) {
            startActivity(Intent(this, JuegosActivity::class.java))
        }
        col.addView(botonJuegos, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) })

        // ── Caminar
        col.addView(Tema.titulo(this, "Caminar · mantén presionado"))
        // Direcciones del firmware: 1-2 avanzar girando a un lado, 3 recto, 4-5 al otro lado, 6-8 reversa.
        pad = GridLayout(this).apply {
            columnCount = 3
            background = Tema.placa(this@ControlActivity, 18)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val celdas = listOf(
            "↖\nsuave" to 4, "▲\nadelante" to 3, "↗\nsuave" to 2,
            "⟲\ncerrado" to 5, "■\nALTO" to 0, "⟳\ncerrado" to 1,
            "↙\natrás" to 6, "▼\natrás" to 7, "↘\natrás" to 8,
        )
        for ((txt, dir) in celdas) {
            val b = if (dir == 0) Tema.boton(this, txt, Tema.Estilo.PELIGRO, 15f) { detener() }
            else botonMantener(txt, dir)
            pad.addView(b, celda(82))
        }
        col.addView(pad)
        altoGrande = Tema.boton(this, "■   ALTO", Tema.Estilo.PELIGRO, 20f) { detener() }.apply { typeface = Tema.TITULO; letterSpacing = 0.15f }
        col.addView(altoGrande, LinearLayout.LayoutParams(-1, dp(68)).apply { topMargin = dp(10) })
        filaVelocidad = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        listOf("🐢 Tortuga" to 1, "🐕 Normal" to 2, "🐇 Rápido" to 3).forEachIndexed { i, (txt, n) ->
            val b = Tema.boton(this, txt, Tema.Estilo.GRAFITO, 14f) {
                prefs.edit().putInt("velocidad", n).apply()
                MechDogBle.velocidad(n); Uso.toque(); pintarVelocidad(); tutor?.notificar("velocidad")
            }
            botonesVel += b
            filaVelocidad.addView(b, LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (i < 2) rightMargin = dp(8) })
        }
        col.addView(filaVelocidad)
        pintarVelocidad()

        // ── Postura
        col.addView(Tema.titulo(this, "Postura"))
        postura = GridLayout(this).apply { columnCount = 3 }
        val ordenesPostura = listOf(
            "Altura +" to "CMD|1|4|1|$", "Altura −" to "CMD|1|4|0|$", "Postura normal" to "CMD|1|5|$",
            "Inclinar ↑" to "CMD|1|2|1|$", "Inclinar ↓" to "CMD|1|2|0|$", "Equilibrio" to "",
            "Ladear ←" to "CMD|1|1|1|$", "Ladear →" to "CMD|1|1|0|$",
        )
        for ((txt, cmd) in ordenesPostura) {
            val b = if (cmd.isEmpty()) Tema.boton(this, "Equilibrio: NO", Tema.Estilo.GRAFITO, 14f) {
                equilibrio = !equilibrio
                (it as Button).text = if (equilibrio) "Equilibrio: SÍ" else "Equilibrio: NO"
                (it as Button).setTextColor(if (equilibrio) Tema.AMARILLO else Tema.TEXTO)
                MechDogBle.enviar(if (equilibrio) "CMD|1|3|1|$" else "CMD|1|3|0|$")
                tutor?.notificar("postura")
            } else Tema.boton(this, txt, Tema.Estilo.ACERO, 14f) { MechDogBle.enviar(cmd); tutor?.notificar("postura") }
            postura.addView(b, celda(54))
        }
        col.addView(postura)

        // ── Emotes
        col.addView(Tema.titulo(this, "Trucos (emotes)"))
        emotes = GridLayout(this).apply { columnCount = 3 }
        EMOTES.forEachIndexed { i, nombre ->
            emotes.addView(Tema.boton(this, nombre, Tema.Estilo.GRAFITO, 14f) {
                // El firmware ignora emotes mientras camina: primero alto.
                if (paseo) alternarPaseo()
                MechDogBle.alto()
                MechDogBle.enviar("CMD|2|1|${i + 1}|$")
                Uso.truco()
                tutor?.notificar("emote")
            }.apply { setTextColor(Tema.AMARILLO_CLARO) }, celda(56))
        }
        col.addView(emotes)

        col.addView(Tema.texto(this, "IArgos · MechDog IA · v${BuildConfigLite.version(this)}", 12f, Tema.TEXTO_SUAVE).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(22), 0, 0)
        })

        scroll = ScrollView(this).apply { addView(col); isFillViewport = true }
        raiz = FrameLayout(this).apply { background = Tema.fondoPantalla(); addView(scroll) }
        setContentView(raiz)
        Tema.respetarBarras(this, raiz)

        MechDogBle.alCambiar = { refrescar() }
        refrescar()
        pedirYConectar()
        if (!prefs.getBoolean("tutor_visto", false)) raiz.post { abrirTutor() }
    }

    override fun onResume() {
        super.onResume()
        MechDogBle.alCambiar = { refrescar() }
        refrescar()
        main.post(sondeo)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(sondeo)
        // Al salir de esta pantalla el perro se queda quieto (la visión todavía no manda órdenes).
        if (paseo) alternarPaseo()
        MechDogBle.alto()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) MechDogBle.desconectar()
    }

    private fun detener() {
        if (paseo) alternarPaseo()
        MechDogBle.alto()
        tutor?.notificar("alto")
    }

    /** Modo paseo: el botón "evitar obstáculos" del firmware. Con proteccion.py camina solo y esquiva. */
    private fun alternarPaseo() {
        if (!paseo && Bateria.nivel == Bateria.Nivel.CRITICA) {
            mostrar("Batería crítica: cárgame antes de pasear"); return
        }
        if (!paseo && MechDogBle.estado != MechDogBle.Estado.CONECTADO) { mostrar("Primero conecta al perro"); return }
        paseo = !paseo
        if (paseo) { MechDogBle.alto(); MechDogBle.enviar("CMD|4|2|1|$") } else MechDogBle.enviar("CMD|4|2|0|$")
        tutor?.notificar("paseo")
        refrescar()
    }

    private fun abrirTutor() {
        if (tutor != null) return
        val pasos = listOf(
            Tutor.Paso(null, "¡Hola, soy IArgos!", "Te enseño a usarme en un minuto. Puedes omitir el tutor cuando quieras y repetirlo con el botón Tutor."),
            Tutor.Paso(tarjetaEstado, "Mi estado", "Aquí ves si estoy conectado, mi batería y la distancia que mide mi ultrasónico (mis \"ojos\"). Si la batería baja, te aviso con una notificación."),
            Tutor.Paso(botonConectar, "Conectar", "Toca Conectar para buscarme por Bluetooth. Solo acepto un control a la vez: si WonderBot está conectado, desconéctalo primero.", "conectar"),
            Tutor.Paso(pad, "Caminar", "Mantén presionada una flecha para caminar; al soltar me detengo. Las de abajo van en reversa y las de las esquinas giran. Prueba ▲ adelante.", "mover"),
            Tutor.Paso(altoGrande, "Alto", "Si algo sale mal, ALTO me detiene al instante. Pruébalo.", "alto"),
            Tutor.Paso(filaVelocidad, "Velocidad", "Tortuga para lugares chicos o para aprender, Normal para casi todo y Rápido para carreras. Elige una."),
            Tutor.Paso(null, "Me cuido solo", "Tengo protección: si veo una pared a 20 cm me detengo aunque sigas presionando adelante, y si choco con algo que no veo o me atoro, retrocedo solo. Las cajitas bajas sí las subo."),
            Tutor.Paso(botonPaseo, "Modo paseo", "Con Paseo camino solo por el cuarto: esquivo lo que veo, y si choco, retrocedo y giro. Mi luz se pone morada al caminar, amarilla al girar y roja al retroceder. Tócalo otra vez o ALTO para terminar."),
            Tutor.Paso(postura, "Postura", "Sube o baja mi cuerpo, inclínalo o ládealo. Equilibrio me mantiene nivelado aunque inclines la superficie.", "postura"),
            Tutor.Paso(emotes, "Trucos", "Sentarme, dar la pata, boxear... Antes de cada truco me detengo. Prueba uno.", "emote"),
            Tutor.Paso(botonJuegos, "Juegos y extras", "Simón dice, adivina el truco, congelados, carreras, una presentación automática, hora de dormir, medir distancias, el color de mi luz y mis estadísticas. Ahí también pones tu nombre para que te salude."),
            Tutor.Paso(botonVision, "Visión y voz", "Con el teléfono montado en mí: sigo personas, platico, cuento chistes y obedezco comandos de voz (di \"Argos\" y la orden)."),
            Tutor.Paso(botonInfo, "Info y QR", "Aquí está el QR para descargar esta app en otro celular, la guía de comandos, el editor de animaciones y el repositorio con todo lo que cambiamos."),
            Tutor.Paso(null, "¡Listo!", "Ya sabes usarme. ¡A pasear! 🐾"),
        )
        val t = Tutor(this, scroll, pasos) { _ ->
            tutor = null
            prefs.edit().putBoolean("tutor_visto", true).apply()
            scroll.smoothScrollTo(0, 0)
        }
        tutor = t
        raiz.addView(t, FrameLayout.LayoutParams(-1, -1))
    }

    private fun pedirYConectar() {
        val lista = permisos.toMutableList()
        if (Build.VERSION.SDK_INT >= 33) lista += Manifest.permission.POST_NOTIFICATIONS   // avisos de batería
        val faltan = lista.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (faltan.isNotEmpty()) pedirPermisos.launch(faltan.toTypedArray()) else conectar()
    }

    @SuppressLint("MissingPermission")
    private fun conectar() {
        val ad = BluetoothAdapter.getDefaultAdapter()
        if (ad == null) { mostrar("Este teléfono no tiene Bluetooth"); return }
        if (!ad.isEnabled) {
            encenderBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); return
        }
        // En Android 11 o menor el escaneo BLE no encuentra nada si la ubicación está apagada.
        if (Build.VERSION.SDK_INT in 28..30) {
            val lm = getSystemService(LOCATION_SERVICE) as LocationManager
            if (!lm.isLocationEnabled) {
                mostrar("Activa la Ubicación (GPS): Android 11 la exige para buscar dispositivos Bluetooth")
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                return
            }
        }
        MechDogBle.conectar(this)
        tutor?.notificar("conectar")
    }

    private fun refrescar() {
        val b = MechDogBle
        val (linea, color) = when (b.estado) {
            MechDogBle.Estado.CONECTADO -> "Conectado a ${b.nombre}" + (if (paseo) " · paseando" else "") to Tema.VERDE
            MechDogBle.Estado.CONECTANDO -> "Conectando a ${b.nombre}…" to Tema.AMARILLO
            MechDogBle.Estado.BUSCANDO -> "Buscando a IArgos…" to Tema.AMARILLO
            MechDogBle.Estado.DESCONECTADO -> "Desconectado" + (b.ultimoError?.let { "\n$it" } ?: "") to Tema.ACERO_OSC
        }
        if (b.estado != MechDogBle.Estado.CONECTADO) paseo = false
        if (b.estado == MechDogBle.Estado.CONECTADO && estadoAnterior != MechDogBle.Estado.CONECTADO) alConectar()
        estadoAnterior = b.estado
        estadoTxt.text = linea
        ledVista.background = Tema.led(this, color)
        // batería
        val mv = Bateria.mv ?: b.bateriaMv
        val pct = Bateria.porcentaje(mv)
        bateriaTxt.text = if (mv != null) "%.2f V · ~%d %%".format(mv / 1000f, pct) else "–"
        val colorBat = when (Bateria.nivel) { Bateria.Nivel.CRITICA -> Tema.ROJO; Bateria.Nivel.BAJA -> Tema.AMARILLO; else -> Tema.VERDE }
        (bateriaBarra.layoutParams as LinearLayout.LayoutParams).weight = (pct ?: 0).toFloat()
        (bateriaResto.layoutParams as LinearLayout.LayoutParams).weight = (100 - (pct ?: 0)).toFloat()
        bateriaBarra.background = GradientDrawable().apply { setColor(colorBat); cornerRadius = dp(3).toFloat() }
        bateriaBarra.requestLayout()
        distanciaTxt.text = "📡 " + (b.distanciaMm?.let { if (it >= 5000) "libre" else "%.0f cm".format(it / 10f) } ?: "–")
        // aviso de batería
        val aviso = Bateria.mensaje()
        avisoBateria.visibility = if (aviso != null && b.estado == MechDogBle.Estado.CONECTADO) View.VISIBLE else View.GONE
        if (aviso != null) {
            avisoBateria.text = "⚠  $aviso"
            avisoBateria.background = GradientDrawable().apply {
                setColor(if (Bateria.nivel == Bateria.Nivel.CRITICA) Color.rgb(0x8A, 0x14, 0x19) else Color.rgb(0x6B, 0x4E, 0x00))
                cornerRadius = dp(12).toFloat(); setStroke(dp(1), if (Bateria.nivel == Bateria.Nivel.CRITICA) Tema.ROJO else Tema.AMARILLO)
            }
        }
        if (Bateria.nivel == Bateria.Nivel.CRITICA && paseo) alternarPaseo()
        // botones
        botonConectar.text = if (b.estado == MechDogBle.Estado.DESCONECTADO) "Conectar" else "Desconectar"
        botonPaseo.text = if (paseo) "🐾  Paseo: SÍ" else "🐾  Paseo"
    }

    private fun mostrar(msg: String) { estadoTxt.text = msg }

    /** Al conectarse: saluda por nombre, aplica la velocidad elegida y pone la luz de ánimo. */
    private fun alConectar() {
        Uso.conexion()
        animoEnviado = null
        main.postDelayed({
            if (MechDogBle.estado != MechDogBle.Estado.CONECTADO) return@postDelayed
            MechDogBle.velocidad(prefs.getInt("velocidad", 2))
            MechDogBle.luz(0, 255, 70)
            val n = prefs.getString("nombre", "").orEmpty()
            Dice.decir(if (n.isNotEmpty()) "¡Hola, $n!" else "¡Hola! Ya estoy listo.")
        }, 800)
    }

    private fun pintarVelocidad() {
        val v = prefs.getInt("velocidad", 2)
        botonesVel.forEachIndexed { i, b ->
            val sel = i + 1 == v
            b.background = Tema.fondoBoton(this, if (sel) Tema.Estilo.PRINCIPAL else Tema.Estilo.GRAFITO)
            b.setTextColor(if (sel) Tema.NEGRO else Tema.TEXTO)
        }
    }

    /** Luz de ánimo y aviso de descanso (cada 10 s con el perro conectado). */
    private fun cadaDiezSegundos() {
        if (Uso.pedirDescanso()) {
            mostrar("😮‍💨 Llevo más de 12 minutos caminando: déjame descansar unos minutos para que no se calienten mis servos.")
            Dice.decir("Llevo mucho rato caminando. ¿Descansamos unos minutos?")
        }
        if (!paseo && prefs.getBoolean("luz_animo", true) && MechDogBle.dirActual == 0) {
            val a = Uso.animo()
            if (a != animoEnviado) { animoEnviado = a; MechDogBle.luz(a.r, a.g, a.b) }
        }
    }

    // ---- control de videojuego (Bluetooth o USB) ----
    private var dirMando = 0

    private fun moverMando(dir: Int) {
        if (dir == dirMando) return
        dirMando = dir
        if (dir == 0) { MechDogBle.alto(); return }
        if (paseo) alternarPaseo()
        Uso.toque()
        MechDogBle.enviar("CMD|3|$dir|$")
    }

    /** Dirección del firmware a partir de la palanca o la cruceta (x: -1 izq..1 der, y: -1 arriba..1 abajo). */
    private fun direccion(x: Float, y: Float): Int = when {
        y < -0.5f && x < -0.5f -> 4
        y < -0.5f && x > 0.5f -> 2
        y < -0.5f -> 3
        y > 0.5f && x < -0.5f -> 6
        y > 0.5f && x > 0.5f -> 8
        y > 0.5f -> 7
        x < -0.5f -> 5
        x > 0.5f -> 1
        else -> 0
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK && e.action == MotionEvent.ACTION_MOVE) {
            var x = e.getAxisValue(MotionEvent.AXIS_HAT_X); var y = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
            if (x == 0f && y == 0f) { x = e.getAxisValue(MotionEvent.AXIS_X); y = e.getAxisValue(MotionEvent.AXIS_Y) }
            moverMando(direccion(x, y))
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    private val teclasDir = mapOf(KeyEvent.KEYCODE_DPAD_UP to (0f to -1f), KeyEvent.KEYCODE_DPAD_DOWN to (0f to 1f),
        KeyEvent.KEYCODE_DPAD_LEFT to (-1f to 0f), KeyEvent.KEYCODE_DPAD_RIGHT to (1f to 0f))
    private val teclasPresionadas = mutableSetOf<Int>()

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val esMando = e.source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            e.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
        if (!esMando) return super.dispatchKeyEvent(e)
        val k = e.keyCode
        if (k in teclasDir) {
            if (e.action == KeyEvent.ACTION_DOWN) teclasPresionadas += k else if (e.action == KeyEvent.ACTION_UP) teclasPresionadas -= k
            val x = teclasPresionadas.sumOf { teclasDir[it]!!.first.toDouble() }.toFloat()
            val y = teclasPresionadas.sumOf { teclasDir[it]!!.second.toDouble() }.toFloat()
            moverMando(direccion(x, y))
            return true
        }
        if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount > 0) return true
        when (k) {
            KeyEvent.KEYCODE_BUTTON_B -> detener()
            KeyEvent.KEYCODE_BUTTON_A -> trucoMando(7)       // dar la pata
            KeyEvent.KEYCODE_BUTTON_X -> trucoMando(4)       // sentarse
            KeyEvent.KEYCODE_BUTTON_Y -> trucoMando(8)       // reverencia
            KeyEvent.KEYCODE_BUTTON_L1 -> trucoMando(1)      // patada izquierda
            KeyEvent.KEYCODE_BUTTON_R1 -> trucoMando(2)      // patada derecha
            KeyEvent.KEYCODE_BUTTON_START -> alternarPaseo()
            KeyEvent.KEYCODE_BUTTON_SELECT -> { MechDogBle.enviar("CMD|1|5|$") }   // postura normal
            else -> return super.dispatchKeyEvent(e)
        }
        return true
    }

    private fun trucoMando(n: Int) {
        if (paseo) alternarPaseo()
        dirMando = 0
        MechDogBle.alto(); MechDogBle.enviar("CMD|2|1|$n|$"); Uso.truco()
    }
    // ---- utilidades de interfaz ----

    private fun dp(v: Int) = Tema.dp(this, v)

    /** Botón de movimiento: al presionar manda la dirección, al soltar (o si el dedo se sale) manda alto. */
    @SuppressLint("ClickableViewAccessibility")
    private fun botonMantener(txt: String, dir: Int) = Button(this).apply {
        text = txt
        isAllCaps = false
        setTextColor(Tema.AMARILLO)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Tema.MEDIO
        stateListAnimator = null
        background = Tema.fondoBoton(this@ControlActivity, Tema.Estilo.MOVER, 14)
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    (v as Button).setTextColor(Tema.NEGRO)
                    v.background = Tema.fondoBoton(this@ControlActivity, Tema.Estilo.PRINCIPAL, 14)
                    if (paseo) alternarPaseo()
                    MechDogBle.enviar("CMD|3|$dir|$")
                    Uso.toque()
                    tutor?.notificar("mover")
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    (v as Button).setTextColor(Tema.AMARILLO)
                    v.background = Tema.fondoBoton(this@ControlActivity, Tema.Estilo.MOVER, 14)
                    MechDogBle.alto()
                }
            }
            true
        }
    }

    private fun celda(alto: Int) = GridLayout.LayoutParams().apply {
        width = 0; height = dp(alto)
        columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
        setMargins(dp(4), dp(4), dp(4), dp(4))
    }

    companion object {
        /** Lista de emotes del firmware de fábrica (CMD|2|1|n|$), en el mismo orden. */
        val EMOTES = arrayOf(
            "Patada izq", "Patada der", "De pie", "Sentarse", "Echarse",
            "Dos patas", "Dar la pata", "Reverencia", "Asentir", "Boxeo",
            "Estirarse", "Hacer pis", "Lagartijas", "Balanceo ↕", "Balanceo ↔",
        )
    }
}

/** Versión de la app sin depender de BuildConfig (no está activado en el proyecto). */
object BuildConfigLite {
    fun version(c: android.content.Context): String =
        try { c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "?" } catch (_: Exception) { "?" }
}
