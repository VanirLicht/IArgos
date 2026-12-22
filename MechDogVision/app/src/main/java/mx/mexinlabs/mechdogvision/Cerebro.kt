package mx.mexinlabs.mechdogvision

import android.content.Context
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Modelo de lenguaje local (llama.cpp en libcerebro.so) para platicar sin internet.
 * El modelo (.gguf) no va en la app: se copia a Android/data/<app>/files/ia/ (ver MechDog_SUBIR_IA.bat).
 */
object Cerebro {
    private const val TAG = "MechDogCerebro"
    private const val HILOS = 4
    private const val CONTEXTO = 1024
    private const val MAX_TOKENS = 60

    @Volatile private var h = 0L
    @Volatile var cargando = false; private set
    @Volatile var error: String? = null; private set
    val listo get() = h != 0L

    init { System.loadLibrary("cerebro") }

    private external fun nativoCargar(ruta: String, hilos: Int, nctx: Int): Long
    private external fun nativoReiniciar(h: Long, sistema: String)
    private external fun nativoCancelar(h: Long)
    private external fun nativoResponder(h: Long, usuario: String, maxTokens: Int, escucha: Escucha): ByteArray?
    private external fun nativoLiberar(h: Long)

    interface Escucha { fun pedazo(b: ByteArray): Boolean }

    fun carpeta(ctx: Context) = File(ctx.getExternalFilesDir(null), "ia")

    /** Para cargar el del teléfono si la PC se cae a media plática. */
    @Volatile var app: Context? = null

    fun modelo(ctx: Context): File? {
        // El 1.5B si está (platica mejor); si no, el más chico.
        val todos = carpeta(ctx).listFiles()?.filter { it.extension == "gguf" } ?: return null
        return todos.firstOrNull { "1.5b" in it.name.lowercase() } ?: todos.minByOrNull { it.length() }
    }

    /** Carga el modelo (lento: llamar en un hilo aparte). */
    @Synchronized
    fun cargar(ctx: Context): Boolean {
        if (h != 0L) return true
        val m = modelo(ctx) ?: run { error = "no hay modelo en ${carpeta(ctx)}"; return false }
        cargando = true
        val t0 = System.currentTimeMillis()
        h = nativoCargar(m.absolutePath, HILOS, CONTEXTO)
        cargando = false
        if (h == 0L) { error = "no cargó ${m.name}"; return false }
        Log.i(TAG, "modelo ${m.name} cargado en ${System.currentTimeMillis() - t0} ms")
        reiniciar()
        return true
    }

    fun reiniciar() { CerebroPC.reiniciar(); if (h != 0L) nativoReiniciar(h, sistema()) }

    fun cancelar() { if (h != 0L) nativoCancelar(h) }

    /** Corto a propósito: cada palabra aquí se procesa antes de poder contestar. */
    private fun sistema() =
        "Eres IArgos, un perro robot mexicano, amigable y bromista. Te armó Eliot. " +
            "Contesta en español, en una sola oración corta, sin emojis."

    /**
     * Responde [texto]. Llama [alFrase] cada vez que hay una oración completa (para decirla mientras sigue pensando).
     * Bloquea: llamar en un hilo aparte.
     */
    fun responder(texto: String, alFrase: (String) -> Unit): String {
        if (!CerebroPC.activo) CerebroPC.buscar() // ¿volvió la PC? (cada 20 s como mucho)
        if (CerebroPC.activo) {
            val t0 = System.currentTimeMillis()
            val f = Frases(alFrase)
            try {
                val r = CerebroPC.responder(texto) { f.agregar(it) }
                f.fin()
                Log.i(TAG, "PC respondió en ${System.currentTimeMillis() - t0} ms: $r")
                return r
            } catch (e: Exception) {
                Log.w(TAG, "falló la PC (${e.message}): uso el cerebro del teléfono")
                f.fin()
                alFrase("Perdí mi cerebro grande, uso el chiquito.")
                val ctx = app
                if (h == 0L && (ctx == null || !cargar(ctx))) return ""
            }
        }
        if (h == 0L) return ""
        val buf = ByteArrayOutputStream()
        var dichas = 0
        val t0 = System.currentTimeMillis()
        var primero = 0L
        fun soltar(final: Boolean) {
            val s = String(buf.toByteArray(), Charsets.UTF_8)
            var corte = dichas
            // Busca fin de oración después de lo ya dicho.
            val re = Regex("[.!?¡¿…\\n]")
            var i = dichas
            while (true) {
                val m = re.find(s, i) ?: break
                if (m.value in setOf(".", "!", "?", "…", "\n") && m.range.first > dichas + 3) corte = m.range.last + 1
                i = m.range.last + 1
            }
            if (final) corte = s.length
            if (corte > dichas) {
                val frase = limpiar(s.substring(dichas, corte))
                dichas = corte
                if (frase.isNotBlank()) alFrase(frase)
            }
        }
        val crudo = nativoResponder(h, texto, MAX_TOKENS, object : Escucha {
            override fun pedazo(b: ByteArray): Boolean {
                if (primero == 0L) primero = System.currentTimeMillis()
                buf.write(b)
                soltar(false)
                return true
            }
        })
        soltar(true)
        val r = crudo?.let { String(it, Charsets.UTF_8) } ?: ""
        Log.i(TAG, "respuesta en ${System.currentTimeMillis() - t0} ms (primer token ${if (primero > 0) primero - t0 else -1} ms): $r")
        return r
    }

    /** Junta el texto que llega en pedazos y suelta oraciones completas. */
    private class Frases(val alFrase: (String) -> Unit) {
        private val sb = StringBuilder()
        private var dichas = 0
        fun agregar(t: String) { sb.append(t); soltar(false) }
        fun fin() = soltar(true)
        private fun soltar(final: Boolean) {
            val s = sb.toString()
            var corte = dichas
            for (i in dichas until s.length) if ((s[i] in ".!?…" || s[i] == '\n') && i > dichas + 3) corte = i + 1
            if (final) corte = s.length
            if (corte > dichas) {
                val frase = limpiar(s.substring(dichas, corte))
                dichas = corte
                if (frase.isNotBlank()) alFrase(frase)
            }
        }
    }

    /** Quita lo que no se puede decir en voz alta. */
    private fun limpiar(s: String) = s.replace(Regex("[*#_`~>|]"), " ")
        .replace(Regex("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}]"), "")
        .replace(Regex("\\s+"), " ").trim()
}
