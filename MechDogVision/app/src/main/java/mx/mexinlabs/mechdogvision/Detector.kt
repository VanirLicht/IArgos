package mx.mexinlabs.mechdogvision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Una detección en coordenadas del cuadro de la cámara (ya rotado). */
data class Deteccion(val caja: RectF, val clase: Int, val score: Float)

/**
 * YOLOv8n exportado por Ultralytics (LiteRT):
 *  entrada  [1, 3, 320, 320] float32, RGB 0..1 (NCHW)
 *  salida   [1, 84, N] float32: cx, cy, w, h normalizados (0..1) + 80 scores COCO
 */
class Detector(ctx: Context, modelo: String, hilos: Int) {
    val tam: Int
    private val motor: Long
    private val entrada: ByteBuffer
    private val salidaBuf: ByteBuffer
    private val salida: FloatArray
    private val n: Int
    val lienzo: Bitmap
    private val canvas: Canvas
    private val pintura = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pix: IntArray
    private val flt: FloatArray

    var msPre = 0.0; private set
    var msInfer = 0.0; private set
    var msPost = 0.0; private set

    init {
        val fd = ctx.assets.openFd(modelo)
        val mapa = FileInputStream(fd.fileDescriptor).channel
            .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        val buf = ByteBuffer.allocateDirect(mapa.capacity()).put(mapa)
        motor = MotorNativo.crear(buf, hilos)
        require(motor != 0L) { "No se pudo cargar $modelo" }
        tam = MotorNativo.dimension(motor, 0, 2)
        n = MotorNativo.dimension(motor, 1, 2)
        entrada = ByteBuffer.allocateDirect(4 * 3 * tam * tam).order(ByteOrder.nativeOrder())
        salidaBuf = ByteBuffer.allocateDirect(4 * 84 * n).order(ByteOrder.nativeOrder())
        salida = FloatArray(84 * n)
        lienzo = Bitmap.createBitmap(tam, tam, Bitmap.Config.ARGB_8888)
        canvas = Canvas(lienzo)
        pix = IntArray(tam * tam)
        flt = FloatArray(3 * tam * tam)
    }

    fun cerrar() = MotorNativo.cerrar(motor)

    /**
     * crudo = cuadro tal como sale del sensor; rot = grados para ponerlo derecho.
     * Rota y hace letterbox en un solo dibujo. Devuelve cajas en coordenadas del cuadro ya rotado
     * (ancho fw x alto fh).
     */
    fun detectar(crudo: Bitmap, rot: Int, umbral: Float = 0.30f): List<Deteccion> {
        val t0 = System.nanoTime()
        val girado = rot % 180 != 0
        val fw = if (girado) crudo.height else crudo.width
        val fh = if (girado) crudo.width else crudo.height
        // Letterbox: escala manteniendo proporción y rellena con gris 114, como en el entrenamiento.
        val r = minOf(tam.toFloat() / fw, tam.toFloat() / fh)
        val dx = (tam - fw * r) / 2f
        val dy = (tam - fh * r) / 2f
        val m = android.graphics.Matrix().apply {
            postTranslate(-crudo.width / 2f, -crudo.height / 2f)
            postRotate(rot.toFloat())
            postTranslate(fw / 2f, fh / 2f)
            postScale(r, r)
            postTranslate(dx, dy)
        }
        canvas.drawColor(Color.rgb(114, 114, 114))
        canvas.drawBitmap(crudo, m, pintura)
        lienzo.getPixels(pix, 0, tam, 0, 0, tam, tam)
        val plano = tam * tam
        val k255 = 1f / 255f
        for (i in 0 until plano) {
            val p = pix[i]
            flt[i] = ((p shr 16) and 0xFF) * k255
            flt[plano + i] = ((p shr 8) and 0xFF) * k255
            flt[2 * plano + i] = (p and 0xFF) * k255
        }
        entrada.rewind()
        entrada.asFloatBuffer().put(flt)
        entrada.rewind()
        val t1 = System.nanoTime()
        check(MotorNativo.inferir(motor, entrada, salidaBuf) == 0) { "falló la inferencia" }
        salidaBuf.rewind()
        salidaBuf.asFloatBuffer().get(salida)
        val t2 = System.nanoTime()

        val o = salida
        val candidatos = ArrayList<Deteccion>()
        for (k in 0 until n) {
            var mejor = 0f
            var cls = 0
            for (c in 0 until 80) {
                val s = o[(4 + c) * n + k]
                if (s > mejor) { mejor = s; cls = c }
            }
            if (mejor < umbral) continue
            val cx = o[k] * tam
            val cy = o[n + k] * tam
            val w = o[2 * n + k] * tam
            val h = o[3 * n + k] * tam
            // Deshacer el letterbox -> píxeles del bitmap original.
            val caja = RectF(
                ((cx - w / 2 - dx) / r).coerceIn(0f, fw.toFloat()),
                ((cy - h / 2 - dy) / r).coerceIn(0f, fh.toFloat()),
                ((cx + w / 2 - dx) / r).coerceIn(0f, fw.toFloat()),
                ((cy + h / 2 - dy) / r).coerceIn(0f, fh.toFloat()),
            )
            candidatos.add(Deteccion(caja, cls, mejor))
        }
        val res = nms(candidatos, 0.45f)
        val t3 = System.nanoTime()
        msPre = (t1 - t0) / 1e6
        msInfer = (t2 - t1) / 1e6
        msPost = (t3 - t2) / 1e6
        return res
    }

    private fun iou(a: RectF, b: RectF): Float {
        val iw = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val ih = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (iw <= 0 || ih <= 0) return 0f
        val inter = iw * ih
        return inter / (a.width() * a.height() + b.width() * b.height() - inter)
    }

    private fun nms(lista: List<Deteccion>, umbralIou: Float): List<Deteccion> {
        val orden = lista.sortedByDescending { it.score }
        val quedan = ArrayList<Deteccion>()
        for (d in orden) {
            if (quedan.none { it.clase == d.clase && iou(it.caja, d.caja) > umbralIou }) quedan.add(d)
            if (quedan.size >= 50) break
        }
        return quedan
    }

    companion object {
        val CLASES = arrayOf(
            "persona", "bicicleta", "auto", "moto", "avión", "autobús", "tren", "camión", "barco",
            "semáforo", "hidrante", "señal alto", "parquímetro", "banca", "pájaro", "gato", "perro",
            "caballo", "oveja", "vaca", "elefante", "oso", "cebra", "jirafa", "mochila", "paraguas",
            "bolsa", "corbata", "maleta", "frisbee", "esquís", "snowboard", "pelota", "papalote",
            "bate", "guante", "patineta", "tabla surf", "raqueta", "botella", "copa", "taza",
            "tenedor", "cuchillo", "cuchara", "tazón", "plátano", "manzana", "sándwich", "naranja",
            "brócoli", "zanahoria", "hot dog", "pizza", "dona", "pastel", "silla", "sofá", "planta",
            "cama", "mesa", "inodoro", "tele", "laptop", "mouse", "control", "teclado", "celular",
            "microondas", "horno", "tostador", "fregadero", "refri", "libro", "reloj", "florero",
            "tijeras", "peluche", "secadora", "cepillo",
        )
    }
}
