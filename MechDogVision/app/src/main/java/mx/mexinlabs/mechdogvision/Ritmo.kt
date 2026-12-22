package mx.mexinlabs.mechdogvision

import android.media.audiofx.Visualizer
import android.util.Log
import kotlin.math.hypot
import kotlin.math.max

/**
 * "Oye" la canción que suena (Visualizer sobre el MediaPlayer de Fiesta) para que la cara cante y baile:
 *  - nivel: volumen general (0..1, adaptado a la canción)
 *  - graves / voces / agudos: energía por bandas (0..1)
 *  - golpes: detecta el bombo (energía de graves que salta sobre su promedio)
 */
object Ritmo {
    private const val TAG = "MechDogRitmo"
    private var vis: Visualizer? = null

    @Volatile var nivel = 0f; private set
    @Volatile var graves = 0f; private set
    @Volatile var voces = 0f; private set
    @Volatile var agudos = 0f; private set
    /** Momento del último golpe y cuántos van (para cambiar de cara cada tantos). */
    @Volatile var ultimoGolpe = 0L; private set
    @Volatile var golpes = 0; private set
    /** Milisegundos entre golpes (promedio), 0 si aún no se sabe. */
    @Volatile var periodo = 0L; private set

    private val historia = FloatArray(43) // ~2 s de energía de graves
    private var idx = 0
    private var maxNivel = 0.05f
    private var maxGraves = 0.05f
    private var maxVoces = 0.05f
    private var maxAgudos = 0.05f

    val activo get() = vis != null

    fun conectar(sesion: Int) {
        soltar()
        try {
            val v = Visualizer(sesion)
            v.captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(1024)
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(v: Visualizer?, w: ByteArray?, sr: Int) {}
                override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, sr: Int) { if (fft != null) analizar(fft, sr) }
            }, Visualizer.getMaxCaptureRate(), false, true)
            v.enabled = true
            vis = v
            maxNivel = 0.05f; maxGraves = 0.05f; maxVoces = 0.05f; maxAgudos = 0.05f
            golpes = 0; periodo = 0; historia.fill(0f)
            Log.i(TAG, "escuchando la canción (sesión $sesion, ${v.captureSize} muestras)")
        } catch (e: Throwable) {
            Log.w(TAG, "no pude oír la canción: ${e.message}")
        }
    }

    fun soltar() {
        vis?.let { try { it.enabled = false; it.release() } catch (_: Exception) {} }
        vis = null
        nivel = 0f; graves = 0f; voces = 0f; agudos = 0f
    }

    private fun analizar(fft: ByteArray, srMilli: Int) {
        val n = fft.size / 2
        val hzPorBin = srMilli / 1000f / fft.size
        var g = 0f; var vz = 0f; var ag = 0f; var tot = 0f
        for (k in 1 until n) {
            val m = hypot(fft[2 * k].toFloat(), fft[2 * k + 1].toFloat())
            val f = k * hzPorBin
            tot += m
            when {
                f < 160 -> g += m
                f in 300f..3000f -> vz += m
                f > 5000 -> ag += m
            }
        }
        // Normaliza contra el máximo reciente (que baja despacio): así funciona con canciones fuertes o suaves.
        maxNivel = max(maxNivel * 0.997f, tot); maxGraves = max(maxGraves * 0.997f, g)
        maxVoces = max(maxVoces * 0.997f, vz); maxAgudos = max(maxAgudos * 0.997f, ag)
        nivel = nivel * 0.6f + (tot / maxNivel) * 0.4f
        graves = graves * 0.5f + (g / maxGraves) * 0.5f
        voces = voces * 0.45f + (vz / maxVoces) * 0.55f
        agudos = agudos * 0.6f + (ag / maxAgudos) * 0.4f

        // Golpe: graves por encima de 1.35x su promedio de ~2 s.
        val prom = historia.average().toFloat()
        historia[idx] = g; idx = (idx + 1) % historia.size
        val ahora = System.currentTimeMillis()
        if (g > prom * 1.35f && g > maxGraves * 0.3f && ahora - ultimoGolpe > 280) {
            if (ultimoGolpe > 0) {
                val dt = ahora - ultimoGolpe
                if (dt in 300..1200) periodo = if (periodo == 0L) dt else (periodo * 3 + dt) / 4
            }
            ultimoGolpe = ahora
            golpes++
        }
    }
}
