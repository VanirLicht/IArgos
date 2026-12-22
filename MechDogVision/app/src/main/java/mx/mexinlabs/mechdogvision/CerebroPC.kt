package mx.mexinlabs.mechdogvision

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * Cerebro grande en la PC (MechDog_CEREBRO_PC.bat: Ollama con gemma3:4b).
 * Se busca en la red con un mensaje de difusión; si no está o falla, la plática usa el modelo del teléfono.
 */
object CerebroPC {
    private const val TAG = "MechDogCerebro"
    private const val PUERTO_UDP = 5055

    @Volatile var url: String? = null; private set
    @Volatile private var buscadoT = 0L
    val activo get() = url != null

    private val historia = ArrayList<JSONObject>()

    private const val SISTEMA = "Eres IArgos, un perro robot mexicano: un MechDog con un teléfono como cabeza, " +
        "armado por Eliot. Eres amigable, curioso y bromista. Contesta en español de México, natural, " +
        "como si hablaras en voz alta: máximo dos oraciones cortas, sin emojis, sin listas ni asteriscos."

    /** Busca la PC (tarda hasta ~0.8 s). Devuelve true si la encontró. */
    @Synchronized
    fun buscar(forzar: Boolean = false): Boolean {
        val ahora = System.currentTimeMillis()
        if (!forzar && ahora - buscadoT < 20_000) return activo
        buscadoT = ahora
        try {
            DatagramSocket().use { s ->
                s.broadcast = true
                s.soTimeout = 800
                val msg = "IARGOS?".toByteArray()
                for (dest in listOf("255.255.255.255", "192.168.137.255", "192.168.0.255", "192.168.1.255")) {
                    try { s.send(DatagramPacket(msg, msg.size, InetAddress.getByName(dest), PUERTO_UDP)) } catch (_: Exception) {}
                }
                val buf = ByteArray(128)
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                val r = String(p.data, 0, p.length).trim()
                if (r.startsWith("IARGOS-PC")) {
                    val puerto = r.substringAfter(' ').toIntOrNull() ?: 5056
                    url = "http://${p.address.hostAddress}:$puerto"
                    Log.i(TAG, "cerebro grande en $url")
                    return true
                }
            }
        } catch (e: Exception) {
            if (url != null) Log.i(TAG, "ya no encuentro la PC: ${e.message}")
            url = null
        }
        return false
    }

    fun reiniciar() = synchronized(historia) { historia.clear() }

    /**
     * Pregunta a la PC. Llama [alPedazo] con cada trozo de texto según llega. Lanza excepción si falla
     * (entonces se usa el cerebro del teléfono).
     */
    fun responder(texto: String, alPedazo: (String) -> Unit): String {
        val base = url ?: throw IllegalStateException("sin PC")
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", SISTEMA))
        synchronized(historia) { historia.takeLast(8).forEach { msgs.put(it) } }
        val yo = JSONObject().put("role", "user").put("content", texto)
        msgs.put(yo)
        val c = URL("$base/chat").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 1500
            c.readTimeout = 15_000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(JSONObject().put("messages", msgs).toString().toByteArray()) }
            if (c.responseCode != 200) throw IllegalStateException("PC respondió ${c.responseCode}")
            val sb = StringBuilder()
            c.inputStream.bufferedReader().useLines { lineas ->
                for (l in lineas) {
                    if (l.isBlank()) continue
                    val o = JSONObject(l)
                    val trozo = o.optJSONObject("message")?.optString("content", "") ?: ""
                    if (trozo.isNotEmpty()) { sb.append(trozo); alPedazo(trozo) }
                    if (o.optBoolean("done")) break
                }
            }
            val r = sb.toString()
            synchronized(historia) {
                historia += yo
                historia += JSONObject().put("role", "assistant").put("content", r)
                while (historia.size > 12) historia.removeAt(0)
            }
            return r
        } catch (e: Exception) {
            url = null // que la próxima vez la vuelva a buscar
            throw e
        } finally {
            c.disconnect()
        }
    }
}
