package mx.mexinlabs.mechdogvision

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.ArrayDeque
import java.util.UUID

/**
 * Conexión BLE con el MechDog usando el firmware de fábrica de Hiwonder (el mismo canal que WonderBot).
 *
 * Servicio FFE0: se escribe en FFE1 ("CMD|...|$") y el perro responde por notificaciones en FFE2.
 * Seguridad del firmware de fábrica: si se cae el Bluetooth, el perro deja de caminar solo.
 *
 * Es un singleton para que la pantalla de control y la de visión compartan la misma conexión.
 */
@SuppressLint("MissingPermission") // los permisos se piden en ControlActivity antes de usar esto
object MechDogBle {
    private const val TAG = "MechDogBLE"
    private val SERVICIO = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
    private val ESCRIBIR = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
    private val NOTIFICAR = UUID.fromString("0000ffe2-0000-1000-8000-00805f9b34fb")
    private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    enum class Estado { DESCONECTADO, BUSCANDO, CONECTANDO, CONECTADO }

    @Volatile var estado = Estado.DESCONECTADO; private set
    @Volatile var nombre: String? = null; private set
    @Volatile var bateriaMv: Int? = null; private set
    @Volatile var distanciaMm: Int? = null; private set
    /** Cuándo llegó la última lectura del ultrasónico (para no confiar en una vieja). */
    @Volatile var distanciaT = 0L; private set
    @Volatile var ultimoError: String? = null; private set
    /** Animaciones propias que hay en el perro (CMD|8|n → nombre), con el firmware de IArgos. */
    val propias = java.util.concurrent.ConcurrentHashMap<Int, String>()
    @Volatile var propiasT = 0L; private set

    /** Se llama en el hilo principal cada vez que cambia algo (estado, batería, distancia). */
    var alCambiar: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var gatt: BluetoothGatt? = null
    private var caracEscribir: BluetoothGattCharacteristic? = null
    private val cola = ArrayDeque<ByteArray>()
    private var escribiendo = false
    private var rx = StringBuilder()
    private var escaneando = false

    private fun avisar() = main.post { alCambiar?.invoke() }

    private fun adaptador(ctx: Context): BluetoothAdapter? =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    /** Busca un dispositivo cuyo nombre empiece con "mechdog" durante 10 s y se conecta al primero. */
    fun conectar(ctx: Context) {
        if (estado == Estado.CONECTADO || estado == Estado.CONECTANDO || escaneando) return
        app = ctx.applicationContext
        val ad = adaptador(ctx)
        if (ad == null || !ad.isEnabled) { error("Bluetooth apagado"); return }
        val esc = ad.bluetoothLeScanner ?: run { error("Sin escáner BLE"); return }
        ultimoError = null
        estado = Estado.BUSCANDO; avisar()
        escaneando = true
        val ajustes = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        esc.startScan(null, ajustes, escaneo)
        main.postDelayed({
            if (escaneando) {
                detenerEscaneo()
                if (estado == Estado.BUSCANDO) error("No encontré ningún mechdog (¿está encendido y WonderBot desconectado?)")
            }
        }, 10_000)
    }

    private val escaneo = object : ScanCallback() {
        override fun onScanResult(tipo: Int, r: ScanResult) {
            val n = r.scanRecord?.deviceName ?: r.device.name ?: return
            if (!n.lowercase().startsWith("mechdog")) return
            if (!escaneando) return
            detenerEscaneo()
            Log.i(TAG, "encontrado $n ${r.device.address} rssi=${r.rssi}")
            nombre = n
            abrir(r.device)
        }

        override fun onScanFailed(codigo: Int) {
            escaneando = false
            error("Falló el escaneo BLE ($codigo)")
        }
    }

    private fun detenerEscaneo() {
        escaneando = false
        try { app?.let { adaptador(it)?.bluetoothLeScanner?.stopScan(escaneo) } } catch (_: Exception) {}
    }

    private fun abrir(d: BluetoothDevice) {
        estado = Estado.CONECTANDO; avisar()
        gatt = d.connectGatt(app, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    fun desconectar() {
        detenerEscaneo()
        // Orden de alto antes de soltar la conexión (el firmware también se detiene al perder el BLE).
        if (estado == Estado.CONECTADO) escribirAhora("CMD|3|0|$")
        main.postDelayed({
            gatt?.disconnect(); gatt?.close(); gatt = null
            limpiar(); estado = Estado.DESCONECTADO; avisar()
        }, 150)
    }

    private fun limpiar() {
        caracEscribir = null
        synchronized(cola) { cola.clear(); escribiendo = false }
        rx.clear()
        Bateria.reiniciar()
    }

    private fun error(msg: String) {
        Log.w(TAG, msg)
        ultimoError = msg
        estado = Estado.DESCONECTADO
        avisar()
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, nuevo: Int) {
            Log.i(TAG, "conexión status=$status estado=$nuevo")
            if (nuevo == BluetoothProfile.STATE_CONNECTED) {
                main.post { g.discoverServices() }
            } else if (nuevo == BluetoothProfile.STATE_DISCONNECTED) {
                g.close()
                if (gatt === g) gatt = null
                limpiar()
                if (estado != Estado.DESCONECTADO) error("Se perdió la conexión (status $status)")
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val s = g.getService(SERVICIO)
            val w = s?.getCharacteristic(ESCRIBIR)
            val n = s?.getCharacteristic(NOTIFICAR)
            if (w == null || n == null) { error("El dispositivo no tiene el servicio FFE0"); g.disconnect(); return }
            caracEscribir = w
            g.setCharacteristicNotification(n, true)
            n.getDescriptor(CCCD)?.let {
                @Suppress("DEPRECATION")
                it.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                synchronized(cola) { escribiendo = true; escribiendoDesde = System.currentTimeMillis(); g.writeDescriptor(it) }
            }
            estado = Estado.CONECTADO
            Log.i(TAG, "conectado a $nombre")
            avisar()
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            Log.i(TAG, "notificaciones activadas status=$status")
            siguiente()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) Log.w(TAG, "escritura falló status=$status")
            siguiente()
        }

        @Deprecated("API < 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            recibir(c.value ?: return)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, valor: ByteArray) {
            recibir(valor)
        }
    }

    /** Arma los paquetes "CMD|f|dato|$" que llegan en pedazos y guarda batería y distancia. */
    private fun recibir(b: ByteArray) {
        rx.append(String(b, Charsets.US_ASCII))
        while (true) {
            val ini = rx.indexOf("CMD|")
            val fin = rx.indexOf("$", if (ini < 0) 0 else ini)
            if (ini < 0 || fin < 0) { if (rx.length > 200) rx.clear(); return }
            val partes = rx.substring(ini + 4, fin).split("|").filter { it.isNotEmpty() }
            rx.delete(0, fin + 1)
            Log.i(TAG, "rx $partes")
            when (partes.getOrNull(0)) {
                "6" -> partes.getOrNull(1)?.toIntOrNull()?.let { bateriaMv = it; Bateria.lectura(app, it) }
                "4" -> { distanciaMm = partes.getOrNull(1)?.toIntOrNull(); distanciaT = System.currentTimeMillis() }
                "8" -> partes.getOrNull(1)?.toIntOrNull()?.let { n ->
                    val nom = partes.getOrNull(2).orEmpty()
                    if (nom.isNotBlank()) propias[n] = nom else propias.remove(n)
                    propiasT = System.currentTimeMillis()
                }
            }
            avisar()
        }
    }

    // --- Cambios de dirección suaves (cuidar servos) ---
    /** Dirección de marcha vigente y desde cuándo. */
    @Volatile var dirActual = 0; private set
    @Volatile var dirDesde = 0L; private set
    private var movPendiente: Runnable? = null
    private const val CAMBIO_MIN_MS = 350L   // no cambia de dirección más seguido que esto
    private const val REVERSA_PAUSA_MS = 500L // de adelante a atrás (o al revés): se detiene y espera
    private fun sentido(d: Int) = when (d) { 3 -> 1; 6, 7, 8 -> -1; else -> 0 }

    /**
     * Encola una orden. Las escrituras GATT van de una en una.
     * Las de marcha (CMD|3|d) pasan por un amortiguador: sin reversas de golpe ni cambios a cada rato.
     * El alto siempre es inmediato.
     */
    fun enviar(cmd: String) {
        if (estado != Estado.CONECTADO) return
        val d = if (cmd.startsWith("CMD|3|")) cmd.split('|').getOrNull(2)?.toIntOrNull() else null
        // Todas pasan por el hilo principal y en orden: antes el alto se encolaba después de la orden que le seguía
        // (alto + truco, alto + paseo) y el perro recibía primero el truco y luego el alto que lo cortaba.
        val r = Runnable { if (d == null) encolar(cmd) else mover(d, cmd) }
        if (Looper.myLooper() == Looper.getMainLooper()) r.run() else main.post(r)
    }

    private fun mover(d: Int, cmd: String) {
        movPendiente?.let { main.removeCallbacks(it) }; movPendiente = null
        val ahora = System.currentTimeMillis()
        when {
            d == 0 || d == dirActual -> marcha(d, cmd)
            sentido(d) * sentido(dirActual) < 0 -> {
                marcha(0, "CMD|3|0|$")
                programar(d, cmd, REVERSA_PAUSA_MS)
            }
            dirActual != 0 && ahora - dirDesde < CAMBIO_MIN_MS -> programar(d, cmd, CAMBIO_MIN_MS - (ahora - dirDesde))
            else -> marcha(d, cmd)
        }
    }

    private fun programar(d: Int, cmd: String, ms: Long) {
        val r = Runnable { movPendiente = null; marcha(d, cmd) }
        movPendiente = r
        main.postDelayed(r, ms)
    }

    private fun marcha(d: Int, cmd: String) {
        if (d != dirActual) {
            val ahora = System.currentTimeMillis()
            if (dirActual != 0) Uso.caminado(ahora - dirDesde)
            dirActual = d; dirDesde = ahora
        }
        encolar(cmd)
    }

    @Volatile private var escribiendoDesde = 0L

    private fun encolar(cmd: String) {
        if (estado != Estado.CONECTADO) return
        Log.i(TAG, "tx $cmd")
        synchronized(cola) {
            // Si una escritura no avisó que terminó en 1.5 s, se destraba (si no, ya nada sale aunque diga "conectado").
            if (escribiendo && System.currentTimeMillis() - escribiendoDesde > 1500) {
                Log.w(TAG, "escritura atorada, la suelto")
                escribiendo = false
            }
            // Si la orden es de movimiento, descarta movimientos viejos que aún no salen: solo importa el último.
            if (cmd.startsWith("CMD|3|")) cola.removeAll { String(it).startsWith("CMD|3|") }
            cola.add(cmd.toByteArray(Charsets.US_ASCII))
            if (!escribiendo) siguiente()
        }
    }

    /** Color de la luz del ultrasónico (orden de fábrica CMD|4|3|r|g|b). */
    fun luz(r: Int, g: Int, b: Int) = enviar("CMD|4|3|$r|$g|$b|$")

    /** Velocidad de la marcha 1 = tortuga, 2 = normal, 3 = rápido (firmware de IArgos; el de fábrica la ignora). */
    fun velocidad(n: Int) = enviar("CMD|7|$n|$")

    /** Pide los nombres de las animaciones propias 1..[max] (llegan por CMD|8 a [propias]). */
    fun buscarPropias(max: Int = 12) { propias.clear(); for (n in 1..max) enviar("CMD|8|$n|$") }

    /** Reproduce la animación propia n. */
    fun propia(n: Int) { alto(); enviar("CMD|2|3|$n|$"); Uso.truco() }

    /** Alto inmediato: vacía la cola y manda el alto primero. */
    fun alto() {
        synchronized(cola) { cola.clear() }
        enviar("CMD|3|0|$")
    }

    private fun escribirAhora(cmd: String) {
        synchronized(cola) { cola.clear(); cola.add(cmd.toByteArray(Charsets.US_ASCII)); escribiendo = false }
        siguiente()
    }

    @Suppress("DEPRECATION")
    private fun siguiente() {
        synchronized(cola) {
            val g = gatt
            val c = caracEscribir
            val dato = cola.poll()
            if (g == null || c == null || dato == null) { escribiendo = false; return }
            escribiendo = true
            escribiendoDesde = System.currentTimeMillis()
            c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            c.value = dato
            if (!g.writeCharacteristic(c)) {
                Log.w(TAG, "writeCharacteristic rechazado, reintento")
                cola.addFirst(dato)
                main.postDelayed({ siguiente() }, 30)
            }
        }
    }
}
