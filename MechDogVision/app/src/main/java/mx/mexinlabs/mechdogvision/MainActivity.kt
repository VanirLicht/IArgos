package mx.mexinlabs.mechdogvision

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.hardware.camera2.CaptureRequest
import android.util.Range
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    companion object {
        const val ACCION_ALTO = "mx.mexinlabs.mechdogvision.ALTO"
        const val ACCION_IA_ON = "mx.mexinlabs.mechdogvision.IA_ON"
        const val ACCION_IA_OFF = "mx.mexinlabs.mechdogvision.IA_OFF"
        const val ACCION_EXPLORAR_ON = "mx.mexinlabs.mechdogvision.EXPLORAR_ON"
        const val ACCION_EXPLORAR_OFF = "mx.mexinlabs.mechdogvision.EXPLORAR_OFF"
        /** Prueba de caras: am broadcast -a mx.mexinlabs.mechdogvision.CARA --es a RISA */
        const val ACCION_CARA = "mx.mexinlabs.mechdogvision.CARA"
    }

    private lateinit var preview: PreviewView
    private lateinit var overlay: Overlay
    private lateinit var info: TextView
    private val hiloAnalisis = Executors.newSingleThreadExecutor()
    private var detector: Detector? = null
    private val opcionesHilos = intArrayOf(6, 4, 3)
    @Volatile private var idxHilos = 0
    // benchmark_model en el Redmi 9 (XNNPACK, 6 hilos) y mAP50 en coco128:
    //   11s 320: 47 ms, 0.655 · 11s 416: 75 ms, 0.692 · 11n 416: 36 ms, 0.590 · 11n 320: ~25 ms, 0.523
    private val modelos = arrayOf(
        // El perro camina lento: primero precisión.
        "yolo11s_416_int8_c128.tflite", "yolo11s_320_int8_c128.tflite",
        "yolo11n_416_int8_c128.tflite", "yolo11n_320_int8_c128.tflite",
    )
    @Volatile private var idxModelo = 0
    private var ultimoGuardado = 0L
    @Volatile private var recrear = true
    private val rastreador = Rastreador()
    /** Persona elegida como objetivo: se mantiene mientras su pista viva aunque haya otras más grandes. */
    private var objetivoId = -1
    /** Rotación sensor -> pantalla vertical (la vista previa siempre se dibuja así). */
    @Volatile private var rotPantalla = 90
    private var rotAnterior = -1
    private var analisisUso: ImageAnalysis? = null
    private var camaraInfo: androidx.camera.core.CameraInfo? = null
    private var vistaUso: Preview? = null
    /**
     * Orientación por gravedad (no con el detector de Android, que deja de responder cuando el teléfono va casi
     * acostado, como montado en el lomo del perro). Gira la pantalla de visión y le dice a la cámara cómo está
     * el teléfono, para que la IA reciba la imagen derecha. giro = 0/90/180/270 (como Surface.ROTATION_x).
     */
    @Volatile private var giro = -1
    private var giroCandidato = -1
    private var giroDesde = 0L
    private val gx = FloatArray(3)
    private val prefsVision by lazy { getSharedPreferences("iargos", MODE_PRIVATE) }
    private val sensores by lazy { getSystemService(SENSOR_SERVICE) as android.hardware.SensorManager }
    private val escuchaGravedad = object : android.hardware.SensorEventListener {
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        override fun onSensorChanged(e: android.hardware.SensorEvent) {
            if (e.sensor.type == android.hardware.Sensor.TYPE_ACCELEROMETER) for (i in 0..2) gx[i] += 0.15f * (e.values[i] - gx[i])
            else for (i in 0..2) gx[i] = e.values[i]
            val fijo = prefsVision.getInt("giro_fijo", -1)
            if (fijo >= 0) { aplicarGiro(fijo); return }
            // Casi plano (menos de ~9° de inclinación): no se puede saber, se queda como estaba.
            if (kotlin.math.hypot(gx[0], gx[1]) < 1.5f) return
            var ang = Math.toDegrees(kotlin.math.atan2(gx[0].toDouble(), gx[1].toDouble())).toFloat()
            if (ang < 0) ang += 360f
            // Histéresis: no cambia mientras siga a menos de 60° de la orientación actual (el perro se sacude al caminar).
            if (giro >= 0 && abs(((ang - giro + 540f) % 360f) - 180f) < 60f) { giroCandidato = -1; return }
            val q = (Math.round(ang / 90f) % 4) * 90
            val ahora = android.os.SystemClock.uptimeMillis()
            if (q != giroCandidato) { giroCandidato = q; giroDesde = ahora; return }
            if (ahora - giroDesde > 500) aplicarGiro(q)
        }
    }

    private fun aplicarGiro(q: Int) {
        if (q == giro) return
        giro = q
        requestedOrientation = when (q) {
            90 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            180 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            270 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        actualizarRotacion()
        if (::botonGiro.isInitialized) refrescarBotonGiro()
    }

    /** La IA siempre recibe la imagen según la gravedad; las cajas se dibujan según cómo quedó la pantalla. */
    @Suppress("DEPRECATION")
    private fun actualizarRotacion() {
        val q = if (giro < 0) 0 else giro
        analisisUso?.targetRotation = when (q) {
            90 -> android.view.Surface.ROTATION_90; 180 -> android.view.Surface.ROTATION_180
            270 -> android.view.Surface.ROTATION_270; else -> android.view.Surface.ROTATION_0
        }
        val disp = windowManager.defaultDisplay.rotation
        vistaUso?.targetRotation = disp
        captura?.targetRotation = analisisUso?.targetRotation ?: disp
        camaraInfo?.let { rotPantalla = it.getSensorRotationDegrees(disp) }
        // Si el teléfono no deja voltear la pantalla (p. ej. vertical de cabeza), la cara se gira a mano.
        Cara.giro = -(((q - disp * 90) % 360 + 360) % 360)
    }

    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c)
        actualizarRotacion()
        overlay.invalidate()
    }

    private lateinit var botonGiro: android.widget.Button
    private fun refrescarBotonGiro() {
        val fijo = prefsVision.getInt("giro_fijo", -1)
        botonGiro.text = if (fijo < 0) "⟲ AUTO" + (if (giro >= 0) " ${giro}°" else "") else "⟲ ${fijo}°"
    }

    private var ultimoErrorX = 0f
    /** Sin persona: hay algo grande justo enfrente y abajo en la imagen (silla, mueble...). */
    private var obstaculoVisual = false
    private lateinit var botonIa: android.widget.Button
    private lateinit var botonExplorar: android.widget.Button
    private lateinit var botonMic: android.widget.Button
    private lateinit var cara: Cara
    private var captura: androidx.camera.core.ImageCapture? = null
    /** Cámara frontal (la pantalla con los ojos mira hacia donde ve) o trasera. Se recuerda. */
    @Volatile private var frontal = false

    private fun cambiarCamara() {
        frontal = !frontal
        getSharedPreferences("iargos", MODE_PRIVATE).edit().putBoolean("frontal", frontal).apply()
        iniciarCamara()
        mostrarCara(frontal)
        Voz.decir(if (frontal) "Ahora veo con la cámara de enfrente." else "Ahora veo con la cámara de atrás.")
    }
    private var ultimoJpeg = 0L

    /**
     * Órdenes desde la PC por ADB Wi-Fi (el teléfono va montado y MIUI no deja tocar la pantalla remotamente):
     *   adb shell am broadcast -a mx.mexinlabs.mechdogvision.ALTO   (también IA_ON / IA_OFF)
     */
    private val remoto = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: android.content.Intent) {
            when (i.action) {
                ACCION_ALTO -> { Piloto.activar(false); Piloto.parar("ALTO desde la PC") }
                ACCION_IA_ON -> Piloto.activar(true)
                ACCION_IA_OFF -> Piloto.activar(false)
                ACCION_EXPLORAR_ON -> Piloto.fijarExplorar(true)
                ACCION_EXPLORAR_OFF -> Piloto.fijarExplorar(false)
                ACCION_CARA -> {
                    mostrarCara(true)
                    runCatching { Cara.Animo.valueOf(i.getStringExtra("a") ?: "NORMAL") }.getOrNull()?.let { Cara.animo(it, 8000) }
                }
            }
            refrescarBotonIa()
        }
    }

    private var cuadros = 0
    private val urlWeb by lazy { Servidor.url() }
    private var t0Ventana = System.nanoTime()
    private var fps = 0.0

    private val pedirCamara =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) iniciarCamara() else info.text = "Sin permiso de cámara"
            revisarMicrofono()
        }
    private val pedirMicrofono =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) Voz.encender() else Voz.decir("Sin permiso de micrófono no puedo oír órdenes.")
            revisarMusica()
        }
    private val permisoMusica =
        if (android.os.Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_AUDIO"
        else Manifest.permission.READ_EXTERNAL_STORAGE
    private val pedirMusica =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            Log.i("MechDogFiesta", "permiso de música=$ok, canciones=${Fiesta.canciones().size}")
            Voz.reiniciarOido() // para que reconozca los nombres de las canciones
        }

    /** Leer la carpeta Música/IArgos del teléfono. */
    private fun revisarMusica() {
        if (ContextCompat.checkSelfPermission(this, permisoMusica) != PackageManager.PERMISSION_GRANTED)
            pedirMusica.launch(permisoMusica)
        else Log.i("MechDogFiesta", "canciones=${Fiesta.canciones().map { it.name }}")
    }

    private fun revisarMicrofono() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) { Voz.encender(); revisarMusica() } else pedirMicrofono.launch(Manifest.permission.RECORD_AUDIO)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // El benchmark mostró que con la pantalla apagada MIUI baja el CPU de ~48 a ~11 FPS.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        getExternalFilesDir("debug")?.let { Piloto.bitacora = java.io.File(it, "piloto.log") }
        Voz.iniciar(this)
        Fiesta.iniciar(this)
        Extras.iniciar(this)
        Profundidad.iniciar(this)
        Platica.iniciar(this)
        Extras.tomarFoto = { motivo -> runOnUiThread { tomarFoto(motivo) } }
        Comandos.alternarCara = { runOnUiThread { mostrarCara(cara.visibility != View.VISIBLE) } }
        Comandos.cambiarCamara = { runOnUiThread { cambiarCamara() } }
        frontal = getSharedPreferences("iargos", MODE_PRIVATE).getBoolean("frontal", false)
        Servidor.iniciar()
        Voz.alOir = { frase ->
            runOnUiThread {
                if (!Comandos.ejecutar(frase) { refrescarBotonIa() }) {
                    Log.i("MechDogVoz", "no entendí: $frase")
                    Cara.animo(if (Math.random() < 0.5) Cara.Animo.EN_BLANCO else Cara.Animo.DUDA, 1800)
                }
            }
        }

        preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        overlay = Overlay(this)
        val dp = resources.displayMetrics.density
        info = TextView(this).apply {
            setTextColor(Tema.TEXTO)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Tema.MONO
            setLineSpacing(0f, 1.15f)
            background = Chaflan(Color.argb(205, 17, 18, 20), Color.argb(160, 17, 18, 20), Color.argb(150, 0xF2, 0xB7, 0x05),
                12 * dp, 1 * dp, brillo = false, acento = Tema.AMARILLO, grosorAcento = 2 * dp)
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            text = "◆ IARGOS·VISIÓN\nCargando modelo…"
        }
        val raiz = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(this@MainActivity.preview)
            addView(this@MainActivity.overlay)
            addView(info, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                setMargins((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), 0)
            })
        }
        // Toque largo en el panel: cambia de modelo.
        info.setOnLongClickListener {
            idxModelo = (idxModelo + 1) % modelos.size
            recrear = true
            true
        }
        fun boton(txt: String, tam: Float = 14f, accion: () -> Unit) = Tema.boton(this, txt, Tema.Estilo.GRAFITO, tam) { accion() }.apply {
            typeface = Tema.TITULO; letterSpacing = 0.04f
        }
        botonIa = boton("IA", 15f) { Piloto.activar(!Piloto.activo); refrescarBotonIa() }
        botonExplorar = boton("EXPLORAR") { Piloto.fijarExplorar(!Piloto.explorar); refrescarBotonIa() }
        botonMic = boton("MIC") { Voz.fijarEscuchar(!Voz.escuchar); refrescarBotonIa() }
        val alto = Tema.boton(this, "■  ALTO", Tema.Estilo.PELIGRO, 17f) {
            Piloto.activar(false); Piloto.parar("botón ALTO"); refrescarBotonIa()
        }.apply { typeface = Tema.TITULO; letterSpacing = 0.12f }
        val botonCara = boton("◐ CARA") { mostrarCara(true) }.apply {
            // Toque largo: cambia de voz (Google 1-4, Kokoro, Piper).
            setOnLongClickListener { Voz.siguienteVoz(); true }
        }
        val botonCam = boton("⇄ CÁMARA") { cambiarCamara() }
        botonGiro = boton("⟲ AUTO") {
            // AUTO → 0° → 90° → 180° → 270° → AUTO (fijo sirve si el teléfono va totalmente plano)
            val orden = intArrayOf(-1, 0, 90, 180, 270)
            val fijo = prefsVision.getInt("giro_fijo", -1)
            val sig = orden[(orden.indexOf(fijo) + 1) % orden.size]
            prefsVision.edit().putInt("giro_fijo", sig).apply()
            if (sig >= 0) { giro = -2; aplicarGiro(sig) } else { giroCandidato = -1 }
            refrescarBotonGiro()
        }
        refrescarBotonGiro()
        val m = (6 * dp).toInt()
        fun lp(peso: Float, ultimo: Boolean = false) = android.widget.LinearLayout.LayoutParams(0, (54 * dp).toInt(), peso).apply { if (!ultimo) marginEnd = m }
        val fila1 = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            addView(botonIa, lp(1f)); addView(botonExplorar, lp(1.2f)); addView(botonMic, lp(0.8f)); addView(alto, lp(1.3f, true))
        }
        val fila2 = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setPadding(0, m, 0, 0)
            addView(botonCara, lp(1f)); addView(botonCam, lp(1.2f)); addView(botonGiro, lp(1.2f, true))
        }
        val barra = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.argb(235, 10, 11, 13), Color.argb(150, 10, 11, 13), Color.TRANSPARENT))
            addView(fila1); addView(fila2)
        }
        raiz.addView(barra, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        // La cara tapa todo; tocarla regresa a la cámara. La IA sigue trabajando detrás.
        cara = Cara(this).apply {
            visibility = View.GONE
            setOnClickListener { mostrarCara(false) }
        }
        raiz.addView(cara, FrameLayout.LayoutParams(-1, -1))
        refrescarBotonIa()
        setContentView(raiz)
        Tema.respetarBarras(this, raiz)
        if (frontal) mostrarCara(true)

        val filtro = android.content.IntentFilter().apply {
            addAction(ACCION_ALTO); addAction(ACCION_IA_ON); addAction(ACCION_IA_OFF)
            addAction(ACCION_EXPLORAR_ON); addAction(ACCION_EXPLORAR_OFF); addAction(ACCION_CARA)
        }
        ContextCompat.registerReceiver(this, remoto, filtro, ContextCompat.RECEIVER_EXPORTED)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) { iniciarCamara(); revisarMicrofono() } else pedirCamara.launch(Manifest.permission.CAMERA)
    }

    private fun iniciarCamara() {
        val futuro = ProcessCameraProvider.getInstance(this)
        futuro.addListener({
            val proveedor = futuro.get()
            val selector43 = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            val vistaB = Preview.Builder().setResolutionSelector(selector43)
            calidad(vistaB)
            val vista = vistaB.build()
                .also { it.surfaceProvider = preview.surfaceProvider }
            val analisisB = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                android.util.Size(640, 480),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        ).build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            calidad(analisisB)
            val analisis = analisisB.build()
            analisis.setAnalyzer(hiloAnalisis, ::analizar)
            proveedor.unbindAll()
            val cap = androidx.camera.core.ImageCapture.Builder()
                .setCaptureMode(androidx.camera.core.ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
            var sel = if (frontal) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            if (!proveedor.hasCamera(sel)) { frontal = false; sel = CameraSelector.DEFAULT_BACK_CAMERA }
            val camara = try {
                proveedor.bindToLifecycle(this, sel, vista, analisis, cap)
                    .also { captura = cap }
            } catch (e: Exception) {
                // Si el teléfono no aguanta los tres usos a la vez, sin fotos (las fotos salen de la IA).
                Log.w("MechDogVision", "sin captura de fotos: ${e.message}")
                proveedor.unbindAll(); captura = null
                proveedor.bindToLifecycle(this, sel, vista, analisis)
            }
            camaraInfo = camara.cameraInfo; vistaUso = vista
            analisisUso = analisis
            actualizarRotacion()
        }, ContextCompat.getMainExecutor(this))
    }

    /**
     * Ajustes de la cámara: hasta 30 FPS pero dejando bajar a 15 para exponer más en lugares oscuros,
     * reducción de ruido y nitidez en calidad alta, autoenfoque continuo.
     */
    @android.annotation.SuppressLint("UnsafeOptInUsageError")
    private fun <T> calidad(b: androidx.camera.core.ExtendableBuilder<T>) {
        androidx.camera.camera2.interop.Camera2Interop.Extender(b)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(15, 30))
            .setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
            .setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
    }

    /** Guarda cada 5 s la imagen exacta que recibe la IA (para revisarla por ADB). */
    private fun guardarEntrada(det: Detector, res: List<Deteccion>) {
        val ahora = System.currentTimeMillis()
        if (ahora - ultimoGuardado < 5000) return
        ultimoGuardado = ahora
        val dir = getExternalFilesDir("debug") ?: return
        java.io.FileOutputStream(java.io.File(dir, "entrada.png")).use {
            det.lienzo.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        Log.i("MechDogVision", "dets: " + res.joinToString { "%s %.2f".format(Detector.CLASES[it.clase], it.score) })
    }

    private var ultimoAnalisis = 0L

    private fun analizar(img: ImageProxy) {
        // Plática: la visión baja a ~1 cuadro por segundo para dejarle el CPU al modelo de lenguaje.
        if (Platica.activa && System.currentTimeMillis() - ultimoAnalisis < 1000) { img.close(); return }
        ultimoAnalisis = System.currentTimeMillis()
        try {
            if (recrear) {
                detector?.cerrar()
                detector = Detector(this, modelos[idxModelo], opcionesHilos[idxHilos])
                recrear = false
                rastreador.reiniciar(); objetivoId = -1
                cuadros = 0; t0Ventana = System.nanoTime()
            }
            val det = detector ?: return
            val tIni = System.nanoTime()
            val crudo = img.toBitmap()
            val rot = img.imageInfo.rotationDegrees
            val fw = if (rot % 180 != 0) crudo.height else crudo.width
            val fh = if (rot % 180 != 0) crudo.width else crudo.height
            if (rot != rotAnterior) {
                // Cambió la orientación del teléfono: las cajas viejas ya no sirven.
                rotAnterior = rot
                rastreador.reiniciar(); objetivoId = -1
            }
            val tConv = System.nanoTime()
            // Umbral bajo (0.15): el rastreador solo crea objetos con >= 0.40, pero mantiene los ya vistos
            // con detecciones débiles. Así no "suelta" a alguien porque un cuadro bajó la confianza.
            val crudas = det.detectar(crudo, rot, 0.15f)
            Profundidad.medir(crudo, rot) // en su propio hilo, solo si va caminando
            val res = rastreador.actualizar(crudas)
            val orden = decidir(res, fw, fh)
            Piloto.cuadro(orden, ultimoErrorX, obstaculoVisual)
            val obj = res.firstOrNull { it.id == objetivoId }
            val vistaX = Extras.Vista(
                personas = res.count { it.clase == 0 && it.visible && it.confirmada },
                idsPersonas = res.filter { it.clase == 0 && it.confirmada }.map { it.id }.toSet(),
                objetivo = obj?.let { RectF(it.caja) }, objetivoId = objetivoId,
                w = fw, h = fh,
                clases = res.filter { it.visible && it.confirmada }.map { it.clase }.toSet(),
                errorX = ultimoErrorX,
            )
            runOnUiThread { Extras.cuadro(vistaX) }
            if (Extras.quiereFirma && obj != null) Extras.firmaDesde(det.lienzo, obj.caja, fw, fh)
            // Cámara para el control web: solo si alguien la está viendo.
            val ahoraMs = System.currentTimeMillis()
            if (ahoraMs - Servidor.pidieronCamara < 3000 && ahoraMs - ultimoJpeg > 200) {
                ultimoJpeg = ahoraMs
                val bos = java.io.ByteArrayOutputStream()
                det.lienzo.compress(Bitmap.CompressFormat.JPEG, 70, bos)
                Servidor.jpeg = bos.toByteArray()
            }
            guardarEntrada(det, crudas)
            val tFin = System.nanoTime()

            cuadros++
            val dt = (tFin - t0Ventana) / 1e9
            if (dt >= 1.0) {
                fps = cuadros / dt
                Extras.fps = fps
                cuadros = 0; t0Ventana = tFin
                Log.i(
                    "MechDogVision",
                    "modelo=${modelos[idxModelo].substringBefore("_int8")} fps=%.1f hilos=%d conv=%.1f pre=%.1f infer=%.1f post=%.1f total=%.1f det=%d orden=%s".format(
                        fps, opcionesHilos[idxHilos], (tConv - tIni) / 1e6, det.msPre, det.msInfer,
                        det.msPost, (tFin - tIni) / 1e6, res.size, orden
                    )
                )
            }
            val personas = res.count { it.clase == 0 }
            val ble = MechDogBle.estado == MechDogBle.Estado.CONECTADO
            val texto = buildString {
                append("◆ IARGOS·VISIÓN   %s   ▸ %.1f FPS\n".format(modelos[idxModelo].substringBefore("_int8").uppercase(), fps))
                append("IA %3.0f ms · PREP %3.0f ms · TOTAL %3.0f ms\n".format(det.msInfer, (tConv - tIni) / 1e6 + det.msPre, (tFin - tIni) / 1e6))
                append("OBJ %d · PERSONAS %d · OBJETIVO %s\n".format(res.size, personas, if (objetivoId > 0) "#%02d".format(objetivoId) else "—"))
                append("ORDEN ▸ $orden\n")
                append("BLE %s · BAT %s · %s\n".format(if (ble) "OK" else "--", Extras.porcentaje()?.let { "$it%" } ?: "?", Piloto.nombreDir().uppercase()))
                append("MIC ▸ " + (if (Voz.escuchar) Voz.oido_texto.ifEmpty { "escuchando…" } else "apagado"))
                if (Platica.activa) append("\nCHAT ▸ " + (if (Platica.pensando) "pensando…" else Platica.ultimo.ifEmpty { "te escucho" }))
                append("\nWEB ▸ $urlWeb")
            }
            runOnUiThread {
                overlay.actualizar(res, enPantalla(res, rot, fw, fh, crudo.width, crudo.height), objetivoId)
                info.text = texto
                refrescarBotonIa()
            }
        } catch (e: Exception) {
            Log.e("MechDogVision", "error", e)
            runOnUiThread { info.text = "Error: ${e.message}" }
        } finally {
            img.close()
        }
    }

    /**
     * Las cajas están en el marco "derecho" (como ve la IA); la vista previa se dibuja en vertical.
     * Se gira cada caja la diferencia entre ambas rotaciones. Devuelve cajas en el marco vertical y su tamaño.
     */
    private fun enPantalla(res: List<Pista>, rot: Int, fw: Int, fh: Int, sw: Int, sh: Int): Pair<List<RectF>, android.util.Size> {
        val d = ((rot - rotPantalla) % 360 + 360) % 360
        val pw = if (rotPantalla % 180 != 0) sh else sw
        val ph = if (rotPantalla % 180 != 0) sw else sh
        val m = android.graphics.Matrix().apply {
            postTranslate(-fw / 2f, -fh / 2f)
            postRotate(-d.toFloat())
            postTranslate(pw / 2f, ph / 2f)
        }
        return res.map { RectF(it.caja).also { c -> m.mapRect(c) } } to android.util.Size(pw, ph)
    }

    override fun onResume() {
        super.onResume()
        val sg = sensores.getDefaultSensor(android.hardware.Sensor.TYPE_GRAVITY)
            ?: sensores.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
        sg?.let { sensores.registerListener(escuchaGravedad, it, android.hardware.SensorManager.SENSOR_DELAY_UI) }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) Voz.encender()
    }

    override fun onPause() {
        super.onPause()
        sensores.unregisterListener(escuchaGravedad)
        Voz.apagar()
        // Si la pantalla de visión deja de estar al frente, la IA deja de mandar.
        Piloto.activar(false)
    }

    private fun mostrarCara(si: Boolean) {
        cara.visibility = if (si) View.VISIBLE else View.GONE
        if (si) cara.invalidate()
    }

    /** Foto con la cámara trasera a la galería (Imágenes/IArgos). Si no hay captura, guarda lo que ve la IA. */
    private fun tomarFoto(motivo: String) {
        val nombre = "IArgos_${motivo}_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
        val valores = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, nombre)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (android.os.Build.VERSION.SDK_INT >= 29)
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/IArgos")
        }
        try { android.media.MediaActionSound().play(android.media.MediaActionSound.SHUTTER_CLICK) } catch (_: Exception) {}
        val cap = captura
        if (cap != null) {
            val opciones = androidx.camera.core.ImageCapture.OutputFileOptions.Builder(
                contentResolver, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, valores
            ).build()
            cap.takePicture(opciones, ContextCompat.getMainExecutor(this),
                object : androidx.camera.core.ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(r: androidx.camera.core.ImageCapture.OutputFileResults) {
                        Log.i("MechDogVision", "foto guardada: ${r.savedUri}")
                        if (motivo == "foto") { Voz.decir("¡Listo, quedó bonita!"); Cara.animo(Cara.Animo.ORGULLOSO, 3000) }
                    }
                    override fun onError(e: androidx.camera.core.ImageCaptureException) {
                        Log.w("MechDogVision", "foto falló: ${e.message}")
                        if (motivo == "foto") Voz.decir("No pude tomar la foto.")
                    }
                })
        } else {
            hiloAnalisis.execute {
                try {
                    val bmp = detector?.lienzo ?: return@execute
                    val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, valores) ?: return@execute
                    contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    if (motivo == "foto") Voz.decir("¡Listo, quedó bonita!")
                } catch (e: Exception) { Log.w("MechDogVision", "foto: ${e.message}") }
            }
        }
    }

    private fun refrescarBotonIa() {
        fun pintar(b: android.widget.Button, on: Boolean, estiloOn: Tema.Estilo, txtOn: String, txtOff: String) {
            b.text = if (on) txtOn else txtOff
            b.background = Tema.fondoBoton(this, if (on) estiloOn else Tema.Estilo.GRAFITO)
            b.setTextColor(if (on) estiloOn.texto else Tema.TEXTO_SUAVE)
        }
        pintar(botonIa, Piloto.activo, Tema.Estilo.PRINCIPAL, "◆ IA: ON", "◇ IA: OFF")
        pintar(botonExplorar, Piloto.explorar, Tema.Estilo.AZUL, "⌖ EXPLORAR", "⌖ EXPLORAR")
        pintar(botonMic, Voz.escuchar, Tema.Estilo.ACERO, "◉ MIC", "○ MIC")
    }

    /** Lógica de la sección 4 de la propuesta: qué le mandaría al MechDog. */
    private fun decidir(res: List<Pista>, w: Int, h: Int): String {
        // Objetivo fijo: si la persona elegida sigue rastreada, se sigue a ella aunque haya otras.
        val clase = Extras.claseObjetivo
        var p = res.firstOrNull { it.id == objetivoId && it.clase == clase }
        if (p == null) {
            p = res.filter { it.clase == clase && it.visible }.maxByOrNull { it.caja.width() * it.caja.height() }
            objetivoId = p?.id ?: -1
        }
        if (p == null) {
            ultimoErrorX = 0f
            // Obstáculo visual: algo detectado, centrado, que llega a la parte baja y ocupa buena altura.
            obstaculoVisual = res.any {
                it.visible && it.caja.centerX() / w in 0.25f..0.75f &&
                    it.caja.bottom / h > 0.7f && it.caja.height() / h > 0.3f
            }
            return "PATROL_SCAN"
        }
        obstaculoVisual = false
        val errorX = p.caja.centerX() / w - 0.5f
        ultimoErrorX = errorX
        val area = p.caja.width() * p.caja.height() / (w * h)
        if (clase != 0) {
            // Pelota: es chica; llegó cuando ya está abajo en la imagen (enfrente de las patas).
            return when {
                abs(errorX) > 0.15f -> if (errorX < 0) "TURN_LEFT" else "TURN_RIGHT"
                p.caja.bottom / h < 0.9f -> "WALK_FORWARD"
                else -> "POSE_INTERACT"
            }
        }
        return when {
            abs(errorX) > 0.15f -> if (errorX < 0) "TURN_LEFT" else "TURN_RIGHT"
            // Llegó: la persona ocupa mucho del cuadro o ya casi no cabe a lo alto (cámara baja, persona cerca).
            // Se acerca más que antes: el ultrasónico (35 cm) es quien decide al final que ya llegó.
            area < 0.45f && p.caja.height() / h < 0.97f -> "WALK_FORWARD"
            else -> "POSE_INTERACT"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(remoto)
        if (isFinishing) { Platica.salir(false); Voz.cerrar() }
        hiloAnalisis.execute { detector?.cerrar() }
        hiloAnalisis.shutdown()
    }
}

/**
 * HUD de la visión: dibuja las detecciones como miras (esquinas, no cajas completas) con la misma escala
 * FIT_CENTER que la vista previa, una retícula al centro, marcas en las esquinas del cuadro y una línea de
 * barrido. El objetivo lleva un rombo de "fijado".
 */
class Overlay(ctx: Context) : View(ctx) {
    private var dets: List<Pista> = emptyList()
    private var cajas: List<RectF> = emptyList()
    private var objetivo = -1
    private var fw = 1
    private var fh = 1
    private val d = ctx.resources.displayMetrics.density
    private val lapiz = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.SQUARE }
    private val relleno = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letra = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Tema.MONO; textSize = 11.5f * d }
    private val camino = android.graphics.Path()

    fun actualizar(dl: List<Pista>, enPantalla: Pair<List<RectF>, android.util.Size>, objetivoId: Int) {
        dets = dl.toList(); cajas = enPantalla.first
        fw = enPantalla.second.width; fh = enPantalla.second.height
        objetivo = objetivoId; invalidate()
    }

    private fun esquinas(c: Canvas, r: RectF, largo: Float) {
        val l = minOf(largo, r.width() / 2.5f, r.height() / 2.5f)
        c.drawLine(r.left, r.top, r.left + l, r.top, lapiz); c.drawLine(r.left, r.top, r.left, r.top + l, lapiz)
        c.drawLine(r.right, r.top, r.right - l, r.top, lapiz); c.drawLine(r.right, r.top, r.right, r.top + l, lapiz)
        c.drawLine(r.left, r.bottom, r.left + l, r.bottom, lapiz); c.drawLine(r.left, r.bottom, r.left, r.bottom - l, lapiz)
        c.drawLine(r.right, r.bottom, r.right - l, r.bottom, lapiz); c.drawLine(r.right, r.bottom, r.right, r.bottom - l, lapiz)
    }

    override fun onDraw(c: Canvas) {
        val s = minOf(width.toFloat() / fw, height.toFloat() / fh)
        val ox = (width - fw * s) / 2f
        val oy = (height - fh * s) / 2f
        val marco = RectF(ox, oy, ox + fw * s, oy + fh * s)
        val t = android.os.SystemClock.uptimeMillis()
        // marco de la cámara y barrido
        lapiz.color = Color.argb(150, 0xF2, 0xB7, 0x05); lapiz.strokeWidth = 2 * d
        esquinas(c, RectF(marco.left + 8 * d, marco.top + 8 * d, marco.right - 8 * d, marco.bottom - 8 * d), 26 * d)
        val yb = marco.top + (t % 3200) / 3200f * marco.height()
        relleno.shader = android.graphics.LinearGradient(0f, yb - 40 * d, 0f, yb, Color.TRANSPARENT, Color.argb(45, 0x2F, 0x7B, 0xFF), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(marco.left, yb - 40 * d, marco.right, yb, relleno); relleno.shader = null
        // retícula central
        val cx = marco.centerX(); val cy = marco.centerY()
        lapiz.color = Color.argb(120, 0xE8, 0xEB, 0xEE); lapiz.strokeWidth = 1.2f * d
        c.drawLine(cx - 22 * d, cy, cx - 8 * d, cy, lapiz); c.drawLine(cx + 8 * d, cy, cx + 22 * d, cy, lapiz)
        c.drawLine(cx, cy - 22 * d, cx, cy - 8 * d, lapiz); c.drawLine(cx, cy + 8 * d, cx, cy + 22 * d, lapiz)
        relleno.color = Color.argb(160, 0xF2, 0xB7, 0x05); c.drawCircle(cx, cy, 2 * d, relleno)

        for ((i, p) in dets.withIndex()) {
            val k = cajas.getOrNull(i) ?: continue
            val esObjetivo = p.id == objetivo
            var col = when {
                esObjetivo -> Tema.AMARILLO
                p.clase == 0 -> Color.rgb(0x3F, 0xE0, 0x8A)
                else -> Color.rgb(0x2F, 0x9B, 0xFF)
            }
            if (!p.visible) col = Color.argb(110, Color.red(col), Color.green(col), Color.blue(col))
            val r = RectF(ox + k.left * s, oy + k.top * s, ox + k.right * s, oy + k.bottom * s)
            // velo tenue y esquinas
            relleno.color = Color.argb(if (esObjetivo) 34 else 18, Color.red(col), Color.green(col), Color.blue(col))
            c.drawRect(r, relleno)
            lapiz.color = col; lapiz.strokeWidth = (if (esObjetivo) 4f else 2.5f) * d
            esquinas(c, r, 22 * d)
            if (esObjetivo) {
                // rombo de fijado que late, con líneas al borde de la caja
                val rc = (9 + 3 * kotlin.math.sin(t / 180.0)).toFloat() * d
                camino.reset()
                camino.moveTo(r.centerX(), r.centerY() - rc); camino.lineTo(r.centerX() + rc, r.centerY())
                camino.lineTo(r.centerX(), r.centerY() + rc); camino.lineTo(r.centerX() - rc, r.centerY()); camino.close()
                lapiz.strokeWidth = 2 * d; c.drawPath(camino, lapiz)
                lapiz.strokeWidth = 1 * d
                c.drawLine(r.left, r.centerY(), r.centerX() - rc - 4 * d, r.centerY(), lapiz)
                c.drawLine(r.centerX() + rc + 4 * d, r.centerY(), r.right, r.centerY(), lapiz)
            }
            // etiqueta: placa con esquina cortada
            val etiqueta = (if (esObjetivo) "◆ FIJADO · " else "") +
                "%s %02d · %.0f%%".format(Detector.CLASES[p.clase].uppercase(), p.id, p.score * 100)
            val ancho = letra.measureText(etiqueta) + 16 * d
            val alto = 20 * d
            val y0 = if (r.top - alto - 3 * d > marco.top) r.top - alto - 3 * d else r.top + 3 * d
            val placa = RectF(r.left, y0, r.left + ancho, y0 + alto)
            relleno.color = col
            c.drawPath(caminoChaflan(placa, 6 * d), relleno)
            letra.color = Tema.NEGRO
            c.drawText(etiqueta, placa.left + 8 * d, placa.bottom - 6 * d, letra)
        }
        if (isAttachedToWindow) postInvalidateDelayed(50)
    }
}
