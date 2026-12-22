package mx.mexinlabs.mechdogvision

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener

/**
 * Reemplazo de SpeechService de Vosk con nuestro propio micrófono:
 *  - filtro de ruido y control de volumen del teléfono (NoiseSuppressor / AGC) si existen;
 *  - si hay audífonos Bluetooth con micrófono, escucha por ellos (enlace SCO).
 * Misma forma de uso: startListening(escucha), setPause, stop, shutdown.
 */
class Oido(private val rec: Recognizer, private val sr: Int = 16000) {
    @Volatile private var corriendo = false
    @Volatile private var pausa = false
    private var hilo: Thread? = null
    private val main = Handler(Looper.getMainLooper())

    fun setPause(si: Boolean) { pausa = si }

    @SuppressLint("MissingPermission")
    fun startListening(l: RecognitionListener) {
        val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val grabadora = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sr,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, sr / 2))
        if (grabadora.state != AudioRecord.STATE_INITIALIZED) { grabadora.release(); throw IllegalStateException("micrófono ocupado") }
        Microfono.dispositivoBt()?.let { grabadora.preferredDevice = it }
        val efectos = ArrayList<android.media.audiofx.AudioEffect>()
        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(grabadora.audioSessionId)?.let { it.enabled = true; efectos += it }
        if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(grabadora.audioSessionId)?.let { it.enabled = true; efectos += it }
        Log.i("MechDogVoz", "micrófono: ${Microfono.nombre()} (filtro ruido=${NoiseSuppressor.isAvailable()})")
        corriendo = true
        hilo = Thread({
            val buf = ShortArray(sr / 10) // 100 ms
            try {
                grabadora.startRecording()
                while (corriendo) {
                    val n = grabadora.read(buf, 0, buf.size)
                    if (n <= 0) { if (n < 0) throw IllegalStateException("error de lectura $n"); continue }
                    if (pausa) continue
                    if (rec.acceptWaveForm(buf, n)) { val r = rec.result; main.post { l.onResult(r) } }
                    else { val p = rec.partialResult; main.post { l.onPartialResult(p) } }
                }
                val f = rec.finalResult
                main.post { l.onFinalResult(f) }
            } catch (e: Exception) {
                if (corriendo) main.post { l.onError(e) }
            } finally {
                efectos.forEach { try { it.release() } catch (_: Exception) {} }
                try { grabadora.stop() } catch (_: Exception) {}
                grabadora.release()
            }
        }, "oido").apply { start() }
    }

    fun stop() { corriendo = false; hilo?.join(500); hilo = null }
    fun shutdown() { stop(); try { rec.close() } catch (_: Exception) {} }
}

/** Audífonos Bluetooth: abre el enlace de micrófono (SCO) cuando hay unos conectados. */
object Microfono {
    private const val TAG = "MechDogVoz"
    private var am: AudioManager? = null
    @Volatile var btActivo = false; private set
    /** Lo llama Voz para reiniciar el oído cuando cambia el micrófono. */
    var alCambiar: (() -> Unit)? = null

    fun iniciar(ctx: Context) {
        val a = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am = a
        ctx.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                val st = i?.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1)
                val antes = btActivo
                btActivo = st == AudioManager.SCO_AUDIO_STATE_CONNECTED
                Log.i(TAG, "SCO estado=$st")
                if (antes != btActivo) {
                    if (btActivo) Voz.decir("Te escucho por los audífonos.")
                    alCambiar?.invoke()
                }
            }
        }, IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED))
        // Revisa cada 5 s si conectaron o quitaron audífonos.
        val h = Handler(Looper.getMainLooper())
        h.post(object : Runnable {
            override fun run() { revisar(); h.postDelayed(this, 5000) }
        })
    }

    fun dispositivoBt(): AudioDeviceInfo? = am?.getDevices(AudioManager.GET_DEVICES_INPUTS)
        ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }

    fun nombre() = if (btActivo) "audífonos Bluetooth (${dispositivoBt()?.productName})" else "teléfono"

    @Suppress("DEPRECATION")
    private fun revisar() {
        val a = am ?: return
        val hay = a.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO } ||
            dispositivoBt() != null
        try {
            if (hay && !btActivo && a.isBluetoothScoAvailableOffCall) a.startBluetoothSco()
            if (!hay && btActivo) { a.stopBluetoothSco(); btActivo = false; alCambiar?.invoke() }
        } catch (e: Exception) { Log.w(TAG, "SCO: ${e.message}") }
    }
}
