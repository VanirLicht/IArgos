package mx.mexinlabs.mechdogvision

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/**
 * Control desde otro celular o la PC en la misma red Wi-Fi: http://<ip del Redmi>:8080
 * Flechas (mientras se mantienen presionadas), botones de comandos y la cámara en vivo.
 * Cualquiera en esa red Wi-Fi puede usarlo: es para el hotspot propio.
 */
object Servidor {
    private const val TAG = "MechDogWeb"
    const val PUERTO = 8080
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var socket: ServerSocket? = null

    /** Última imagen JPEG para la página (la pone MainActivity solo si alguien la pidió hace poco). */
    @Volatile var jpeg: ByteArray? = null
    @Volatile var pidieronCamara = 0L

    // Flechas: si el navegador deja de repetir la orden (soltaron el botón o se cayó el Wi-Fi), alto.
    @Volatile private var ultimaFlecha = 0L
    @Volatile private var ultimaDir = 0
    private val vigiaFlecha = object : Runnable {
        override fun run() {
            if (ultimaFlecha != 0L && System.currentTimeMillis() - ultimaFlecha > 700) {
                ultimaFlecha = 0L; MechDogBle.alto()
            }
            main.postDelayed(this, 200)
        }
    }

    fun iniciar() {
        if (socket != null) return
        main.post(vigiaFlecha)
        thread(name = "web", isDaemon = true) {
            try {
                val s = ServerSocket(PUERTO)
                socket = s
                Log.i(TAG, "control web en ${url()}")
                while (!s.isClosed) {
                    val c = s.accept()
                    thread(isDaemon = true) { atender(c) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "servidor web: ${e.message}")
                socket = null
            }
        }
    }

    fun url(): String {
        val ip = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        } catch (_: Exception) { null }
        return if (ip != null) "http://$ip:$PUERTO" else "(sin red)"
    }

    private fun atender(c: Socket) {
        c.use { s ->
            try {
                s.soTimeout = 5000
                val entrada = BufferedReader(InputStreamReader(s.getInputStream()))
                val linea = entrada.readLine() ?: return
                while (true) { val l = entrada.readLine() ?: break; if (l.isEmpty()) break }
                val ruta = linea.split(' ').getOrNull(1) ?: "/"
                val camino = ruta.substringBefore('?')
                val q = ruta.substringAfter('?', "").split('&').filter { '=' in it }
                    .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
                val out = s.getOutputStream()
                fun responder(tipo: String, cuerpo: ByteArray, codigo: String = "200 OK") {
                    out.write("HTTP/1.1 $codigo\r\nContent-Type: $tipo\r\nContent-Length: ${cuerpo.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(cuerpo); out.flush()
                }
                when (camino) {
                    "/" -> responder("text/html; charset=utf-8", PAGINA.toByteArray())
                    "/camara.jpg" -> {
                        pidieronCamara = System.currentTimeMillis()
                        val j = jpeg
                        if (j != null) responder("image/jpeg", j) else responder("text/plain", "sin imagen".toByteArray(), "503 Service Unavailable")
                    }
                    "/profundidad.jpg" -> {
                        val j = Profundidad.jpeg()
                        if (j != null) responder("image/jpeg", j) else responder("text/plain", "aún no mido (solo mientras camina)".toByteArray(), "503 Service Unavailable")
                    }
                    "/mover" -> {
                        val d = q["d"]?.toIntOrNull() ?: 0
                        main.post {
                            if (d == 0) { ultimaFlecha = 0L; MechDogBle.alto() }
                            else {
                                if (Piloto.activo) Piloto.activar(false)
                                Fiesta.parar()
                                if (ultimaFlecha == 0L || ultimaDir != d) MechDogBle.enviar("CMD|3|$d|$")
                                ultimaDir = d
                                ultimaFlecha = System.currentTimeMillis()
                            }
                        }
                        responder("text/plain", "ok".toByteArray())
                    }
                    "/cmd" -> {
                        val t = Voz.normalizar(q["t"] ?: "")
                        main.post {
                            Extras.actividad()
                            val ok = Comandos.ejecutar(t, escrito = true) {}
                            Log.i(TAG, "web: '$t' -> $ok")
                        }
                        responder("text/plain", "ok".toByteArray())
                    }
                    "/estado" -> {
                        val json = """{"ble":"${MechDogBle.estado}","pila":${Extras.porcentaje() ?: -1},"ia":${Piloto.activo},"explorar":${Piloto.explorar},"motivo":"${Piloto.motivo.replace("\"", "'")}","oido":"${Voz.oido_texto.replace("\"", "'")}"}"""
                        responder("application/json", json.toByteArray())
                    }
                    else -> responder("text/plain", "no existe".toByteArray(), "404 Not Found")
                }
            } catch (e: Exception) {
                Log.w(TAG, "petición: ${e.message}")
            }
        }
    }

    private val PAGINA = """<!DOCTYPE html>
<html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,user-scalable=no">
<title>IArgos</title>
<style>
body{margin:0;font-family:system-ui,sans-serif;background:#111;color:#eee;text-align:center;-webkit-user-select:none;user-select:none}
h1{font-size:20px;margin:8px}
#cam{width:100%;max-width:480px;background:#222;aspect-ratio:1}
#est{font-size:13px;color:#9ab;margin:4px}
.pad{display:grid;grid-template-columns:repeat(3,80px);gap:8px;justify-content:center;margin:10px}
.pad button,.cmds button{font-size:22px;border:0;border-radius:12px;padding:14px 0;background:#2a3a4a;color:#fff;touch-action:none}
.pad .alto{background:#c0392b}
.cmds{display:grid;grid-template-columns:repeat(3,1fr);gap:8px;max-width:480px;margin:10px auto;padding:0 8px}
.cmds button{font-size:15px;padding:12px 4px;background:#34495e}
.cmds .v{background:#1e8449}.cmds .m{background:#6c3483}.cmds .n{background:#b9770e}
</style></head><body>
<h1>IArgos 🐶</h1>
<img id="cam" alt="cámara">
<div id="est">conectando…</div>
<div class="pad">
<span></span><button data-d="3">▲</button><span></span>
<button data-d="5">⟲</button><button class="alto" onclick="cmd('alto')">■</button><button data-d="1">⟳</button>
<button data-d="6">◣</button><button data-d="7">▼</button><button data-d="8">◢</button>
</div>
<div class="cmds">
<button class="v" onclick="cmd('sigueme')">Sígueme</button><button class="v" onclick="cmd('explora')">Explora</button><button class="v" onclick="cmd('pelota')">Pelota</button>
<button onclick="cmd('sientate')">Siéntate</button><button onclick="cmd('parate')">Párate</button><button onclick="cmd('echate')">Échate</button>
<button onclick="cmd('saluda')">Pata</button><button onclick="cmd('estira')">Estírate</button><button onclick="cmd('pelea')">Boxea</button>
<button onclick="cmd('lagartijas')">Lagartijas</button><button onclick="cmd('reverencia')">Reverencia</button><button onclick="cmd('patea')">Patada</button>
<button class="m" onclick="cmd('baila')">Baila</button><button class="m" onclick="cmd('menea')">Menea</button><button class="m" onclick="cmd('musica')">Música</button>
<button class="n" onclick="cmd('ladra')">Ladra</button><button class="n" onclick="cmd('chiste')">Chiste</button><button class="n" onclick="cmd('foto')">Foto</button>
<button class="n" onclick="cmd('gira')">Vuelta</button><button class="n" onclick="cmd('vigila')">Guardia</button><button class="n" onclick="cmd('escondidas')">Escondidas</button>
<button class="n" onclick="cmd('hora')">Hora</button><button class="n" onclick="cmd('diario')">Diario</button><button class="n" onclick="cmd('cara')">Cara/cámara</button><button class="n" onclick="cmd('camara')">Cámara 🔄</button>
<button class="n" onclick="cmd('cambia voz')">Cambiar voz</button><button class="v" onclick="cmd('platicar')">Platicar</button><button class="n" onclick="cmd('energia')">Batería</button><button class="n" onclick="cmd('diagnostico')">Diagnóstico</button><button class="n" onclick="window.open('/profundidad.jpg')">Profundidad</button><button class="n" onclick="cmd('chiste')">Chiste</button>
</div>
<script>
function cmd(t){fetch('/cmd?t='+encodeURIComponent(t))}
let rep=null;
document.querySelectorAll('[data-d]').forEach(b=>{
 const d=b.dataset.d;
 const ini=e=>{e.preventDefault();clearInterval(rep);fetch('/mover?d='+d);rep=setInterval(()=>fetch('/mover?d='+d),300)};
 const fin=e=>{if(rep){clearInterval(rep);rep=null;fetch('/mover?d=0')}};
 b.addEventListener('pointerdown',ini);b.addEventListener('pointerup',fin);b.addEventListener('pointerleave',fin);b.addEventListener('pointercancel',fin);
});
const cam=document.getElementById('cam');
function foto(){const i=new Image();i.onload=()=>{cam.src=i.src;setTimeout(foto,250)};i.onerror=()=>setTimeout(foto,1000);i.src='/camara.jpg?'+Date.now()}
foto();
setInterval(()=>fetch('/estado').then(r=>r.json()).then(e=>{
 document.getElementById('est').textContent='BLE '+(e.ble=='CONECTADO'?'OK':'NO')+' · batería '+(e.pila<0?'?':e.pila+'%')+' · IA '+(e.ia?'SÍ':'NO')+' · '+e.motivo+(e.oido?' · 🎤 '+e.oido:'')
}).catch(()=>{}),1000);
</script></body></html>"""
}
