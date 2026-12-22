package mx.mexinlabs.mechdogvision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Personalidad de IArgos (v0.17): batería, aburrimiento y sueño, diario, modo guardia, reacción a objetos,
 * reconocer al dueño (por la ropa), mano levantada, hora/fecha, chistes, contar personas, escondidas.
 * Todo lo que depende del tiempo corre en el hilo principal.
 */
object Extras {
    private const val TAG = "MechDogExtras"
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private val prefs get() = app?.getSharedPreferences("iargos", Context.MODE_PRIVATE)

    // ---- Lo que ve la cámara (lo actualiza MainActivity en cada cuadro) ----
    class Vista(
        val personas: Int,
        val idsPersonas: Set<Int>,
        val objetivo: RectF?, val objetivoId: Int,
        val w: Int, val h: Int,
        val clases: Set<Int>,
        val errorX: Float,
    )
    @Volatile var vista: Vista? = null; private set

    /** 0 = sigue personas; 32 = sigue la pelota. */
    @Volatile var claseObjetivo = 0
    @Volatile var guardia = false; private set
    @Volatile var dormido = false; private set
    @Volatile var aburrido = false; private set
    @Volatile var ultimaActividad = System.currentTimeMillis()
    /** Lo pide la actividad: toma una foto con la cámara (motivo para el nombre del archivo). */
    var tomarFoto: ((String) -> Unit)? = null
    /** Para el reconocimiento del dueño: la actividad pide una firma de color cuando hace falta. */
    @Volatile var quiereFirma = false; private set
    @Volatile var aprendiendo = false; private set

    fun iniciar(ctx: Context) {
        app = ctx.applicationContext
        firmaDueno = prefs?.getString("firma_dueno", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.toFloatArray()
        main.removeCallbacks(reloj)
        main.postDelayed(reloj, 1000)
    }

    /** Hubo un comando o una persona: no está aburrido. */
    fun actividad() {
        ultimaActividad = System.currentTimeMillis()
        aburrido = false
        if (dormido) despertar()
    }

    // ================= Batería =================
    private var avisoBateria = 0L
    private var criticaDada = false

    /** Porcentaje aproximado de la batería 2S (6.4 V vacía, 8.4 V llena). */
    fun porcentaje(): Int? = MechDogBle.bateriaMv?.let { ((it - 6400) * 100 / 2000).coerceIn(0, 100) }

    private fun revisarBateria(ahora: Long) {
        val mv = MechDogBle.bateriaMv ?: return
        if (mv < 3000) return // lectura rara
        if (mv < 6800 && !criticaDada) {
            criticaDada = true
            Fiesta.parar(); Piloto.activar(false)
            Voz.decir("Me quedo sin batería. Me voy a echar.", urgente = true)
            Cara.animo(Cara.Animo.NERVIOSO, 5000)
            Piloto.accion(5)
            diario("bateria_baja")
        } else if (mv < 7000 && ahora - avisoBateria > 120_000) {
            avisoBateria = ahora
            Voz.decir("Tengo poca batería.")
            Cara.animo(Cara.Animo.CANSADO, 5000)
        } else if (mv > 7300) criticaDada = false
    }

    fun decirBateria() {
        val p = porcentaje()
        if (p == null) { Voz.decir("No sé cuánta batería tengo. ¿Estoy conectado?"); return }
        Voz.decirFrase("Tengo $p por ciento de batería.", listOf("b_tengo") + numero(p) + "b_por_ciento")
    }

    // ================= Reloj de 1 s: batería, aburrimiento, guardia, diario =================
    private var tick = 0
    private var avanceDesde = 0L
    private val reloj = object : Runnable {
        override fun run() {
            val ahora = System.currentTimeMillis()
            tick++
            if (MechDogBle.estado == MechDogBle.Estado.CONECTADO) {
                if (tick % 10 == 1) MechDogBle.enviar("CMD|6|$")
                revisarBateria(ahora)
            }
            // Diario: tiempo caminando hacia adelante.
            if (Piloto.actual == 3) { if (avanceDesde == 0L) avanceDesde = ahora }
            else if (avanceDesde != 0L) { sumar("avance_ms", ahora - avanceDesde); avanceDesde = 0L }
            revisarAburrimiento(ahora)
            main.postDelayed(this, 1000)
        }
    }

    // ================= Aburrimiento y sueño =================
    private const val ABURRE_MS = 300_000L
    private const val DUERME_MS = 900_000L

    private fun revisarAburrimiento(ahora: Long) {
        val ocupado = Piloto.actual != 0 || Fiesta.bailando || Fiesta.sonando || guardia || escondidas || Platica.activa
        if (ocupado || MechDogBle.estado != MechDogBle.Estado.CONECTADO) { if (ocupado) ultimaActividad = ahora; return }
        val quieto = ahora - ultimaActividad
        if (!aburrido && !dormido && quieto > ABURRE_MS) {
            aburrido = true
            Voz.decir("Ay, qué aburrido…")
            Cara.animo(Cara.Animo.FASTIDIO, 4000) // ya no se mueve solo: solo pone cara
        } else if (!dormido && quieto > DUERME_MS) {
            dormido = true
            Piloto.activar(false)
            Voz.decir("Me voy a dormir. Zzz…")
            Log.i(TAG, "dormido") // se queda donde está (antes se echaba solo)
        }
    }

    private fun despertar() {
        dormido = false; aburrido = false
        Voz.decir("¡Ya desperté!")
    }

    // ================= Diario =================
    private fun hoy() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
    private fun sumar(clave: String, n: Long = 1) {
        val p = prefs ?: return
        val k = "d${hoy()}_$clave"
        p.edit().putLong(k, p.getLong(k, 0) + n).apply()
    }
    fun diario(clave: String) = sumar(clave)
    private fun valor(clave: String) = prefs?.getLong("d${hoy()}_$clave", 0) ?: 0

    /** Metros estimados por segundo caminando (ajustar midiendo en el piso). */
    private const val METROS_POR_S = 0.12f
    private val personasHoy = HashSet<Int>()

    fun decirDiario() {
        val metros = (valor("avance_ms") / 1000f * METROS_POR_S).toInt()
        val partes = ArrayList<String>()
        partes += "r_hoy_camine"; partes += numero(metros); partes += "r_metros"
        partes += "r_vi_a"; partes += numero(valor("personas").toInt()); partes += "c_personas"
        partes += "r_te_encontre"; partes += numero(valor("encuentros").toInt()); partes += "r_veces"
        partes += "r_y_choque"; partes += numero(valor("choques").toInt()); partes += "r_veces"
        Voz.decirFrase("Hoy caminé como $metros metros, vi a ${valor("personas")} personas, " +
            "te encontré ${valor("encuentros")} veces y choqué ${valor("choques")} veces.", partes)
    }

    // ================= Hora y fecha =================
    fun decirHora() {
        val c = Calendar.getInstance()
        val h24 = c.get(Calendar.HOUR_OF_DAY)
        val h = (h24 % 12).let { if (it == 0) 12 else it }
        val m = c.get(Calendar.MINUTE)
        val p = ArrayList<String>()
        if (h == 1) p += "t_es_la_una" else { p += "t_son_las"; p += numero(h) }
        if (m > 0) { p += "t_con"; p += numero(m) }
        p += when (h24) { in 5..11 -> "t_manana"; in 12..19 -> "t_tarde"; else -> "t_noche" }
        val momento = when (h24) { in 5..11 -> "de la mañana"; in 12..19 -> "de la tarde"; else -> "de la noche" }
        val texto = (if (h == 1) "Es la una" else "Son las $h") + (if (m > 0) " con $m" else "") + " $momento."
        Voz.decirFrase(texto, p)
    }

    fun decirFecha() {
        val c = Calendar.getInstance()
        val dia = c.get(Calendar.DAY_OF_WEEK) - 1 // 0 = domingo
        val texto = "Hoy es " + java.text.SimpleDateFormat("EEEE d 'de' MMMM", Locale("es", "MX")).format(c.time) + "."
        Voz.decirFrase(texto, listOf("d_hoy_es", "dia_$dia") + numero(c.get(Calendar.DAY_OF_MONTH)) +
            listOf("d_de", "mes_${c.get(Calendar.MONTH) + 1}"))
    }

    /** Clips de un número (0–100; más de cien se dice "más de cien"). */
    fun numero(n: Int): List<String> = if (n > 100) listOf("n_mas_de_cien") else listOf("n_${n.coerceAtLeast(0)}")

    // ================= Chistes =================
    val CHISTES = listOf(
        "¿Qué le dijo un perro a otro perro? ¡Guau, qué bonito eres!",
        "¿Por qué los perros no usan computadora? Porque les da miedo el ratón.",
        "¿Qué hace un perro con un taladro? ¡Taladrando!",
        "Mamá, mamá, en la escuela me dicen perro. Ya, hijo, no ladres.",
        "¿Cuál es el colmo de un perro? Tener un amo que se llame Gato.",
        "¿Qué le dijo una pulga a otra? ¿Vamos a pie o esperamos al perro?",
        "¿Cómo se dice perro en inglés? Dog. ¿Y veterinario? Dog-tor.",
        "¿Por qué el robot cruzó la calle? Porque lo programaron para eso.",
        "¿Qué le dijo el cero al ocho? ¡Qué bonito cinturón!",
        "Soy un perro robot: no muerdo, pero sí me trabo.",
        "¿Cuál es el café más peligroso del mundo? El ex-preso.",
        "¿Qué le dice un techo a otro? Techo de menos.",
    )
    /** Chistes de ida y vuelta: dice una línea y espera a que le contestes (cualquier cosa) para seguir. */
    private val INTERACTIVOS = listOf(
        listOf("Toc, toc.", "Soy Argos.", "¡Argos-to de conocerte!"),
        listOf("Toc, toc.", "Armando.", "¡Armando un robot! ¿Me ayudas?"),
        listOf("Toc, toc.", "Elba.", "¡Elba-ño está ocupado, apúrate!"),
        listOf("Toc, toc.", "Lucas.", "¡Lucas-tigo si no me das croquetas!"),
        listOf("Toc, toc.", "Aitor.", "¡Aitor-menta se acerca, métete!"),
        listOf("¿Qué le dijo un pez a otro pez?", "¡Nada!"),
        listOf("¿Qué hace una vaca con los ojos cerrados?", "¡Leche concentrada!"),
        listOf("¿Cuál es el animal más antiguo?", "La cebra, porque está en blanco y negro."),
        listOf("¿Qué le dijo un semáforo a otro?", "No me mires, que me estoy cambiando."),
        listOf("¿Por qué estaba triste el libro de matemáticas?", "Porque tenía muchos problemas."),
        listOf("¿Qué hace una abeja en el gimnasio?", "¡Zum-ba!"),
        listOf("¿Por qué los robots nunca tienen miedo?", "Porque tienen nervios de acero."),
        listOf("¿Qué le dijo la luna al sol?", "Tan grande y no te dejan salir de noche."),
        listOf("¿Sabes por qué el mar es salado?", "Porque no tiene quién lo endulce."),
    ) + CHISTES.filter { "? " in it }.map { listOf(it.substringBefore("? ") + "?", it.substringAfter("? ")) }

    private var chiste = (Math.random() * 12).toInt()
    private var chisteInt = (Math.random() * 14).toInt()
    @Volatile var esperandoRespuesta = false; private set
    private var chisteActual: List<String>? = null
    private var pasoChiste = 0
    private val sinRespuesta = Runnable { respuestaChiste(rendido = true) }

    fun contarChiste() {
        if (Math.random() < 0.8) {
            val c = INTERACTIVOS[chisteInt++ % INTERACTIVOS.size]
            chisteActual = c; pasoChiste = 0
            Voz.decir(c[0], urgente = true)
            esperarRespuesta()
        } else Voz.decir(CHISTES[chiste++ % CHISTES.size], urgente = true)
    }

    private fun esperarRespuesta() {
        esperandoRespuesta = true
        main.removeCallbacks(sinRespuesta)
        main.postDelayed(sinRespuesta, 9000)
    }

    /** Le contestaron (o nadie contestó: [rendido]). Dice la siguiente línea o el remate. */
    fun respuestaChiste(rendido: Boolean = false) {
        val c = chisteActual ?: run { esperandoRespuesta = false; return }
        main.removeCallbacks(sinRespuesta)
        pasoChiste++
        if (rendido || pasoChiste >= c.size - 1) {
            Voz.decir((if (rendido) "¿Te rindes? " else "") + c.last(), urgente = true)
            Cara.animo(Cara.Animo.RISA, 4000)
            esperandoRespuesta = false; chisteActual = null
        } else {
            Voz.decir(c[pasoChiste], urgente = true)
            esperarRespuesta()
        }
    }

    // ================= Diagnóstico =================
    @Volatile var fps = 0.0

    fun diagnostico() {
        val t = mutableListOf<String>()
        val con = MechDogBle.estado == MechDogBle.Estado.CONECTADO
        t += if (con) "Conectado al perro." else "No estoy conectado al perro."
        val p = porcentaje()
        if (p != null) t += "Batería del perro: $p por ciento." else if (con) t += "El perro no me dice su batería."
        val d = MechDogBle.distanciaMm
        if (con) t += if (d != null && System.currentTimeMillis() - MechDogBle.distanciaT < 3000) "Sensor de distancia: ${d / 10} centímetros."
            else "El sensor de distancia no responde."
        t += "Veo a ${fps.toInt()} cuadros por segundo."
        app?.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))?.let {
            val nivel = it.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) * 100 /
                it.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val temp = it.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) / 10
            t += "Teléfono al $nivel por ciento, a $temp grados."
            if (temp >= 43) t += "Estoy calientito, déjame descansar."
        }
        t += "Te escucho por el ${if (Microfono.btActivo) "audífono" else "micrófono del teléfono"}."
        t += if (Comandos.soloConNombre) "Solo obedezco si dices Argos." else "Obedezco sin que digas mi nombre."
        Log.i("MechDogVoz", "diagnóstico: ${t.joinToString(" ")}")
        Voz.decir(t.joinToString(" "), urgente = true)
        Cara.animo(Cara.Animo.PENSANDO, 4000)
    }

    // ================= Contar personas =================
    fun decirCuantos() {
        val n = vista?.personas ?: 0
        when (n) {
            0 -> Voz.decir("No veo a nadie.")
            1 -> Voz.decir("Veo a una persona.")
            else -> Voz.decirFrase("Veo a $n personas.", listOf("c_veo_a") + numero(n) + "c_personas")
        }
    }

    // ================= Escondidas =================
    @Volatile var escondidas = false; private set
    fun escondidas() {
        Fiesta.parar(); Piloto.activar(false)
        escondidas = true
        Voz.decir("Voy a contar hasta diez. ¡Escóndete!", urgente = true)
        Cara.animo(Cara.Animo.DORMIDO, 14_000) // ojos cerrados mientras cuenta
        var i = 1
        val cuenta = object : Runnable {
            override fun run() {
                if (!escondidas) return
                if (i <= 10) { Voz.decirFrase("$i", listOf("n_$i")); i++; main.postDelayed(this, 1100); return }
                Voz.decir("¡Listo o no, ahí voy!")
                escondidas = false
                claseObjetivo = 0
                Piloto.fijarExplorar(true); Piloto.activar(true)
            }
        }
        main.postDelayed(cuenta, 3500)
    }
    fun cancelarEscondidas() { escondidas = false }

    // ================= Modo guardia =================
    private val vistosGuardia = HashSet<Int>()
    private var alarmaGuardia = 0L
    fun fijarGuardia(si: Boolean) {
        guardia = si
        vistosGuardia.clear()
        vista?.idsPersonas?.let { vistosGuardia.addAll(it) } // los que ya están no cuentan
        if (si) { Fiesta.parar(); Piloto.activar(false); Voz.decir("Modo guardia. Yo vigilo.") }
    }

    // ================= Cada cuadro =================
    private val ultimaReaccion = HashMap<Int, Long>()
    private var ultimoSaludoDueno = 0L

    /** Lo llama MainActivity (hilo principal) con el resumen del cuadro. */
    fun cuadro(v: Vista) {
        vista = v
        val ahora = System.currentTimeMillis()
        if (v.personas > 0) {
            if (dormido || aburrido) actividad() else ultimaActividad = ahora
            for (id in v.idsPersonas) if (personasHoy.add(id)) sumar("personas")
        }
        // Guardia: alguien nuevo entra a la imagen.
        if (guardia) {
            val nuevos = v.idsPersonas - vistosGuardia
            vistosGuardia.addAll(v.idsPersonas)
            if (nuevos.isNotEmpty() && ahora - alarmaGuardia > 20_000) {
                alarmaGuardia = ahora
                Voz.decir("¡Alto ahí! ¿Quién anda ahí?", urgente = true)
                Cara.animo(Cara.Animo.ENOJADO, 4000)
                Voz.decir("¡Guau, guau!")
                tomarFoto?.invoke("intruso")
                diario("intrusos")
            }
        }
        // Reacciona a gatos, perros y pelotas.
        for ((cls, frase) in listOf(15 to "¡Miau! Digo… ¡un gato!", 16 to "¡Un amigo perruno! ¡Guau!", 32 to "¡Una pelota!")) {
            if (cls in v.clases && ahora - (ultimaReaccion[cls] ?: 0) > 45_000 && !(cls == 32 && claseObjetivo == 32)) {
                ultimaReaccion[cls] = ahora
                Voz.decir(frase)
                Cara.animo(if (cls == 32) Cara.Animo.GATO else Cara.Animo.SORPRESA, 2500)
            }
        }
        revisarMano(v, ahora)
        quiereFirma = v.objetivo != null && claseObjetivo == 0 &&
            (aprendiendo || (firmaDueno != null && ahora - ultimoSaludoDueno > 600_000 && ahora - ultimaFirma > 1000))
    }

    // ================= Mano levantada (experimental) =================
    // Sin modelo de pose: si la persona levanta el brazo por encima de la cabeza, su caja crece hacia arriba
    // con los pies en el mismo lugar. Solo se mira con el perro quieto (si no, la caja se mueve sola).
    private var altoBase = 0f
    private var idMano = -1
    private var cuadrosMano = 0
    private var ultimaMano = 0L

    private fun revisarMano(v: Vista, ahora: Long) {
        val c = v.objetivo
        if (c == null || Piloto.actual != 0 || v.objetivoId != idMano) {
            idMano = v.objetivoId; altoBase = c?.height() ?: 0f; cuadrosMano = 0; return
        }
        // La base sigue lento al alto de la caja (si la persona se acerca o se aleja).
        val alto = c.height()
        val tocaPiso = c.bottom < v.h * 0.97f
        if (alto > altoBase * 1.15f && tocaPiso) cuadrosMano++ else {
            cuadrosMano = 0
            altoBase = altoBase * 0.9f + alto * 0.1f
        }
        if (cuadrosMano >= 5 && ahora - ultimaMano > 60_000 && !Fiesta.bailando) {
            ultimaMano = ahora
            cuadrosMano = 0
            Log.i(TAG, "mano levantada (alto ${alto.toInt()} vs base ${altoBase.toInt()})")
            // Solo lo dice: la detección de "mano" se equivoca seguido y daba la pata sin que nadie la pidiera.
            Voz.decir("¿Me estás saludando?")
            Cara.animo(Cara.Animo.TIERNO, 3000)
        }
    }

    // ================= Reconocer al dueño (por la ropa) =================
    // Firma = histograma de color del torso. No es reconocimiento facial: si cambias de ropa, vuelve a enseñarle.
    private var firmaDueno: FloatArray? = null
    private var ultimaFirma = 0L

    fun aprenderDueno() {
        if (vista?.objetivo == null) { Voz.decir("No te veo. Ponte enfrente de mí."); return }
        aprendiendo = true
        Voz.decir("Quédate quieto, te estoy mirando.")
    }

    /** Hilo de análisis: calcula la firma del torso del objetivo sobre la imagen que ve la IA. */
    fun firmaDesde(lienzo: Bitmap, caja: RectF, fw: Int, fh: Int) {
        val tam = lienzo.width
        val r = minOf(tam.toFloat() / fw, tam.toFloat() / fh)
        val dx = (tam - fw * r) / 2f
        val dy = (tam - fh * r) / 2f
        val x0 = (dx + (caja.left + caja.width() * 0.25f) * r).toInt().coerceIn(0, tam - 1)
        val x1 = (dx + (caja.right - caja.width() * 0.25f) * r).toInt().coerceIn(x0 + 1, tam)
        val y0 = (dy + (caja.top + caja.height() * 0.18f) * r).toInt().coerceIn(0, tam - 1)
        val y1 = (dy + (caja.top + caja.height() * 0.50f) * r).toInt().coerceIn(y0 + 1, tam)
        val f = FloatArray(20)
        val hsv = FloatArray(3)
        var n = 0
        val paso = maxOf(1, (x1 - x0) / 24)
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                android.graphics.Color.colorToHSV(lienzo.getPixel(x, y), hsv)
                if (hsv[1] > 0.25f && hsv[2] > 0.2f) f[(hsv[0] / 22.5f).toInt().coerceIn(0, 15)] += 1f
                else f[16 + (hsv[2] * 4).toInt().coerceIn(0, 3)] += 1f
                n++
                x += paso
            }
            y += paso
        }
        if (n < 20) return
        for (i in f.indices) f[i] /= n
        main.post { firmaLista(f) }
    }

    private fun parecido(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += sqrt(a[i] * b[i]) // Bhattacharyya
        return s
    }

    private fun firmaLista(f: FloatArray) {
        val ahora = System.currentTimeMillis()
        ultimaFirma = ahora
        if (aprendiendo) {
            aprendiendo = false
            firmaDueno = f
            prefs?.edit()?.putString("firma_dueno", f.joinToString(","))?.apply()
            Voz.decir("Ya te reconozco. Eres mi dueño.")
            ultimoSaludoDueno = ahora
            return
        }
        val d = firmaDueno ?: return
        val p = parecido(d, f)
        Log.i(TAG, "parecido con el dueño: %.2f".format(p))
        if (p > 0.85f && ahora - ultimoSaludoDueno > 600_000) {
            ultimoSaludoDueno = ahora
            Voz.decir("¡Hola, Eliot!")
            Cara.animo(Cara.Animo.ENAMORADO, 4000)
        }
    }

    // ================= Voltea hacia quien le habla =================
    fun voltearHaciaPersona() {
        val v = vista ?: return
        if (v.objetivo == null || Piloto.activo || abs(v.errorX) < 0.15f) return
        val dir = if (v.errorX < 0) 5 else 1
        Fiesta.secuencia(listOf(dir to (abs(v.errorX) * 2500).toLong().coerceIn(300, 1200)))
    }
}
