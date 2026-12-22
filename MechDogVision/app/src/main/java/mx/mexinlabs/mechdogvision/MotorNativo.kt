package mx.mexinlabs.mechdogvision

import java.nio.ByteBuffer

/** Puente a native/mechdogia.c: LiteRT (API C) + XNNPACK con varios hilos. */
object MotorNativo {
    init {
        System.loadLibrary("LiteRt")
        System.loadLibrary("mechdogia")
    }
    /** modelo: ByteBuffer directo con el .tflite. Devuelve 0 si falla. */
    @JvmStatic external fun crear(modelo: ByteBuffer, hilos: Int): Long
    /** tensor 0 = entrada, 1 = salida. */
    @JvmStatic external fun dimension(h: Long, tensor: Int, dim: Int): Int
    @JvmStatic external fun inferir(h: Long, entrada: ByteBuffer, salida: ByteBuffer): Int
    @JvmStatic external fun cerrar(h: Long)
}
