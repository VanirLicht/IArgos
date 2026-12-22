package mx.mexinlabs.mechdogvision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.Executors

/**
 * "Ve" qué tan cerca están las cosas con una sola cámara (MiDaS v2 de Qualcomm AI Hub, int8, 256x256).
 * La salida es profundidad relativa (más alto = más cerca), sin metros. Se compara contra el piso que está
 * justo enfrente de las patas: si a media altura hay algo igual de cerca que ese piso, es un estorbo.
 * Corre en su propio hilo, solo cuando el perro camina, unas 2-4 veces por segundo.
 */
object Profundidad {
    private const val TAG = "MechDogProf"
    private const val MODELO = "midas_w8a8.tflite"
    private const val T = 256
    /** Estorbo si la franja media llega a esta fracción de lo cerca que está el piso de enfrente. */
    private const val UMBRAL = 0.88f

    private val hilo = Executors.newSingleThreadExecutor()
    @Volatile private var ocupado = false
    private var motor = 0L
    private var entrada: ByteBuffer? = null
    private var salida: ByteBuffer? = null
    private val lienzo = Bitmap.createBitmap(T, T, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(lienzo)
    private val pintura = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pix = IntArray(T * T)
    private val prof = IntArray(T * T)

    /** Cercanía de la franja media por tercio (izq, centro, der) relativa al piso de enfrente. */
    @Volatile var cercania = floatArrayOf(0f, 0f, 0f); private set
    @Volatile var hora = 0L; private set
    @Volatile var ms = 0L; private set
    private var seguidos = 0
    @Volatile private var bloqueadoInterno = false

    /** ¿Algo estorba enfrente? (solo si la lectura es reciente). */
    val bloqueado get() = bloqueadoInterno && System.currentTimeMillis() - hora < 1000
    val fresca get() = System.currentTimeMillis() - hora < 1000
    /** -1 si la izquierda está más libre, 1 si la derecha. */
    fun ladoLibre() = if (cercania[0] < cercania[2]) -1 else 1

    fun iniciar(ctx: Context) {
        hilo.execute {
            try {
                val fd = ctx.assets.openFd(MODELO)
                val mapa = FileInputStream(fd.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                val buf = ByteBuffer.allocateDirect(mapa.capacity()).put(mapa)
                motor = MotorNativo.crear(buf, 2)
                entrada = ByteBuffer.allocateDirect(T * T * 3).order(ByteOrder.nativeOrder())
                salida = ByteBuffer.allocateDirect(T * T).order(ByteOrder.nativeOrder())
                Log.i(TAG, "MiDaS listo ($motor)")
            } catch (e: Throwable) { Log.w(TAG, "sin MiDaS: ${e.message}") }
        }
    }

    /** ¿Conviene medir ahora? Solo mientras camina (ahorra batería y CPU). */
    fun hacefalta() = motor != 0L && !ocupado && !Platica.activa &&
        (Piloto.activo || Fiesta.enSecuencia || MechDogBle.dirActual != 0)

    /** Recibe el cuadro crudo de la cámara (se puede soltar: lo dibuja a 256x256 en su hilo). */
    fun medir(crudo: Bitmap, rot: Int) {
        if (!hacefalta()) return
        ocupado = true
        hilo.execute {
            try { procesar(crudo, rot) } catch (e: Throwable) { Log.w(TAG, "falló: ${e.message}") } finally { ocupado = false }
        }
    }

    private fun procesar(crudo: Bitmap, rot: Int) {
        val t0 = System.currentTimeMillis()
        val girado = rot % 180 != 0
        val fw = if (girado) crudo.height else crudo.width
        val fh = if (girado) crudo.width else crudo.height
        val m = Matrix().apply {
            postTranslate(-crudo.width / 2f, -crudo.height / 2f)
            postRotate(rot.toFloat())
            postTranslate(fw / 2f, fh / 2f)
            postScale(T.toFloat() / fw, T.toFloat() / fh)
        }
        canvas.drawBitmap(crudo, m, pintura)
        lienzo.getPixels(pix, 0, T, 0, 0, T, T)
        // Entrada uint8 cuantizada: real 0..1 -> q = real / 0.004875 + 24.
        val e = entrada!!; e.rewind()
        for (p in pix) {
            e.put(q((p shr 16) and 255)); e.put(q((p shr 8) and 255)); e.put(q(p and 255))
        }
        e.rewind()
        val s = salida!!; s.rewind()
        if (MotorNativo.inferir(motor, e, s) != 0) return
        s.rewind()
        for (i in 0 until T * T) prof[i] = s.get().toInt() and 255

        // Piso justo enfrente: franja de abajo, al centro.
        val piso = percentil(0.9f, (T * 0.85f).toInt(), T, (T * 0.3f).toInt(), (T * 0.7f).toInt()).coerceAtLeast(1)
        val c = FloatArray(3)
        for (k in 0..2) {
            val x0 = k * T / 3; val x1 = (k + 1) * T / 3
            c[k] = percentil(0.8f, (T * 0.38f).toInt(), (T * 0.7f).toInt(), x0, x1) / piso.toFloat()
        }
        cercania = c
        val ahora = System.currentTimeMillis()
        // Dos lecturas seguidas para no frenar por una sombra.
        if (c[1] > UMBRAL) seguidos++ else seguidos = 0
        bloqueadoInterno = seguidos >= 2
        hora = ahora; ms = ahora - t0
        Log.i(TAG, "cercanía izq=%.2f centro=%.2f der=%.2f piso=%d %s (%d ms)".format(c[0], c[1], c[2], piso,
            if (bloqueadoInterno) "ESTORBO" else "libre", ms))
    }

    private fun q(v: Int): Byte = ((v / 255f) / 0.004875f + 24f).toInt().coerceIn(0, 255).toByte()

    private val hist = IntArray(256)
    private fun percentil(p: Float, y0: Int, y1: Int, x0: Int, x1: Int): Int {
        hist.fill(0)
        var n = 0
        for (y in y0 until y1) for (x in x0 until x1) { hist[prof[y * T + x]]++; n++ }
        var acum = 0
        val meta = (n * p).toInt()
        for (v in 0..255) { acum += hist[v]; if (acum >= meta) return v }
        return 255
    }

    /** Mapa de profundidad en gris (blanco = cerca) para verlo en la página web. */
    fun jpeg(): ByteArray? {
        if (hora == 0L) return null
        val b = Bitmap.createBitmap(T, T, Bitmap.Config.ARGB_8888)
        val px = IntArray(T * T) { val v = prof[it]; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        b.setPixels(px, 0, T, 0, 0, T, T)
        return ByteArrayOutputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it); it.toByteArray() }
    }
}
