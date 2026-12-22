package mx.mexinlabs.mechdogvision

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Batería del MechDog (2 celdas de litio: 8.4 V llena; abajo de 7.4 V ya está por apagarse) y avisos antes de que falle.
 *
 * Con la batería floja el perro se reinicia a media caminata o el sensor de movimiento deja de responder
 * (pasó en las pruebas del 21-dic-2026), y en ese momento la protección contra choques no funciona.
 * Al caminar el voltaje cae un momento: se usa la mediana de las últimas lecturas para no avisar en falso.
 */
object Bateria {
    const val LLENA_MV = 8400
    const val VACIA_MV = 7200       // 0 %: en la práctica el perro se apaga o se reinicia cerca de aquí
    const val BAJA_MV = 7700        // ~42 %: "cárgame pronto"
    const val CRITICA_MV = 7400     // ~17 %: "cárgame ya", casi apagado (se bloquea el modo paseo; el firmware también lo frena)
    private const val HISTERESIS = 150
    private const val CANAL = "bateria"

    enum class Nivel { DESCONOCIDO, NORMAL, BAJA, CRITICA }

    @Volatile var nivel = Nivel.DESCONOCIDO; private set
    @Volatile var mv: Int? = null; private set
    private val ultimas = ArrayDeque<Int>()

    /** Porcentaje aproximado (la curva real de litio no es recta: es una guía). */
    fun porcentaje(v: Int? = mv): Int? = v?.let { ((it - VACIA_MV) * 100 / (LLENA_MV - VACIA_MV)).coerceIn(0, 100) }

    /** Llamar con cada lectura (CMD|6). Devuelve true si cambió el nivel. */
    fun lectura(ctx: Context?, lecturaMv: Int): Boolean {
        if (lecturaMv < 3000 || lecturaMv > 9500) return false   // lectura absurda
        ultimas.addLast(lecturaMv); while (ultimas.size > 5) ultimas.removeFirst()
        val m = ultimas.sorted()[ultimas.size / 2]
        mv = m
        val nuevo = when {
            m < CRITICA_MV || (nivel == Nivel.CRITICA && m < CRITICA_MV + HISTERESIS) -> Nivel.CRITICA
            m < BAJA_MV || (nivel == Nivel.BAJA && m < BAJA_MV + HISTERESIS) -> Nivel.BAJA
            else -> Nivel.NORMAL
        }
        if (nuevo == nivel) return false
        val empeoro = nivel != Nivel.DESCONOCIDO && nuevo.ordinal > nivel.ordinal ||
            nivel == Nivel.DESCONOCIDO && nuevo != Nivel.NORMAL
        nivel = nuevo
        if (empeoro && ctx != null) notificar(ctx.applicationContext, nuevo, m)
        if (empeoro) alEmpeorar?.invoke(nuevo)
        return true
    }

    /** Para que el perro "pida comida" con su voz cuando baja la batería (se llama en el hilo del Bluetooth). */
    @Volatile var alEmpeorar: ((Nivel) -> Unit)? = null

    fun reiniciar() { ultimas.clear(); mv = null; nivel = Nivel.DESCONOCIDO }

    fun mensaje(n: Nivel = nivel): String? = when (n) {
        Nivel.BAJA -> "Batería baja (${porcentaje()} %). Cárgame pronto: con la batería floja puedo reiniciarme a media caminata."
        Nivel.CRITICA -> "¡Batería crítica (${porcentaje()} %)! Cárgame ya. Puedo reiniciarme o caerme y la protección contra choques deja de funcionar. Modo paseo bloqueado."
        else -> null
    }

    private fun notificar(ctx: Context, n: Nivel, v: Int) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null) {
            nm.createNotificationChannel(NotificationChannel(CANAL, "Batería del perro", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Avisa cuando la batería del MechDog está baja o crítica"
            })
        }
        try {
            val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300), -1))
        } catch (_: Exception) {}
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val abrir = PendingIntent.getActivity(ctx, 0, Intent(ctx, ControlActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val titulo = if (n == Nivel.CRITICA) "IArgos: batería crítica" else "IArgos: batería baja"
        nm.notify(7301, NotificationCompat.Builder(ctx, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(titulo)
            .setContentText("%.2f V · ~%d %% · %s".format(v / 1000f, porcentaje(v), if (n == Nivel.CRITICA) "cárgalo ya" else "cárgalo pronto"))
            .setStyle(NotificationCompat.BigTextStyle().bigText(mensaje(n)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(abrir)
            .setAutoCancel(true)
            .build())
    }
}
