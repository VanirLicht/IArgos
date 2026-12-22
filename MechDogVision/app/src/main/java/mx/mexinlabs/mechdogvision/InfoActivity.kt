package mx.mexinlabs.mechdogvision

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.ComponentActivity

/** Información de IArgos: QR de descargas, enlaces (página, repositorio, guía, Hiwonder) y qué sabe hacer. */
class InfoActivity : ComponentActivity() {

    companion object {
        const val PAGINA = "https://vanirlicht.github.io/IArgos/"
        const val REPO = "https://github.com/VanirLicht/IArgos"
        const val APK = "https://github.com/VanirLicht/IArgos/releases/latest"
        const val GUIA = "https://vanirlicht.github.io/IArgos/guia.html"
        const val CAMBIOS = "https://vanirlicht.github.io/IArgos/cambios.html"
        const val HIWONDER_DRIVE = "https://drive.google.com/drive/folders/1D3TaawatM_Pa0oNzyovWZ8xU-pVuYgdy"
        const val HIWONDER_WEB = "https://www.hiwonder.com/"
    }

    private fun dp(v: Int) = Tema.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(0x1E, 0x21, 0x26)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(28))
        }
        val volver = Tema.boton(this, "◀  Volver", Tema.Estilo.GRAFITO, 14f) { finish() }
        col.addView(volver, LinearLayout.LayoutParams(dp(120), dp(42)))

        col.addView(ImageView(this).apply {
            setImageResource(R.drawable.logo_iargos_vertical); adjustViewBounds = true
        }, LinearLayout.LayoutParams(dp(170), -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(6) })
        col.addView(Tema.texto(this, "Versión ${BuildConfigLite.version(this)}", 13f, Tema.TEXTO_SUAVE).apply { gravity = Gravity.CENTER })

        // ── QR
        col.addView(Tema.titulo(this, "Descargas"))
        val tarjetaQr = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = Tema.placa(this@InfoActivity, 18, Tema.AMARILLO_OSC)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        tarjetaQr.addView(ImageView(this).apply {
            setImageResource(R.drawable.qr_iargos)
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(12).toFloat() }
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }, LinearLayout.LayoutParams(dp(230), dp(230)))
        tarjetaQr.addView(Tema.texto(this,
            "Escanéalo con otro celular para descargar:\n• esta app (IArgos)\n• la guía de uso y comandos de voz\n• el editor de animaciones\n• el firmware con la protección",
            14f).apply { setPadding(0, dp(12), 0, 0) })
        col.addView(tarjetaQr)
        col.addView(enlace("◆  Página de descargas", PAGINA, Tema.Estilo.PRINCIPAL))
        col.addView(enlace("▼  Descargar la app (APK)", APK, Tema.Estilo.ACERO))
        col.addView(enlace("≡  Guía de uso y comandos", GUIA, Tema.Estilo.ACERO))
        col.addView(boton("⇄  Compartir el enlace", Tema.Estilo.GRAFITO) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "IArgos (MechDog IA): app, guía y editor de animaciones → $PAGINA")
            }, "Compartir"))
        })

        // ── Qué sabe hacer
        col.addView(Tema.titulo(this, "Qué sabe hacer"))
        col.addView(tarjeta(
            "▸  Caminar, postura y 15 trucos desde esta app (Bluetooth).\n" +
            "▸  Protección en el perro: se detiene antes de una pared (ultrasónico a 20 cm) y retrocede si choca con algo que no ve o se atora.\n" +
            "▸  Modo paseo: camina solo, esquiva y sale de esquinas.\n" +
            "▸  Aviso de batería baja y crítica antes de que empiece a fallar.\n" +
            "▸  Visión con el teléfono montado: sigue personas, explora y esquiva con la cámara.\n" +
            "▸  Voz sin internet: comandos (\"Argos, siéntate\"), plática, chistes, música y baile.\n" +
            "▸  Caminata entrenada con IA en simulación (MuJoCo): terreno irregular y rumbo recto."))

        // ── Proyecto y fuentes
        col.addView(Tema.titulo(this, "Proyecto"))
        col.addView(enlace("◇  Repositorio en GitHub (lo que cambiamos)", REPO, Tema.Estilo.GRAFITO))
        col.addView(enlace("≡  Historial de cambios", CAMBIOS, Tema.Estilo.GRAFITO))
        col.addView(Tema.titulo(this, "Hiwonder (oficial)"))
        col.addView(enlace("▣  Tutoriales, firmware y WonderBot (Drive oficial)", HIWONDER_DRIVE, Tema.Estilo.GRAFITO))
        col.addView(enlace("◇  Hiwonder", HIWONDER_WEB, Tema.Estilo.GRAFITO))
        col.addView(tarjeta("Para volver al firmware de fábrica, el Drive oficial trae la herramienta de flasheo. " +
            "Nuestro firmware solo agrega proteccion.py y 4 líneas al main.py de fábrica (instrucciones en el repositorio)."))

        col.addView(Tema.boton(this, "◇  Repetir el tutor", Tema.Estilo.ACERO, 15f) {
            getSharedPreferences("iargos", MODE_PRIVATE).edit().putBoolean("tutor_visto", false).apply()
            startActivity(Intent(this, ControlActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(18) })

        col.addView(Tema.texto(this, "Robot: Hiwonder MechDog. App, protección, simulación y editor: proyecto de VanirLicht.\nIArgos es el nombre que le pusieron los amigos.", 12f, Tema.TEXTO_SUAVE).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(20), 0, 0)
        })

        val sv = ScrollView(this).apply { background = Tema.fondoPantalla(this@InfoActivity); addView(col) }
        setContentView(sv)
        Tema.respetarBarras(this, sv)
    }

    private fun boton(txt: String, estilo: Tema.Estilo, accion: () -> Unit) =
        Tema.boton(this, txt, estilo, 15f) { accion() }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) }
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(16), 0, dp(12), 0)
        }

    private fun enlace(txt: String, url: String, estilo: Tema.Estilo) = boton(txt, estilo) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: Exception) { Toast.makeText(this, "No hay navegador para abrir $url", Toast.LENGTH_LONG).show() }
    }

    private fun tarjeta(t: String) = Tema.texto(this, t, 14f).apply {
        background = Tema.placa(this@InfoActivity)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }
}
