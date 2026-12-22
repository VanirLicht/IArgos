package mx.mexinlabs.mechdogvision

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Voz del perro fuera de la pantalla de visión: usa la voz propia (Piper, la de "Visión y voz") si está
 * instalada y, si no, la voz de Android. Para avisos cortos: saludos, batería, juegos.
 */
object Dice {
    private var tts: TextToSpeech? = null
    private var listo = false
    private val pendientes = mutableListOf<String>()
    @Volatile var activado = true

    fun iniciar(ctx: Context) {
        Habla.iniciar(ctx)
        if (tts != null) return
        tts = TextToSpeech(ctx.applicationContext) { s ->
            listo = s == TextToSpeech.SUCCESS
            if (listo) {
                tts?.language = Locale("es", "MX")
                synchronized(pendientes) { pendientes.forEach { decirAndroid(it) }; pendientes.clear() }
            }
        }
    }

    fun decir(texto: String) {
        if (!activado) return
        if (Habla.hayPiper()) { Habla.decir(texto, "piper"); return }
        if (listo) decirAndroid(texto) else synchronized(pendientes) { pendientes += texto }
    }

    private fun decirAndroid(t: String) { tts?.speak(t, TextToSpeech.QUEUE_ADD, null, "iargos${t.hashCode()}") }

    fun callar() { Habla.callar(); tts?.stop() }
}
