package mx.mexinlabs.mechdogvision

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.Executors

/**
 * Voces offline con sherpa-onnx (además de las de Google):
 *  - Kokoro (ia/kokoro): más natural; voces en español Dora (28), Alex (29) y Santa (53).
 *  - Piper (ia/voz): más rápida, más robótica.
 * Se cargan al pedirlas por primera vez (Kokoro tarda unos segundos y usa ~250 MB).
 */
object Habla {
    private const val TAG = "MechDogHabla"
    private val hilo = Executors.newSingleThreadExecutor()
    private var app: Context? = null
    @Volatile private var kokoro: OfflineTts? = null
    @Volatile private var piper: OfflineTts? = null
    @Volatile private var pendientes = 0
    @Volatile private var generacion = 0
    val ocupado get() = pendientes > 0

    /** Voces que ofrece (nombre para el menú de voces -> motor y hablante). */
    val VOCES_KOKORO = listOf("kokoro-dora" to 28, "kokoro-alex" to 29, "kokoro-santa" to 53)

    fun iniciar(ctx: Context) { app = ctx.applicationContext }

    fun hayKokoro() = app?.let { File(Cerebro.carpeta(it), "kokoro/model.int8.onnx").exists() } == true
    fun hayPiper() = app?.let { File(Cerebro.carpeta(it), "voz").listFiles()?.any { f -> f.extension == "onnx" } } == true

    private fun cargarKokoro(): OfflineTts? {
        kokoro?.let { return it }
        val ctx = app ?: return null
        val dir = File(Cerebro.carpeta(ctx), "kokoro")
        if (!File(dir, "model.int8.onnx").exists()) return null
        val t0 = System.currentTimeMillis()
        return try {
            OfflineTts(config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = File(dir, "model.int8.onnx").absolutePath,
                        voices = File(dir, "voices.bin").absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath,
                        lexicon = File(dir, "lexicon-us-en.txt").absolutePath,
                        lang = "es",
                    ),
                    numThreads = 4,
                ),
            )).also {
                kokoro = it
                Log.i(TAG, "Kokoro listo en ${System.currentTimeMillis() - t0} ms (${it.numSpeakers()} voces)")
            }
        } catch (e: Throwable) { Log.e(TAG, "no cargó Kokoro", e); null }
    }

    private fun cargarPiper(): OfflineTts? {
        piper?.let { return it }
        val ctx = app ?: return null
        val dir = File(Cerebro.carpeta(ctx), "voz")
        val onnx = dir.listFiles()?.firstOrNull { it.extension == "onnx" } ?: return null
        return try {
            OfflineTts(config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = onnx.absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath,
                        lengthScale = 0.82f,
                    ),
                    numThreads = 3,
                ),
            )).also { piper = it; Log.i(TAG, "Piper listo") }
        } catch (e: Throwable) { Log.e(TAG, "no cargó Piper", e); null }
    }

    /** Precarga la voz elegida en segundo plano (para que la primera frase no tarde de más). */
    fun precargar(voz: String) {
        hilo.execute { if (voz.startsWith("kokoro")) cargarKokoro() else if (voz == "piper") cargarPiper() }
    }

    /** Encola una frase con [voz] ("kokoro-dora", "piper"...). Mientras suena, el oído queda en pausa. */
    fun decir(texto: String, voz: String = "piper") {
        val gen = generacion
        pendientes++
        Voz.fijarHablando(true)
        hilo.execute {
            try {
                if (gen != generacion) return@execute
                val sid = VOCES_KOKORO.firstOrNull { it.first == voz }?.second
                val t = if (sid != null) cargarKokoro() else cargarPiper()
                if (t != null) {
                    val t0 = System.currentTimeMillis()
                    val a = t.generate(texto, sid = sid ?: 0, speed = if (sid != null) 1.05f else 1.0f)
                    val ms = System.currentTimeMillis() - t0
                    Log.i(TAG, "$voz generó ${a.samples.size * 1000L / a.sampleRate} ms de audio en $ms ms")
                    if (gen == generacion) reproducir(a.samples, a.sampleRate)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "no pude decir '$texto': ${e.message}")
            } finally {
                pendientes--
                if (pendientes <= 0) { pendientes = 0; Voz.fijarHablando(false) }
            }
        }
    }

    /** Corta lo que está diciendo y lo que faltaba. */
    fun callar() { generacion++; pista?.let { try { it.pause(); it.flush() } catch (_: Exception) {} } }

    @Volatile private var pista: AudioTrack? = null

    private fun reproducir(muestras: FloatArray, sr: Int) {
        val pcm = ShortArray(muestras.size) { (muestras[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        pista = t
        try {
            t.write(pcm, 0, pcm.size)
            t.play()
            val ms = pcm.size * 1000L / sr
            val fin = System.currentTimeMillis() + ms + 150
            while (System.currentTimeMillis() < fin && t.playState == AudioTrack.PLAYSTATE_PLAYING) Thread.sleep(30)
        } finally {
            t.release()
            pista = null
        }
    }
}
