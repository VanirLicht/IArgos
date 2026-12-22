package mx.mexinlabs.mechdogvision

import android.content.Context
import android.media.MediaPlayer
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File

/**
 * Música y baile de IArgos.
 * Las canciones (mp3, m4a, ogg, wav) se ponen en la carpeta Música/IArgos del teléfono
 * (o en Android/data/<app>/files/IArgos). El nombre del archivo es cómo se le pide: "pon <nombre>".
 */
object Fiesta {
    private const val TAG = "MechDogFiesta"
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var reproductor: MediaPlayer? = null
    @Volatile var sonando = false; private set
    @Volatile var bailando = false; private set
    @Volatile var cancion = ""; private set

    private val EXT = setOf("mp3", "m4a", "ogg", "wav", "aac", "flac", "opus")

    fun iniciar(ctx: Context) { app = ctx.applicationContext }

    fun carpetas(): List<File> = listOfNotNull(
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "IArgos"),
        app?.getExternalFilesDir("IArgos"),
    )

    fun canciones(): List<File> {
        carpetas().forEach { try { it.mkdirs() } catch (_: Exception) {} }
        return carpetas().flatMap { d -> d.listFiles()?.toList().orEmpty() }
            .filter { it.isFile && it.extension.lowercase() in EXT }
            .sortedBy { it.name }
    }

    /** Palabras de los nombres de las canciones, para que el oído las reconozca. */
    fun palabrasCanciones(): Set<String> =
        canciones().flatMap { Voz.normalizar(it.nameWithoutExtension).split(' ') }
            .filter { it.length >= 3 && !it.all(Char::isDigit) }.toSet()

    fun palabrasOriginales(): Set<String> =
        canciones().flatMap { it.nameWithoutExtension.lowercase().split(Regex("[^\\p{L}0-9]+")) }
            .filter { it.length >= 3 && !it.all(Char::isDigit) }.toSet()

    /** Busca la canción cuyo nombre contenga alguna palabra de la frase; si no, una al azar. */
    fun elegir(palabras: List<String>): File? {
        val todas = canciones()
        if (todas.isEmpty()) return null
        val utiles = palabras.filter { it.length >= 3 && it !in Comandos.PALABRAS_MUSICA }
        return todas.maxByOrNull { f ->
            val n = Voz.normalizar(f.nameWithoutExtension).split(' ')
            utiles.count { it in n }
        }?.takeIf { f -> utiles.any { it in Voz.normalizar(f.nameWithoutExtension).split(' ') } }
            ?: todas.random()
    }

    fun tocar(f: File, alTerminar: (() -> Unit)? = null) {
        detenerMusica()
        try {
            reproductor = MediaPlayer().apply {
                setDataSource(f.absolutePath)
                setOnCompletionListener { if (reproductor === it) { Ritmo.soltar(); it.release(); reproductor = null; sonando = false; alTerminar?.invoke() } }
                setOnErrorListener { mp, _, _ -> if (reproductor === mp) { mp.release(); reproductor = null; sonando = false }; true }
                prepare()
                start()
            }
            sonando = true
            cancion = f.nameWithoutExtension
            reproductor?.let { Ritmo.conectar(it.audioSessionId) }
            Log.i(TAG, "suena: ${f.name}")
        } catch (e: Exception) {
            Log.w(TAG, "no pude tocar ${f.name}: ${e.message}")
            sonando = false
        }
    }

    fun detenerMusica() {
        Ritmo.soltar()
        reproductor?.let { try { it.stop() } catch (_: Exception) {}; it.release() }
        reproductor = null
        sonando = false
    }

    /** Para todo: música, baile y rutinas. */
    fun parar() {
        detenerMusica()
        detenerBaile()
        detenerSecuencia()
    }

    // ---------------- Rutinas de movimiento (vuelta, vete, voltear) ----------------
    private var pasos: List<Pair<Int, Long>> = emptyList()
    private var idxPaso = 0
    @Volatile var enSecuencia = false; private set

    /** Ejecuta pasos (dirección del firmware, milisegundos) y al final se detiene. Adelante solo con el frente libre. */
    fun secuencia(p: List<Pair<Int, Long>>) {
        detenerSecuencia()
        pasos = p; idxPaso = 0; enSecuencia = true
        main.post(sigPaso)
    }

    private val sigPaso = object : Runnable {
        override fun run() {
            if (!enSecuencia) return
            val paso = pasos.getOrNull(idxPaso++)
            if (paso == null) { enSecuencia = false; MechDogBle.alto(); return }
            MechDogBle.enviar("CMD|3|${paso.first}|$")
            if (paso.first == 3) vigilarFrente(System.currentTimeMillis() + paso.second)
            main.postDelayed(this, paso.second)
        }
    }

    private fun vigilarFrente(hastaT: Long) {
        main.postDelayed(object : Runnable {
            override fun run() {
                if (!enSecuencia || System.currentTimeMillis() > hastaT) return
                MechDogBle.enviar("CMD|4|1|$")
                val d = MechDogBle.distanciaMm
                if ((d != null && d < 300 && System.currentTimeMillis() - MechDogBle.distanciaT < 1000) || Profundidad.bloqueado) {
                    detenerSecuencia(); Voz.decir("Uy, algo me estorba.", "obst", 5000); return
                }
                main.postDelayed(this, 300)
            }
        }, 200)
    }

    fun detenerSecuencia() {
        if (!enSecuencia) return
        enSecuencia = false
        main.removeCallbacks(sigPaso)
        MechDogBle.alto()
    }

    // ---------------- Baile ----------------

    private var paso = 0
    private var hasta = 0L

    /**
     * Ladea el cuerpo de un lado a otro (como en la pantalla de control: "Ladear ←/→").
     * Patrón 2 izq, 4 der, 2 izq: oscila alrededor del centro. Al final "postura normal".
     */
    private fun ladeo(i: Int) = if (i % 8 in 2..5) "CMD|1|1|0|$" else "CMD|1|1|1|$"

    /** Menea la cola: ladea el cuerpo de un lado a otro durante [ms]. */
    fun menear(ms: Long = 4000) {
        detenerBaile()
        bailando = true
        hasta = System.currentTimeMillis() + ms
        paso = 0
        main.post(meneo)
    }

    private val meneo = object : Runnable {
        override fun run() {
            if (!bailando) return
            if (System.currentTimeMillis() > hasta) { MechDogBle.enviar("CMD|1|5|$"); bailando = false; return }
            MechDogBle.enviar(ladeo(paso))
            paso++
            main.postDelayed(this, 250)
        }
    }

    /** Baile: meneo y trucos en secuencia mientras suene la música (o ~30 s sin música). */
    fun bailar() {
        detenerBaile()
        bailando = true
        hasta = System.currentTimeMillis() + 30_000
        paso = 0
        main.post(rutina)
    }

    private val TRUCOS = listOf(11, 10, 13, 7, 11, 8)
    private var golpeUsado = -1
    private var truco = 0
    private val rutina = object : Runnable {
        override fun run() {
            if (!bailando) return
            val ahora = System.currentTimeMillis()
            if (!sonando && ahora > hasta) { MechDogBle.alto(); bailando = false; return }
            // Ciclo: 8 meneos y luego un truco (~4.5 s). Con música, cada meneo cae en un golpe del ritmo.
            val enCiclo = paso % 9
            if (enCiclo < 8) {
                val hayRitmo = Ritmo.activo && ahora - Ritmo.ultimoGolpe < 900
                if (!hayRitmo || Ritmo.golpes != golpeUsado) {
                    golpeUsado = Ritmo.golpes
                    MechDogBle.enviar(ladeo(enCiclo))
                    paso++
                    main.postDelayed(this, if (hayRitmo) 60 else 300)
                } else main.postDelayed(this, 30) // espera el siguiente golpe
            } else {
                MechDogBle.enviar("CMD|1|5|$")
                val n = TRUCOS[truco++ % TRUCOS.size]
                main.postDelayed({ if (bailando) MechDogBle.enviar("CMD|2|1|$n|$") }, 300)
                paso++
                main.postDelayed(this, 4500)
            }
        }
    }

    fun detenerBaile() {
        if (!bailando) return
        bailando = false
        main.removeCallbacks(meneo)
        main.removeCallbacks(rutina)
        MechDogBle.alto()
        MechDogBle.enviar("CMD|1|5|$")
    }
}
