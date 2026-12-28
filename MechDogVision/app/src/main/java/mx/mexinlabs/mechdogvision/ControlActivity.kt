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
    private lateinit var chipTxt: TextView
    private lateinit var cara: CaraIArgos
    private lateinit var bateriaVista: BateriaCeldas
    private lateinit var radar: Radar
    private lateinit var animoTxt: TextView
    private lateinit var avisoBateria: TextView
    private lateinit var botonConectar: Button
    private lateinit var botonPaseo: Button
    private lateinit var botonVision: Button
    private lateinit var botonTutor: Button
    private lateinit var botonInfo: Button
    private lateinit var tarjetaEstado: View
    private lateinit var pad: Palanca
    private lateinit var altoGrande: View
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
            setPadding(dp(14), dp(8), dp(14), dp(28))
        }

        // ── Barra superior: logo y chip de enlace
        val barra = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        barra.addView(ImageView(this).apply {
            setImageResource(R.drawable.logo_iargos); adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_START
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Chaflan(Tema.NEGRO, Tema.NEGRO, Tema.ACERO_OSC, dp(7).toFloat(), dp(1).toFloat(), brillo = false)
            setPadding(dp(12), dp(7), dp(12), dp(7))
        }
        ledVista = View(this)
        chip.addView(ledVista, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(8) })
        chipTxt = Tema.texto(this, "SIN ENLACE", 12f, Tema.ACERO, Tema.MONO)
        chip.addView(chipTxt)
        barra.addView(chip)
        col.addView(barra, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        // ── Aviso de batería con franjas de peligro (oculto si está bien)
        avisoBateria = Tema.texto(this, "", 14f, Color.WHITE, Tema.MEDIO).apply {
            setPadding(dp(28), dp(12), dp(14), dp(12)); visibility = View.GONE
        }
        col.addView(avisoBateria, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        // ── Panel principal: la cabeza de IArgos y su telemetría
        val tarjeta = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Tema.placa(this@ControlActivity, 18)
            setPadding(dp(10), dp(12), dp(14), dp(12))
        }
        tarjetaEstado = tarjeta
        cara = CaraIArgos(this).apply {
            alTocar = {
                Uso.toque()
                if (MechDogBle.estado == MechDogBle.Estado.CONECTADO) {
                    MechDogBle.luz(0, 255, 70)
                    Dice.decir(listOf("¡Je je!", "¡Me gusta!", "¡Guau!", "¿Jugamos?").random())
                }
            }
        }
        tarjeta.addView(cara, LinearLayout.LayoutParams(dp(128), dp(128)).apply { rightMargin = dp(10) })
        val tele = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        estadoTxt = Tema.texto(this, "", 15f, Tema.TEXTO, Tema.MEDIO).apply { maxLines = 3 }
        tele.addView(estadoTxt)
        bateriaVista = BateriaCeldas(this)
        tele.addView(bateriaVista, LinearLayout.LayoutParams(-1, dp(30)).apply { topMargin = dp(6) })
        radar = Radar(this)
        tele.addView(radar, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(2) })
        animoTxt = Tema.texto(this, "", 10.5f, Tema.AMARILLO, Tema.MONO).apply { letterSpacing = 0.05f }
        tele.addView(animoTxt, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        tarjeta.addView(tele, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(tarjeta)

        // ── Acciones principales
        val fila1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        botonConectar = Tema.boton(this, "Conectar", Tema.Estilo.PRINCIPAL, 15f) {
            if (MechDogBle.estado == MechDogBle.Estado.DESCONECTADO) pedirYConectar() else MechDogBle.desconectar()
        }.apply { typeface = Tema.TITULO }
        fila1.addView(botonConectar, LinearLayout.LayoutParams(0, dp(52), 1.15f).apply { rightMargin = dp(8) })
        botonPaseo = Tema.boton(this, "◈ PASEO", Tema.Estilo.AZUL, 15f) { alternarPaseo() }.apply { typeface = Tema.TITULO }
        fila1.addView(botonPaseo, LinearLayout.LayoutParams(0, dp(52), 1f).apply { rightMargin = dp(8) })
        botonVision = Tema.boton(this, "◉ VISIÓN", Tema.Estilo.GRAFITO, 15f) {
            startActivity(Intent(this, MainActivity::class.java))
        }.apply { typeface = Tema.TITULO }
        fila1.addView(botonVision, LinearLayout.LayoutParams(0, dp(52), 1f))
        col.addView(fila1)

        // ── Manejo: palanca, paro de emergencia y velocidad
        col.addView(Tema.titulo(this, "Manejo"))
        val manejo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Tema.placa(this@ControlActivity, 22)
            setPadding(dp(12), dp(14), dp(12), dp(14))
        }
        pad = Palanca(this) { dir -> moverPalanca(dir) }
        manejo.addView(pad, LinearLayout.LayoutParams(0, -2, 1.45f).apply { rightMargin = dp(12) })
        val lado = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        altoGrande = BotonParo(this) { detener() }
        lado.addView(altoGrande, LinearLayout.LayoutParams(-1, -2))
        filaVelocidad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, 0) }
        listOf("▸  LENTO" to 1, "▸▸  NORMAL" to 2, "▸▸▸  RÁPIDO" to 3).forEach { (txt, n) ->
            val b = Tema.boton(this, txt, Tema.Estilo.GRAFITO, 13f) {
                prefs.edit().putInt("velocidad", n).apply()
                MechDogBle.velocidad(n); Uso.toque(); pintarVelocidad(); refrescar(); tutor?.notificar("velocidad")
            }
            botonesVel += b
            filaVelocidad.addView(b, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(5) })
        }
        lado.addView(filaVelocidad, LinearLayout.LayoutParams(-1, -2))
        manejo.addView(lado, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(manejo)
        col.addView(Tema.texto(this, "Arrastra la palanca: arriba avanza, a los lados gira, abajo retrocede. Al soltarla se detiene.", 12.5f, Tema.TEXTO_SUAVE).apply {
            setPadding(dp(4), dp(8), dp(4), 0)
        })
        pintarVelocidad()

        // ── Trucos: fichas con ícono
        col.addView(Tema.titulo(this, "Trucos"))
        emotes = GridLayout(this).apply { columnCount = 3 }
        EMOTES.forEachIndexed { i, nombre ->
            val cab = "${ICONOS[i]} %02d".format(i + 1)
            val etiqueta = android.text.SpannableString("$cab\n$nombre").apply {
                setSpan(android.text.style.RelativeSizeSpan(1.25f), 0, cab.length, 0)
                setSpan(android.text.style.TypefaceSpan("monospace"), 0, cab.length, 0)
                setSpan(android.text.style.ForegroundColorSpan(Tema.AMARILLO), 0, cab.length, 0)
            }
            emotes.addView(Tema.boton(this, "", Tema.Estilo.GRAFITO, 13f) {
                // El firmware ignora emotes mientras camina: primero alto.
                if (paseo) alternarPaseo()
                MechDogBle.alto()
                MechDogBle.enviar("CMD|2|1|${i + 1}|$")
                Uso.truco(); cara.feliz(1200)
                tutor?.notificar("emote")
            }.apply { text = etiqueta; setTextColor(Tema.TEXTO); setLineSpacing(0f, 1.1f) }, celda(78))
        }
        col.addView(emotes)

        // ── Postura
        col.addView(Tema.titulo(this, "Postura"))
        postura = GridLayout(this).apply { columnCount = 3 }
        val ordenesPostura = listOf(
            "△ Altura" to "CMD|1|4|1|$", "▽ Altura" to "CMD|1|4|0|$", "◇ Normal" to "CMD|1|5|$",
            "◤ Inclinar" to "CMD|1|2|1|$", "◣ Inclinar" to "CMD|1|2|0|$", "Equilibrio" to "",
            "◁ Ladear" to "CMD|1|1|1|$", "▷ Ladear" to "CMD|1|1|0|$",
        )
        for ((txt, cmd) in ordenesPostura) {
            val b = if (cmd.isEmpty()) Tema.boton(this, "⟐ Equilibrio", Tema.Estilo.GRAFITO, 13f) {
                equilibrio = !equilibrio
                (it as Button).background = Tema.fondoBoton(this, if (equilibrio) Tema.Estilo.PRINCIPAL else Tema.Estilo.GRAFITO)
                it.setTextColor(if (equilibrio) Tema.NEGRO else Tema.TEXTO)
                MechDogBle.enviar(if (equilibrio) "CMD|1|3|1|$" else "CMD|1|3|0|$")
                tutor?.notificar("postura")
            } else Tema.boton(this, txt, Tema.Estilo.ACERO, 13f) { MechDogBle.enviar(cmd); tutor?.notificar("postura") }
            postura.addView(b, celda(50))
        }
        col.addView(postura)

        // ── Más
        col.addView(Tema.titulo(this, "Más"))
        botonJuegos = Tema.boton(this, "⬢  JUEGOS Y EXTRAS", Tema.Estilo.PRINCIPAL, 16f) {
            startActivity(Intent(this, JuegosActivity::class.java))
        }.apply { typeface = Tema.TITULO }
        col.addView(botonJuegos, LinearLayout.LayoutParams(-1, dp(56)))
        val fila3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        botonTutor = Tema.boton(this, "◇ TUTOR", Tema.Estilo.ACERO, 14f) { abrirTutor() }
        fila3.addView(botonTutor, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(8) })
        botonInfo = Tema.boton(this, "⊞ INFO · QR", Tema.Estilo.ACERO, 14f) {
            startActivity(Intent(this, InfoActivity::class.java))
        }
        fila3.addView(botonInfo, LinearLayout.LayoutParams(0, dp(48), 1f))
        col.addView(fila3)

        col.addView(Tema.texto(this, "IARGOS · MECHDOG IA · v${BuildConfigLite.version(this)}", 11f, Tema.TEXTO_SUAVE, Tema.MONO).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(22), 0, 0); letterSpacing = 0.1f
        })

        scroll = ScrollView(this).apply { addView(col); isFillViewport = true }
        raiz = FrameLayout(this).apply { background = Tema.fondoPantalla(this@ControlActivity); addView(scroll) }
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
            Tutor.Paso(tarjetaEstado, "Soy yo", "Esta es mi cara: parpadeo, miro hacia donde me manejas y mis ojos cambian con mi ánimo. Tócala y verás. A un lado ves mi batería y mi radar: lo que mide mi ultrasónico."),
            Tutor.Paso(botonConectar, "Conectar", "Toca Conectar para buscarme por Bluetooth. Solo acepto un control a la vez: si WonderBot está conectado, desconéctalo primero.", "conectar"),
            Tutor.Paso(pad, "Caminar", "Arrastra la palanca para caminar: arriba avanzo, en diagonal hago curvas, a los lados giro en mi lugar y abajo retrocedo. Al soltarla me detengo. ¡Pruébala!", "mover"),
            Tutor.Paso(altoGrande, "Paro de emergencia", "Si algo sale mal, este botón rojo me detiene al instante (también apaga el paseo). Pruébalo.", "alto"),
            Tutor.Paso(filaVelocidad, "Velocidad", "Tortuga para lugares chicos o para aprender, Normal para casi todo y Rápido para carreras. Elige una."),
            Tutor.Paso(null, "Me cuido solo", "Tengo protección: si veo una pared a 20 cm me detengo aunque sigas presionando adelante, y si choco con algo que no veo o me atoro, retrocedo solo. Las cajitas bajas sí las subo."),
            Tutor.Paso(botonPaseo, "Modo paseo", "Con Paseo camino solo por el cuarto: esquivo lo que veo, y si choco, retrocedo y giro. Mi luz se pone morada al caminar, amarilla al girar y roja al retroceder. Tócalo otra vez o ALTO para terminar."),
            Tutor.Paso(postura, "Postura", "Sube o baja mi cuerpo, inclínalo o ládealo. Equilibrio me mantiene nivelado aunque inclines la superficie.", "postura"),
            Tutor.Paso(emotes, "Trucos", "Sentarme, dar la pata, boxear... Antes de cada truco me detengo. Prueba uno.", "emote"),
            Tutor.Paso(botonJuegos, "Juegos y extras", "Simón dice, adivina el truco, congelados, carreras, una presentación automática, hora de dormir, medir distancias, el color de mi luz y mis estadísticas. Ahí también pones tu nombre para que te salude."),
            Tutor.Paso(botonVision, "Visión y voz", "Con el teléfono montado en mí: sigo personas, platico, cuento chistes y obedezco comandos de voz (di \"Argos\" y la orden)."),
            Tutor.Paso(botonInfo, "Info y QR", "Aquí está el QR para descargar esta app en otro celular, la guía de comandos, el editor de animaciones y el repositorio con todo lo que cambiamos."),
            Tutor.Paso(null, "¡Listo!", "Ya sabes usarme. ¡A pasear!"),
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
        // telemetría
        val mv = Bateria.mv ?: b.bateriaMv
        bateriaVista.fijar(mv, Bateria.porcentaje(mv), Bateria.nivel)
        val conectado = b.estado == MechDogBle.Estado.CONECTADO
        radar.fijar(b.distanciaMm?.takeIf { conectado && System.currentTimeMillis() - b.distanciaT < 2500 && it < 4500 }, conectado)
        chipTxt.text = when (b.estado) {
            MechDogBle.Estado.CONECTADO -> "EN LÍNEA"; MechDogBle.Estado.CONECTANDO -> "ENLAZANDO"
            MechDogBle.Estado.BUSCANDO -> "BUSCANDO"; MechDogBle.Estado.DESCONECTADO -> "SIN ENLACE"
        }
        chipTxt.setTextColor(color)
        val a = Uso.animo()
        cara.modo = when {
            !conectado && b.estado != MechDogBle.Estado.DESCONECTADO -> CaraIArgos.Modo.BUSCANDO
            !conectado -> CaraIArgos.Modo.APAGADO
            a == Uso.Animo.DORMIDO -> CaraIArgos.Modo.DORMIDO
            else -> CaraIArgos.Modo.DESPIERTO
        }
        cara.colorOjos = when (a) {
            Uso.Animo.CONTENTO -> Color.rgb(0x3F, 0xE0, 0x8A); Uso.Animo.CANSADO -> Color.rgb(0xFF, 0x8A, 0x2A)
            Uso.Animo.ABURRIDO -> Color.rgb(0x4A, 0x5A, 0xC8); else -> Tema.AZUL
        }
        animoTxt.text = if (conectado) "ÁNIMO ▸ ${a.nombre.uppercase()}   VEL ▸ ${arrayOf("TORTUGA", "NORMAL", "RÁPIDO")[prefs.getInt("velocidad", 2) - 1]}"
            else "TOCA MI CARA · CONECTA PARA JUGAR"
        // aviso de batería
        val aviso = Bateria.mensaje()
        avisoBateria.visibility = if (aviso != null && b.estado == MechDogBle.Estado.CONECTADO) View.VISIBLE else View.GONE
        if (aviso != null) {
            avisoBateria.text = "▲  $aviso"
            avisoBateria.background = AvisoFranjas(
                if (Bateria.nivel == Bateria.Nivel.CRITICA) Color.rgb(0x7A, 0x12, 0x17) else Color.rgb(0x5A, 0x42, 0x00), dp(16).toFloat())
        }
        if (Bateria.nivel == Bateria.Nivel.CRITICA && paseo) alternarPaseo()
        // botones
        botonConectar.text = if (b.estado == MechDogBle.Estado.DESCONECTADO) "Conectar" else "Desconectar"
        botonPaseo.text = if (paseo) "◈ PASEO: ON" else "◈ PASEO"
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

    /** La palanca manda la dirección; al soltarla, alto. La cara mira hacia donde va. */
    private fun moverPalanca(dir: Int) {
        cara.mirar(dir)
        if (dir == 0) { MechDogBle.alto(); return }
        if (paseo) alternarPaseo()
        MechDogBle.enviar("CMD|3|$dir|$")
        Uso.toque()
        tutor?.notificar("mover")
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
            mostrar("◷ Llevo más de 12 minutos caminando: déjame descansar unos minutos para que no se calienten mis servos.")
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
        cara.mirar(dir)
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

    @SuppressLint("RestrictedApi")   // falso aviso de lint: dispatchKeyEvent es público en Activity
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

    private fun celda(alto: Int) = GridLayout.LayoutParams().apply {
        width = 0; height = dp(alto)
        columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
        setMargins(dp(4), dp(4), dp(4), dp(4))
    }

    companion object {
        /** Íconos de los trucos (mismo orden que EMOTES). */
        val ICONOS = arrayOf("◣", "◢", "▮", "◒", "▂", "◮", "◆", "▽", "◑", "✕", "⟷", "◌", "≡", "⇕", "⇔")
        /** Lista de emotes del firmware de fábrica (CMD|2|1|n|$), en el mismo orden. */
        val EMOTES = arrayOf(
            "Patada izq", "Patada der", "De pie", "Sentarse", "Echarse",
            "Dos patas", "Dar la pata", "Reverencia", "Asentir", "Boxeo",
            "Estirarse", "Hacer pis", "Lagartijas", "Balanceo ⇕", "Balanceo ⇔",
        )
    }
}

/** Versión de la app sin depender de BuildConfig (no está activado en el proyecto). */
object BuildConfigLite {
    fun version(c: android.content.Context): String =
        try { c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "?" } catch (_: Exception) { "?" }
}
