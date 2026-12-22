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
    /**
     * La actividad está fija en vertical, pero el teléfono puede ir acostado (en la mano o montado en el perro).
     * Con el acelerómetro se avisa a CameraX cómo está el teléfono, para que la IA reciba la imagen derecha.
     */
    private val orientacion by lazy {
        object : android.view.OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                Cara.giro = -when (o) { in 45..134 -> 90; in 135..224 -> 180; in 225..314 -> 270; else -> 0 }
                analisisUso?.targetRotation = when (o) {
                    in 45..134 -> android.view.Surface.ROTATION_270
                    in 135..224 -> android.view.Surface.ROTATION_180
                    in 225..314 -> android.view.Surface.ROTATION_90
                    else -> android.view.Surface.ROTATION_0
                }
            }
        }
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
        info = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0x99000000.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(24, 16, 24, 16)
            text = "Cargando modelo…"
        }
        val raiz = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(this@MainActivity.preview)
            addView(this@MainActivity.overlay)
            addView(info, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        }
        // Toque largo en el texto: cambia de modelo. (Ya no hay toque corto para hilos: se cambiaban sin querer.)
        info.setOnLongClickListener {
            idxModelo = (idxModelo + 1) % modelos.size
            recrear = true
            true
        }
        val dp = resources.displayMetrics.density
        fun fondo(c: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(c); cornerRadius = 12 * dp }
        botonIa = android.widget.Button(this).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setOnClickListener { Piloto.activar(!Piloto.activo); refrescarBotonIa() }
        }
        botonExplorar = android.widget.Button(this).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setOnClickListener { Piloto.fijarExplorar(!Piloto.explorar); refrescarBotonIa() }
        }
        botonMic = android.widget.Button(this).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setOnClickListener { Voz.fijarEscuchar(!Voz.escuchar); refrescarBotonIa() }
        }
        val alto = android.widget.Button(this).apply {
            text = "■ ALTO"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            background = fondo(Color.rgb(200, 30, 30))
            setOnClickListener { Piloto.activar(false); Piloto.parar("botón ALTO"); refrescarBotonIa() }
        }
        val barra = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            addView(botonIa, android.widget.LinearLayout.LayoutParams(0, (72 * dp).toInt(), 1f).apply { marginEnd = (8 * dp).toInt() })
            addView(botonExplorar, android.widget.LinearLayout.LayoutParams(0, (72 * dp).toInt(), 1f).apply { marginEnd = (8 * dp).toInt() })
            addView(botonMic, android.widget.LinearLayout.LayoutParams(0, (72 * dp).toInt(), 0.7f).apply { marginEnd = (8 * dp).toInt() })
            addView(alto, android.widget.LinearLayout.LayoutParams(0, (72 * dp).toInt(), 1f).apply { marginEnd = (8 * dp).toInt() })
            addView(android.widget.Button(this@MainActivity).apply {
                text = "😊"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                background = fondo(Color.rgb(0, 120, 150))
                setOnClickListener { mostrarCara(true) }
                // Toque largo: cambia de voz (Google 1-4, Kokoro, Piper).
                setOnLongClickListener { Voz.siguienteVoz(); true }
            }, android.widget.LinearLayout.LayoutParams(0, (72 * dp).toInt(), 0.5f).apply { marginEnd = (8 * dp).toInt() })
            addView(android.widget.Button(this@MainActivity).apply {
                text = "📷"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                background = fondo(Color.rgb(90, 60, 170))
                setOnClickListener { cambiarCamara() }
            }, android.widget.LinearLayout.LayoutParams(0, (72 * dp).toInt(), 0.5f))
        }
        raiz.addView(barra, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        // La cara tapa todo; tocarla regresa a la cámara. La IA sigue trabajando detrás.
        cara = Cara(this).apply {
            visibility = View.GONE
            setOnClickListener { mostrarCara(false) }
        }
        raiz.addView(cara, FrameLayout.LayoutParams(-1, -1))
        botonIa.tag = fondo(Color.rgb(30, 150, 70)) to fondo(Color.rgb(70, 70, 80))
        botonExplorar.tag = fondo(Color.rgb(30, 110, 180)) to fondo(Color.rgb(70, 70, 80))
        botonMic.tag = fondo(Color.rgb(140, 60, 170)) to fondo(Color.rgb(70, 70, 80))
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
            rotPantalla = camara.cameraInfo.getSensorRotationDegrees(android.view.Surface.ROTATION_0)
            analisisUso = analisis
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
            val texto = "${modelos[idxModelo].substringBefore("_int8")}  (toque largo: modelo)\nFPS %.1f   hilos %d\nIA %.0f ms · prep %.0f ms · total %.0f ms\nobjetos %d · personas %d · objetivo %s\nORDEN → %s\nBLE %s · batería %s · perro: %s (%s)\n🎤 %s\nweb %s".format(
                fps, opcionesHilos[idxHilos], det.msInfer, (tConv - tIni) / 1e6 + det.msPre,
                (tFin - tIni) / 1e6, res.size, personas, if (objetivoId > 0) "#$objetivoId" else "—", orden,
                if (MechDogBle.estado == MechDogBle.Estado.CONECTADO) "OK" else "NO",
                Extras.porcentaje()?.let { "$it%" } ?: "?",
                Piloto.nombreDir(), Piloto.motivo,
                if (Voz.escuchar) Voz.oido_texto.ifEmpty { "escuchando…" } else "micrófono apagado",
                urlWeb
            ) + (if (Platica.activa) "\n💬 plática: " + (if (Platica.pensando) "pensando…" else Platica.ultimo.ifEmpty { "te escucho" }) else "")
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
        if (orientacion.canDetectOrientation()) orientacion.enable()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) Voz.encender()
    }

    override fun onPause() {
        super.onPause()
        orientacion.disable()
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
        @Suppress("UNCHECKED_CAST")
        val fondos = botonIa.tag as Pair<android.graphics.drawable.Drawable, android.graphics.drawable.Drawable>
        val (verde, gris) = fondos
        botonIa.text = if (Piloto.activo) "IA manda: SÍ" else "IA manda: NO"
        botonIa.background = if (Piloto.activo) verde else gris
        @Suppress("UNCHECKED_CAST")
        val fondosE = botonExplorar.tag as Pair<android.graphics.drawable.Drawable, android.graphics.drawable.Drawable>
        botonExplorar.text = if (Piloto.explorar) "Explorar: SÍ" else "Explorar: NO"
        botonExplorar.background = if (Piloto.explorar) fondosE.first else fondosE.second
        @Suppress("UNCHECKED_CAST")
        val fondosM = botonMic.tag as Pair<android.graphics.drawable.Drawable, android.graphics.drawable.Drawable>
        botonMic.text = if (Voz.escuchar) "🎤 SÍ" else "🎤 NO"
        botonMic.background = if (Voz.escuchar) fondosM.first else fondosM.second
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

/** Dibuja las cajas con la misma escala FIT_CENTER que usa la vista previa. */
class Overlay(ctx: Context) : View(ctx) {
    private var dets: List<Pista> = emptyList()
    private var cajas: List<RectF> = emptyList()
    private var objetivo = -1
    private var fw = 1
    private var fh = 1
    private val lapiz = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 6f }
    private val fondo = Paint().apply { style = Paint.Style.FILL }
    private val letra = Paint().apply { color = Color.WHITE; textSize = 40f; isAntiAlias = true }

    fun actualizar(d: List<Pista>, enPantalla: Pair<List<RectF>, android.util.Size>, objetivoId: Int) {
        dets = d.toList(); cajas = enPantalla.first
        fw = enPantalla.second.width; fh = enPantalla.second.height
        objetivo = objetivoId; invalidate()
    }

    override fun onDraw(c: Canvas) {
        val s = minOf(width.toFloat() / fw, height.toFloat() / fh)
        val ox = (width - fw * s) / 2f
        val oy = (height - fh * s) / 2f
        for ((i, d) in dets.withIndex()) {
            val k = cajas.getOrNull(i) ?: continue
            val esObjetivo = d.id == objetivo
            var col = when {
                esObjetivo -> Color.rgb(0, 200, 255)
                d.clase == 0 -> Color.rgb(0, 220, 90)
                else -> Color.rgb(255, 170, 0)
            }
            // Perdido por el detector pero aún rastreado: más tenue.
            if (!d.visible) col = Color.argb(110, Color.red(col), Color.green(col), Color.blue(col))
            lapiz.color = col; fondo.color = col
            lapiz.strokeWidth = if (esObjetivo) 12f else 6f
            val r = RectF(ox + k.left * s, oy + k.top * s, ox + k.right * s, oy + k.bottom * s)
            c.drawRect(r, lapiz)
            val etiqueta = (if (esObjetivo) "OBJETIVO · " else "") +
                "%s #%d %.0f%%".format(Detector.CLASES[d.clase], d.id, d.score * 100)
            val ancho = letra.measureText(etiqueta) + 16
            c.drawRect(r.left, r.top - 48, r.left + ancho, r.top, fondo)
            c.drawText(etiqueta, r.left + 8, r.top - 12, letra)
        }
    }
}
