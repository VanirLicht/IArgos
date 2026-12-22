package mx.mexinlabs.mechdogvision

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.StorageService
import java.text.Normalizer
import java.util.Locale

/**
 * La voz del perro (sale por la bocina del teléfono) y el oído para comandos de voz.
 * El oído es Vosk, offline: no necesita internet ni hace "bips", y solo busca nuestras palabras de comando.
 * Mientras habla no escucha, para no oírse a sí mismo.
 */
object Voz {
    private const val TAG = "MechDogVoz"
    private val main = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    @Volatile private var ttsListo = false
    @Volatile private var hablando = false
    private val ultimaVez = HashMap<String, Long>()

    private var modelo: Model? = null
    private var servicio: Oido? = null
    private var cargando = false
    @Volatile var escuchar = true; private set
    @Volatile private var enMarcha = false
    /** Lo último que oyó (para mostrarlo en pantalla). */
    @Volatile var oido_texto = ""; private set
    /** Recibe la frase ya normalizada (minúsculas, sin acentos). Lo fija la actividad. */
    var alOir: ((String) -> Unit)? = null

    private var app: Context? = null
    private var reproductor: android.media.MediaPlayer? = null
    private val pendientes = ArrayDeque<String>()

    fun iniciar(ctx: Context) {
        val primera = app == null
        app = ctx.applicationContext
        if (primera) {
            Comandos.soloConNombre = ctx.getSharedPreferences("iargos", Context.MODE_PRIVATE).getBoolean("nombre", true)
            Microfono.alCambiar = { reiniciarOido() }
            Microfono.iniciar(ctx.applicationContext)
        }
        if (tts == null) {
            tts = TextToSpeech(ctx.applicationContext) { st ->
                if (st == TextToSpeech.SUCCESS) {
                    val t = tts ?: return@TextToSpeech
                    val r = t.setLanguage(Locale("es", "MX"))
                    if (r < 0) t.setLanguage(Locale("es", "ES"))
                    elegirVozLocal(t)
                    t.setSpeechRate(1.05f)
                    t.setPitch(1.1f) // un poco más aguda: perrito, sin sonar a ardilla
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) { hablando = true; main.post { pausar() } }
                        override fun onDone(id: String?) { hablando = false; main.postDelayed({ pausar() }, 300) }
                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String?) { hablando = false; main.post { pausar() } }
                    })
                    ttsListo = true
                    Log.i(TAG, "voz lista")
                } else Log.w(TAG, "TTS no disponible: $st")
            }
        }
        if (modelo == null && !cargando) {
            cargando = true
            oido_texto = "cargando oído…"
            // Copia el modelo de los assets a almacenamiento la primera vez (unos segundos).
            StorageService.unpack(ctx.applicationContext, "model-es", "model", { m ->
                modelo = m; cargando = false; oido_texto = ""
                Log.i(TAG, "modelo de voz listo")
                if (enMarcha) arrancar()
            }, { e ->
                cargando = false; oido_texto = "(no cargó el oído: ${e.message})"
                Log.e(TAG, "modelo de voz", e)
            })
        }
    }

    /**
     * El motor de Google escoge por defecto una voz "-server" que necesita internet; sin red no suena nada.
     * Se busca una voz en español instalada en el teléfono (sin red), prefiriendo latinoamericana.
     */
    private fun elegirVozLocal(t: TextToSpeech) {
        try {
            val todas = t.voices.orEmpty()
            val es = todas.filter { it.locale.language == "es" || it.locale.language == "spa" }
            es.forEach { v ->
                Log.i(TAG, "voz ${v.name} ${v.locale} red=${v.isNetworkConnectionRequired} feat=${v.features}")
            }
            val locales = es.filter {
                !it.isNetworkConnectionRequired && !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
            }
            // Voces de Google offline (es-us-x-...-local). La principal es la que eligió el usuario ("cambia de voz").
            vocesLocales = locales.filter { it.name.endsWith("-local") }.sortedBy { it.name }.ifEmpty { locales }
            val g = vocesLocales.firstOrNull { it.name == vozElegida }
                ?: vocesLocales.firstOrNull { it.name == VOZ_PRINCIPAL }
                ?: vocesLocales.firstOrNull()
            if (g != null) {
                t.voice = g
                vozLocal = true
                Log.i(TAG, "voz de Google: ${g.name} · principal: $vozElegida")
            } else Log.w(TAG, "no hay voz en español instalada sin red (${es.size} voces es)")
            if (vozElegida.startsWith("kokoro") || vozElegida == "piper") Habla.precargar(vozElegida)
        } catch (e: Exception) {
            Log.w(TAG, "no pude elegir voz: ${e.message}")
        }
    }

    /** La voz 3 de Google (la que eligió Eliot) es la principal por defecto. */
    private const val VOZ_PRINCIPAL = "es-us-x-esf-local"
    @Volatile var vozLocal = false; private set
    /** Para la boca de la cara: ¿está sonando alguna voz? */
    val estaHablando get() = hablando || hablaLibre || tts?.isSpeaking == true
    val ocupadoLibre get() = tts?.isSpeaking == true
    private var vocesLocales: List<android.speech.tts.Voice> = emptyList()
    private val prefs get() = app?.getSharedPreferences("iargos", Context.MODE_PRIVATE)
    val vozElegida: String get() = prefs?.getString("voz", null) ?: VOZ_PRINCIPAL

    /** Todas las voces: las de Google instaladas, luego Kokoro y Piper si están en el teléfono. */
    fun listaVoces(): List<String> = vocesLocales.map { it.name } +
        (if (Habla.hayKokoro()) Habla.VOCES_KOKORO.map { it.first } else emptyList()) +
        (if (Habla.hayPiper()) listOf("piper") else emptyList())

    /** ¿La voz principal está lista para decir cualquier texto? */
    private fun principalLista(): Boolean {
        val v = vozElegida
        return when {
            v.startsWith("kokoro") -> Habla.hayKokoro()
            v == "piper" -> Habla.hayPiper()
            else -> ttsListo && vozLocal
        }
    }

    /** Pasa a la siguiente voz y la presenta. */
    fun siguienteVoz() {
        val lista = listaVoces()
        if (lista.size < 2) { decir("Solo tengo una voz."); return }
        val i = (lista.indexOf(vozElegida) + 1) % lista.size
        val v = lista[i]
        prefs?.edit()?.putString("voz", v)?.apply()
        vocesLocales.firstOrNull { it.name == v }?.let { tts?.voice = it }
        if (v.startsWith("kokoro") || v == "piper") Habla.precargar(v)
        Log.i(TAG, "voz cambiada a $v")
        decirLibre("Hola, esta es mi voz número ${i + 1} de ${lista.size}. ¿Te gusta?")
    }

    /** Cualquier texto con la voz principal (Google, Kokoro o Piper). */
    fun decirLibre(texto: String, urgente: Boolean = false) {
        val v = vozElegida
        if (urgente) callarLibre()
        if (v.startsWith("kokoro") && Habla.hayKokoro() || v == "piper" && Habla.hayPiper()) {
            Habla.decir(texto, v); return
        }
        if (ttsListo) {
            hablando = true
            main.post {
                pausar()
                tts?.speak(texto, TextToSpeech.QUEUE_ADD, null, "l${System.nanoTime()}")
            }
        } else Habla.decir(texto)
    }

    /** Corta lo que esté diciendo en voz libre. */
    fun callarLibre() {
        tts?.stop(); Habla.callar(); hablando = false
        main.post { pendientes.clear(); reproductor?.release(); reproductor = null; pausar() }
    }

    /** Frase con números: con la voz principal si está; si no, armada con los clips grabados. */
    fun decirFrase(texto: String, clips: List<String>) {
        if (principalLista()) { Log.i(TAG, "dice: $texto"); decirLibre(texto) } else decirClips(clips)
    }

    /**
     * Dice algo. [clave] + [cadaMs] evitan repetir la misma frase muy seguido.
     * [urgente] interrumpe lo que esté diciendo.
     * Con la voz principal lista (Google voz 3, Kokoro...) todo sale con ella; si no, las frases grabadas (Sabina).
     */
    fun decir(texto: String, clave: String = texto, cadaMs: Long = 0, urgente: Boolean = false) {
        val ahora = System.currentTimeMillis()
        synchronized(ultimaVez) {
            val antes = ultimaVez[clave] ?: 0L
            if (ahora - antes < cadaMs) return
            ultimaVez[clave] = ahora
        }
        Log.i(TAG, "dice: $texto")
        if (principalLista()) { decirLibre(texto, urgente); return }
        val clip = "voz/" + normalizar(texto).replace(' ', '_') + ".wav"
        val hayClip = try { app?.assets?.openFd(clip)?.close(); true } catch (_: Exception) { false }
        if (hayClip) {
            main.post {
                if (urgente) { pendientes.clear(); reproductor?.release(); reproductor = null }
                pendientes.addLast(clip)
                if (reproductor == null) siguienteClip()
            }
            return
        }
        if (Habla.hayPiper()) { Habla.decir(texto); return }
        if (!ttsListo) return
        hablando = true
        main.post {
            pausar()
            tts?.speak(texto, if (urgente) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "d$ahora")
        }
    }

    /** Dice una frase armada con varios clips de assets/voz (números, hora, fecha, diario). */
    fun decirClips(nombres: List<String>, urgente: Boolean = false) {
        Log.i(TAG, "dice (clips): ${nombres.joinToString(" ")}")
        main.post {
            if (urgente) { pendientes.clear(); reproductor?.release(); reproductor = null }
            nombres.forEach { pendientes.addLast("voz/$it.wav") }
            if (reproductor == null) siguienteClip()
        }
    }

    private fun siguienteClip() {
        val ctx = app ?: return
        val clip = pendientes.removeFirstOrNull()
        if (clip == null) {
            reproductor = null
            main.postDelayed({ if (reproductor == null) { hablando = false; pausar() } }, 300)
            return
        }
        hablando = true
        pausar()
        try {
            val fd = ctx.assets.openFd(clip)
            reproductor = android.media.MediaPlayer().apply {
                setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                fd.close()
                setOnCompletionListener { it.release(); if (reproductor === it) { reproductor = null; siguienteClip() } }
                setOnErrorListener { mp, _, _ -> mp.release(); if (reproductor === mp) { reproductor = null; siguienteClip() }; true }
                prepare()
                start()
            }
        } catch (e: Exception) {
            Log.w(TAG, "no pude reproducir $clip: ${e.message}")
            reproductor = null
            siguienteClip()
        }
    }

    // ---------------- Comandos de voz ----------------

    fun fijarEscuchar(si: Boolean) {
        Log.i(TAG, "micrófono=${if (si) "SÍ" else "NO"}")
        escuchar = si
        oido_texto = ""
        main.post { if (si) arrancar() else detener() }
    }

    /** Arranca el oído (onResume, con permiso de micrófono ya dado). */
    fun encender() {
        enMarcha = true
        main.post { arrancar() }
        main.removeCallbacks(vigilante)
        main.postDelayed(vigilante, 3000)
    }

    private var hablandoDesde = 0L

    /** Cada 3 s: si el oído debería estar prendido y no lo está, lo vuelve a arrancar. */
    private val vigilante = object : Runnable {
        override fun run() {
            if (!enMarcha) return
            val ahora = System.currentTimeMillis()
            if (hablando) {
                if (hablandoDesde == 0L) hablandoDesde = ahora
                // Por si un audio no avisó que terminó: nadie habla 15 s seguidos.
                if (ahora - hablandoDesde > 15000 && reproductor == null && tts?.isSpeaking != true) {
                    Log.w(TAG, "vigilante: 'hablando' atorado, lo suelto")
                    hablando = false; pausar()
                }
            } else hablandoDesde = 0L
            if (escuchar && servicio == null && modelo != null) {
                Log.w(TAG, "vigilante: el oído estaba apagado, lo prendo")
                arrancar()
            }
            main.postDelayed(this, 3000)
        }
    }

    /** Vuelve a arrancar el oído con la gramática actualizada (p. ej. canciones nuevas). */
    fun guardar(clave: String, v: Boolean) {
        app?.getSharedPreferences("iargos", Context.MODE_PRIVATE)?.edit()?.putBoolean(clave, v)?.apply()
    }

    fun reiniciarOido() { main.post { detener(); arrancar() } }

    /** Apaga el oído (onPause). */
    fun apagar() {
        enMarcha = false
        main.removeCallbacks(vigilante)
        main.post { detener() }
    }

    private fun arrancar() {
        val m = modelo ?: return
        if (!enMarcha || !escuchar || servicio != null) return
        try {
            val rec = if (libre) Recognizer(m, 16000f) else Recognizer(m, 16000f, gramatica()).also { it.setWords(true) }
            servicio = Oido(rec).also { it.startListening(escucha) }
            pausar()
            Log.i(TAG, "escuchando")
        } catch (e: Exception) {
            oido_texto = "(micrófono ocupado)"
            Log.w(TAG, "no pude escuchar: ${e.message}")
            main.postDelayed({ arrancar() }, 3000)
        }
    }

    private fun detener() {
        servicio?.stop(); servicio?.shutdown(); servicio = null
    }

    /** Mientras el perro habla, el oído queda en pausa. */
    private fun pausar() { servicio?.setPause(hablando || hablaLibre) }

    /** La voz libre (Habla) avisa cuando habla, para no oírse a sí mismo. */
    @Volatile private var hablaLibre = false
    fun fijarHablando(si: Boolean) { hablaLibre = si; main.post { pausar() } }

    /** Modo plática: el oído escucha cualquier frase (sin la lista de comandos). */
    @Volatile var libre = false; private set
    fun modoLibre(si: Boolean) {
        if (libre == si) return
        libre = si
        Log.i(TAG, "oído libre=$si")
        main.post { detener(); arrancar() }
    }

    /** Solo nuestras palabras (con y sin acento) + [unk] para todo lo demás: entiende mejor con ruido. */
    private fun gramatica(): String {
        val w = linkedSetOf<String>()
        for (p in Comandos.VOCABULARIO) { w += p; w += Comandos.conAcento[p] ?: p }
        w += Fiesta.palabrasOriginales() // nombres de canciones tal cual (con acentos)
        val arr = JSONArray()
        w.forEach { arr.put(it) }
        arr.put("[unk]")
        return arr.toString()
    }

    private val escucha = object : RecognitionListener {
        override fun onPartialResult(h: String?) {
            val t = texto(h, "partial")
            if (libre) return // en la plática no hay "alto" inmediato ("para" sale en cualquier frase)
            // Orden completa en el parcial: si no cambia en 400 ms, se ejecuta sin esperar el silencio
            // (con música de fondo el silencio casi nunca llega y la orden tardaba mucho).
            val limpio = t.replace("[unk]", "").trim()
            if (!yaHecho && !Extras.esperandoRespuesta && limpio.isNotEmpty() && limpio != ultimoParcial) {
                ultimoParcial = limpio
                val n = normalizar(limpio)
                if (Comandos.listoParaParcial(n)) main.postDelayed({
                    if (!yaHecho && !altoDado && ultimoParcial == limpio) {
                        yaHecho = true
                        Log.i(TAG, "oí (parcial): $limpio")
                        oido_texto = limpio
                        Comandos.huboDesconocido = false
                        alOir?.invoke(n)
                    }
                }, 400)
            }
            if (!altoDado && t.isNotEmpty() && esAlto(normalizar(t))) {
                // "Alto" se obedece sin esperar a que termines de hablar (una vez por frase).
                altoDado = true
                oido_texto = t
                alOir?.invoke(normalizar(t))
            }
        }
        override fun onResult(h: String?) = final(h)
        override fun onFinalResult(h: String?) = final(h)
        override fun onError(e: Exception?) {
            Log.w(TAG, "error oído: ${e?.message}")
            oido_texto = "(error del micrófono)"
            main.post { detener(); main.postDelayed({ arrancar() }, 2000) }
        }
        override fun onTimeout() { main.post { detener(); arrancar() } }

        private var altoDado = false
        private var yaHecho = false
        private var ultimoParcial = ""

        private fun final(h: String?) {
            val yaParo = altoDado
            altoDado = false
            val hecho = yaHecho
            yaHecho = false; ultimoParcial = ""
            val crudo = texto(h, "text")
            val t = crudo.replace("[unk]", "").trim()
            if (!libre && Extras.esperandoRespuesta && crudo.isNotBlank() && !esAlto(normalizar(t))) {
                Log.i(TAG, "respuesta al chiste: $crudo")
                Extras.respuestaChiste()
                return
            }
            if (t.isEmpty()) return
            Log.i(TAG, "oí: $crudo")
            oido_texto = t
            Cara.animo(Cara.Animo.ATENTO, 1200)
            if (libre) { Platica.oir(t); return }
            Comandos.huboDesconocido = "[unk]" in crudo
            val n = normalizar(t)
            if (yaParo && esAlto(n)) return // ya se obedeció con el parcial
            if (hecho) return // ya se ejecutó con el parcial
            // Con ruido Vosk "adivina" palabras con poca seguridad: esas no mandan (salvo "alto", por seguridad).
            val conf = confianza(h)
            if (conf < CONF_MIN && !esAlto(n)) { Log.i(TAG, "ignoro (confianza %.2f): $t".format(conf)); return }
            alOir?.invoke(n)
        }
    }

    private const val CONF_MIN = 0.7f

    /** Confianza promedio de las palabras reconocidas (1 si no viene el dato). */
    private fun confianza(json: String?): Float = try {
        val arr = JSONObject(json ?: "{}").optJSONArray("result")
        if (arr == null || arr.length() == 0) 1f else {
            var s = 0.0; var k = 0
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optString("word") == "[unk]") continue
                s += o.optDouble("conf", 1.0); k++
            }
            if (k == 0) 1f else (s / k).toFloat()
        }
    } catch (_: Exception) { 1f }

    private fun texto(json: String?, campo: String) =
        try { JSONObject(json ?: "{}").optString(campo, "") } catch (_: Exception) { "" }

    fun normalizar(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    fun esAlto(n: String) = Comandos.palabras(n).any { it in Comandos.ALTO }

    fun cerrar() {
        apagar()
        tts?.shutdown(); tts = null; ttsListo = false
    }
}

/** Qué hace cada comando de voz. */
object Comandos {
    val ALTO = setOf("alto", "para", "detente", "quieto", "stop", "basta")
    /** Con música sonando solo se obedece esto ("para" sale mucho en las letras de las canciones). */
    private val ALTO_CON_MUSICA = setOf("alto", "detente", "quieto", "stop", "basta", "callate")

    private val SEGUIR = setOf("sigueme", "ven", "vamos", "vente")
    private val EXPLORAR = setOf("explora", "busca", "buscame", "pasea")
    val PALABRAS_MUSICA = setOf("musica", "cancion", "pon", "ponme", "toca", "baila", "bailar", "fiesta")
    private val MENEO = setOf("menea", "chapa", "cola", "mueve")
    /** Palabras de los comandos de la v0.17 (todas están en el diccionario del modelo). */
    private val EXTRA = setOf(
        "hora", "fecha", "hoy", "chiste", "cuentame", "cuantos", "somos", "pelota", "vigila", "guardia",
        "foto", "selfie", "fotografia", "tomame", "vete", "alejate", "aleja", "gira", "vuelta", "escondidas",
        "escondete", "jugamos", "juega", "lento", "rapido", "ladra", "ladrar", "guau", "cara", "ojos", "nombre", "sin", "con", "camara", "trasera", "diario",
        "energia", "bate", "batea", "ria", "nivel", "diagnostico", "estado", "atras", "retrocede", "reversa", "adelante",
        "hola", "quien", "adivinanza", "adivina", "toc", "aprende", "mirame", "dueno", "duerme", "despierta", "que", "es", "una", "un",
    )
    /** La frase traía palabras fuera de la lista ("Argos, ¿cómo estás?"): candidata a plática. */
    @Volatile var huboDesconocido = false
    private val PLATICA = setOf("platicar", "platica", "hablemos", "conversar")
    private val VOZ_CMD = setOf("voz", "cambia", "otra", "siguiente")

    /** La actividad pone aquí cómo cambiar entre la cara y la cámara. */
    var alternarCara: (() -> Unit)? = null
    var cambiarCamara: (() -> Unit)? = null

    /** Palabras clave -> número de acción del firmware (CMD|2|1|n). */
    private val EMOTES = listOf(
        setOf("sientate", "sentado", "sientese") to (4 to "¡Ya me senté!"),
        setOf("acuestate", "echate", "acostado", "duermete") to (5 to "Me echo un rato."),
        setOf("pata", "saluda", "saludame") to (7 to "¡Mucho gusto!"),
        setOf("reverencia", "inclinate") to (8 to "A sus órdenes."),
        setOf("boxea", "pelea", "box") to (10 to "¡Ponte en guardia!"),
        setOf("estirate", "estira") to (11 to "Ahhh, qué rico."),
        setOf("lagartijas", "lagartija", "ejercicio") to (13 to "¡Uno, dos, tres!"),
        setOf("pipi") to (12 to "Perdón, ya no aguantaba."),
        setOf("parate", "levantate", "arriba") to (3 to "¡Listo!"),
        setOf("patea", "patada") to (1 to "¡Gol!"),
    )

    /** Chistes: reaccionan a la frase completa o a cualquier palabra clave de ella. */
    private val CHISTES = listOf(
        setOf("cia", "abrirnos", "abrir", "abre") to "Claro, como tengo manos. Manden al becario.",
        setOf("mantequilla") to "¿Cuál es mi propósito? ... ¡Ay, Dios mío!",
        setOf("julios", "julio", "cono") to "¡Julios, coñooo!",
    )

    /** Todas las palabras que el oído debe reconocer (sin acento). */
    val VOCABULARIO: Set<String>
        get() = ALTO + ALTO_CON_MUSICA + SEGUIR + EXPLORAR + PALABRAS_MUSICA + MENEO +
            setOf("quedate", "aqui", "perro", "dame", "la", "argos", "su", "pasame") + EXTRA + PLATICA + VOZ_CMD +
            EMOTES.flatMap { it.first } + CHISTES.flatMap { it.first } + Fiesta.palabrasCanciones()

    /** Cómo se escriben con acento (así vienen en el diccionario del modelo). */
    val conAcento = mapOf(
        "sigueme" to "sígueme", "buscame" to "búscame", "quedate" to "quédate", "sientate" to "siéntate",
        "sientese" to "siéntese", "acuestate" to "acuéstate", "echate" to "échate", "duermete" to "duérmete",
        "saludame" to "salúdame", "inclinate" to "inclínate", "estirate" to "estírate", "pipi" to "pipí",
        "parate" to "párate", "levantate" to "levántate", "aqui" to "aquí", "musica" to "música",
        "cancion" to "canción", "callate" to "cállate", "cono" to "coño", "pasame" to "pásame",
        "cuentame" to "cuéntame", "cuantos" to "cuántos", "fotografia" to "fotografía", "tomame" to "tómame",
        "alejate" to "aléjate", "escondete" to "escóndete", "rapido" to "rápido", "atras" to "atrás", "diagnostico" to "diagnóstico", "quien" to "quién", "ria" to "ría", "camara" to "cámara", "energia" to "energía",
        "mirame" to "mírame", "dueno" to "dueño", "que" to "qué", "platica" to "plática",
    )

    /** Cuánto tarda en dar una vuelta completa girando en su lugar (ajustar en el piso). */
    private const val VUELTA_MS = 6000L

    fun palabras(n: String) = n.split(' ').filter { it.isNotEmpty() }

    /** Palabras que solas no son orden completa (esperan lo que sigue o al silencio). */
    private val ESPERAN = setOf("la", "su", "que", "es", "una", "un", "aqui", "perro", "dame", "argos", "pon", "ponme",
        "toca", "cambia", "otra", "siguiente", "voz", "hoy", "pasame", "mueve", "da", "sin", "con", "nombre")
    @Volatile private var cancionesCache: Set<String> = emptySet()
    private var cancionesT = 0L

    /** ¿El parcial ya trae una orden completa? ("pon" espera al nombre de la canción; "Argos" solo, al silencio). */
    /** Modo Argos: solo obedece si dices "Argos" (o en los 8 s después de decirlo). "Alto" siempre funciona. */
    @Volatile var soloConNombre = true
    @Volatile private var ventanaHasta = 0L
    @Volatile private var bloqueoHasta = 0L
    /** Palabras de relleno que no cuentan como orden. */
    private val RELLENO = setOf("la", "su", "que", "es", "una", "un", "aqui", "argos", "dame", "pon", "ponme", "toca",
        "perro", "sin", "con", "hoy", "da", "mueve", "pasame", "cuentame", "quien")
    private fun permitido(p: List<String>) = !soloConNombre || "argos" in p || p.any { it in ALTO || it == "callate" } ||
        System.currentTimeMillis() < ventanaHasta

    fun listoParaParcial(n: String): Boolean {
        val p = palabras(n)
        if (!permitido(p)) return false
        if (Fiesta.sonando) return false // con música solo "alto" (que ya va inmediato); la letra no manda
        val ahora = System.currentTimeMillis()
        if (ahora - cancionesT > 30_000) { cancionesCache = Fiesta.palabrasCanciones(); cancionesT = ahora }
        if (p.any { it in setOf("pon", "ponme", "toca") }) return p.any { it in cancionesCache || it == "musica" || it == "cancion" }
        if (p.any { it in PLATICA }) return true
        if ("voz" in p) return p.any { it in setOf("cambia", "otra", "siguiente") }
        return p.any { it in VOCABULARIO && it !in ESPERAN }
    }

    /** Cuándo decir la frase de cada truco (ms): al terminarlo o a media acción, no antes. */
    private val ESPERA_FRASE = mapOf(4 to 2200L, 5 to 2600L, 7 to 1500L, 8 to 2600L, 10 to 0L, 11 to 1500L,
        12 to 3500L, 13 to 900L, 3 to 1800L, 1 to 1900L)

    /** Ejecuta la orden. Devuelve true si entendió algo. */
    fun ejecutar(n: String, escrito: Boolean = false, alCambiar: () -> Unit): Boolean {
        val p = palabras(n)
        if (!escrito && !permitido(p)) {
            Log.i("MechDogVoz", "sin 'Argos', no obedezco: $n")
            return true // ignorado a propósito (sin cara de "no entendí")
        }
        // Una orden por vez: después de una orden, las que lleguen en 2.5 s se ignoran (salvo "alto").
        // Así una frase mal oída no encadena varios trucos seguidos.
        if (!escrito && System.currentTimeMillis() < bloqueoHasta && p.none { it in ALTO || it == "callate" }) {
            Log.i("MechDogVoz", "muy seguido, ignoro: $n")
            return true
        }
        // Ruido: el oído junta varias órdenes revueltas ("levántate aleja hola su ven"). Nadie habla así.
        if (!escrito) {
            val canciones = Fiesta.palabrasCanciones()
            val ordenes = p.filter { it in VOCABULARIO && it !in RELLENO && it !in canciones }.toSet()
            if (ordenes.size >= 3 && ordenes.none { it in ALTO }) {
                Log.i("MechDogVoz", "parece ruido (${ordenes.size} órdenes revueltas), ignoro: $n")
                return true
            }
        }
        var bloquear = true
        if ("argos" in p) ventanaHasta = System.currentTimeMillis() + 8000
        fun tiene(vararg w: String) = p.any { it in w }
        fun tiene(w: Set<String>) = p.any { it in w }
        // Con música: solo "alto" y similares, para que la letra de la canción no mande órdenes.
        if (Fiesta.sonando && !tiene(ALTO_CON_MUSICA) && !tiene(PALABRAS_MUSICA)) return false
        val estabaDormido = Extras.dormido
        if (!tiene("duerme")) Extras.actividad() // si estaba dormido, despierta (dice "¡Ya desperté!")
        when {
            tiene(ALTO) || tiene("callate") -> {
                bloquear = false
                Fiesta.parar()
                Extras.cancelarEscondidas()
                if (Extras.guardia) Extras.fijarGuardia(false)
                Piloto.activar(false); Piloto.parar("voz: alto")
                Voz.decir("Me detengo.", urgente = true)
            }
            tiene(PLATICA) -> Platica.entrar()
            tiene("nombre") && tiene("sin", "con") -> {
                soloConNombre = tiene("con")
                Voz.guardar("nombre", soloConNombre)
                Voz.decir(if (soloConNombre) "Listo, solo te hago caso si me dices Argos." else "Listo, te hago caso sin decir mi nombre.")
            }
            tiene("voz") && tiene("cambia", "otra", "siguiente") -> Voz.siguienteVoz()
            // --- v0.17 (antes que "busca": "busca la pelota") ---
            tiene("pelota") -> {
                if (Extras.guardia) Extras.fijarGuardia(false)
                Extras.claseObjetivo = 32
                Piloto.fijarExplorar(true); Piloto.activar(true)
                if (Piloto.activo) Voz.decir("¡Voy por la pelota!") else Voz.decir("No estoy conectado al perro.")
                Cara.animo(Cara.Animo.ESTRELLAS, 3000)
            }
            tiene("chiste") -> { Extras.contarChiste(); Cara.animo(Cara.Animo.RISA, 6000) }
            tiene("hora") -> Extras.decirHora()
            tiene("fecha", "hoy") -> Extras.decirFecha()
            tiene("cuantos", "somos") -> Extras.decirCuantos()
            tiene("energia", "bate", "batea", "nivel") -> Extras.decirBateria()
            tiene("diagnostico", "estado") -> Extras.diagnostico()
            tiene("adivinanza", "adivina", "toc") -> { Extras.contarChiste(); Cara.animo(Cara.Animo.TIERNO, 3000) }
            tiene("atras", "retrocede", "reversa") -> {
                Piloto.activar(false)
                Voz.decir("¡Marcha atrás!")
                Fiesta.secuencia(listOf(7 to 2500L))
            }
            tiene("adelante") -> {
                Piloto.activar(false)
                Voz.decir("¡Adelante!")
                Fiesta.secuencia(listOf(3 to 2500L))
            }
            tiene("hola") && !tiene("argos") -> { Voz.decir("¡Hola!"); Cara.animo(Cara.Animo.FELIZ, 2500) }
            tiene("diario") -> Extras.decirDiario()
            tiene("vigila", "guardia") -> Extras.fijarGuardia(true)
            tiene("foto", "selfie", "fotografia", "tomame") -> {
                Voz.decir("¡Sonríe! Tres, dos, uno…", urgente = true)
                Cara.animo(Cara.Animo.GUINO, 4000)
                Handler(Looper.getMainLooper()).postDelayed({ Extras.tomarFoto?.invoke("foto") }, 2600)
            }
            tiene("escondidas", "escondete", "jugamos", "juega") -> Extras.escondidas()
            tiene("vete", "alejate", "aleja") -> {
                Piloto.activar(false)
                Voz.decir("Está bien, me voy.")
                Cara.animo(Cara.Animo.TRISTE, 5000)
                Fiesta.secuencia(listOf(1 to VUELTA_MS / 2, 3 to 2500L))
            }
            tiene("gira", "vuelta") -> {
                Piloto.activar(false)
                Voz.decir("¡Vueltita!")
                Fiesta.secuencia(listOf(5 to VUELTA_MS))
                Cara.animo(Cara.Animo.MAREADO, VUELTA_MS + 3000)
            }
            tiene("lento") -> { Piloto.lento = true; Voz.decir("Voy despacito.") }
            tiene("rapido") -> { Piloto.lento = false; Voz.decir("¡A toda velocidad!") }
            tiene("ladra", "ladrar", "guau") -> { Voz.decir("¡Guau, guau!", urgente = true); Cara.animo(Cara.Animo.RISA, 2000) }
            tiene("camara", "trasera") -> cambiarCamara?.invoke()
            tiene("cara", "ojos") -> alternarCara?.invoke()
            tiene("aprende", "mirame", "dueno") -> Extras.aprenderDueno()
            tiene("duerme") -> { Piloto.activar(false); Voz.decir("Me voy a dormir. Zzz…"); Piloto.accion(5) }
            tiene("despierta") -> { if (!estabaDormido) Voz.decir("¡Ya estoy despierto!") }
            tiene(SEGUIR) -> {
                Extras.claseObjetivo = 0
                if (Extras.guardia) Extras.fijarGuardia(false)
                Piloto.fijarExplorar(false); Piloto.activar(true)
                if (Piloto.activo) Voz.decir("¡Voy contigo!") else Voz.decir("No estoy conectado al perro.")
            }
            tiene(EXPLORAR) -> {
                Extras.claseObjetivo = 0
                if (Extras.guardia) Extras.fijarGuardia(false)
                Piloto.fijarExplorar(true); Piloto.activar(true)
                if (Piloto.activo) Voz.decir("¡A explorar!") else Voz.decir("No estoy conectado al perro.")
            }
            tiene("quedate") -> { Piloto.fijarExplorar(false); Voz.decir("Me quedo aquí hasta verte.") }
            tiene("baila", "bailar", "fiesta") -> {
                Piloto.activar(false)
                val f = Fiesta.elegir(p)
                Voz.decir(if (f != null) "¡A bailar!" else "No tengo canciones, pero ahí te va.", urgente = true)
                if (f != null) Fiesta.tocar(f) { Fiesta.detenerBaile() }
                Fiesta.bailar()
            }
            tiene(MENEO) -> {
                Piloto.activar(false)
                Voz.decir("¡Mira cómo la meneo!")
                Fiesta.menear()
            }
            tiene("musica", "cancion", "pon", "ponme", "toca") -> {
                val f = Fiesta.elegir(p)
                if (f == null) Voz.decir("No tengo canciones. Pónmelas en la carpeta IArgos.")
                else { Voz.decir("¡Música, maestro!", urgente = true); Fiesta.tocar(f) }
            }
            else -> {
                val chiste = CHISTES.firstOrNull { (k, _) -> p.any { it in k } }
                val e = EMOTES.firstOrNull { (k, _) -> p.any { it in k } }
                when {
                    chiste != null -> {
                        Voz.decir(chiste.second, urgente = true)
                        Cara.animo(when {
                            "mantequilla" in chiste.first -> Cara.Animo.LLORA
                            "cia" in chiste.first -> Cara.Animo.SOSPECHA
                            else -> Cara.Animo.ENOJADO
                        }, 4000)
                        // La mantequilla: se echa, decepcionado.
                        if ("mantequilla" in chiste.first) { Piloto.activar(false); Piloto.accion(5) }
                    }
                    e != null -> {
                        // Un truco: primero deja de caminar y suelta el mando de la IA.
                        Piloto.activar(false)
                        Piloto.accion(e.second.first)
                        val frase = e.second.second
                        Handler(Looper.getMainLooper()).postDelayed({ Voz.decir(frase) }, ESPERA_FRASE[e.second.first] ?: 1500L)
                        Cara.animo(when (e.second.first) {
                            7 -> Cara.Animo.RISA; 8, 13 -> Cara.Animo.ORGULLOSO; 4, 5 -> Cara.Animo.TIERNO; 12 -> Cara.Animo.VERGUENZA
                            10 -> Cara.Animo.ENOJADO; 11 -> Cara.Animo.FELIZ; else -> Cara.Animo.FELIZ
                        }, 3500)
                    }
                    tiene("argos") -> {
                        bloquear = false
                        Extras.voltearHaciaPersona()
                        Cara.animo(Cara.Animo.ATENTO, 2500)
                        // "Argos, ¿cómo estás?": le hablan como a persona -> plática.
                        if (huboDesconocido && Platica.disponible()) Platica.entrar() else Voz.decir("¿Mande?")
                    }
                    else -> return false
                }
            }
        }
        if (bloquear && !escrito) {
            bloqueoHasta = System.currentTimeMillis() + 2500
            ventanaHasta = 0L // ya obedeció: la siguiente orden necesita "Argos" otra vez
        }
        alCambiar()
        return true
    }
}
