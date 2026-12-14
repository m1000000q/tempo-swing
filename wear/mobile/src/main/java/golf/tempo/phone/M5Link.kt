package golf.tempo.phone

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.io.File
import java.util.UUID

/**
 * The Bluetooth link to the M5StickC putt sensor ("Golf Putt M5", Nordic UART service).
 * While the app is open it scans, connects, sets the stick's clock and asks for the putts it has
 * stored since the last one the phone has ("SYNC <ts>"). Putts are kept, one line each as the stick
 * sends them, in m5_putts.txt; a putt made while connected arrives at once.
 * All callbacks to the activity run on the main thread. Permissions are the caller's job.
 */
@SuppressLint("MissingPermission")
class M5Link(private val ctx: Context, private val onChange: () -> Unit) {
    enum class State { OFF, SEARCHING, CONNECTING, SYNCING, CONNECTED }

    var state = State.OFF; private set
    /** Last INFO from the stick: fw, bat, lefty, path. */
    var info: Map<String, String> = emptyMap(); private set
    /** Putts received in the last sync (for the status line). */
    var lastSyncNew = 0; private set

    private val main = Handler(Looper.getMainLooper())
    private val store = File(ctx.filesDir, "m5_putts.txt")
    private val byTs = LinkedHashMap<Long, String>()
    private var gatt: BluetoothGatt? = null
    private var rx: BluetoothGattCharacteristic? = null
    private val writes = ArrayDeque<String>()
    private var writing = false
    private val inBuf = StringBuilder()
    private var counting = 0
    private var running = false

    init {
        if (store.exists()) store.readLines().forEach { add(it, save = false) }
    }

    /** Putts the stick has sent, oldest first, with their head traces. */
    fun putts(): List<Pair<Putt, Trace?>> = byTs.values.mapNotNull { parseM5Putt(it) }.sortedBy { it.first.ts }

    private fun add(line: String, save: Boolean): Boolean {
        val p = parseM5Putt(line)?.first ?: return false
        if (byTs.containsKey(p.ts)) return false
        byTs[p.ts] = line
        if (save) store.appendText(line + "\n")
        return true
    }

    /**
     * Newest putt time the phone has, skipping ones stamped in the future (the stick's clock before
     * the phone first set it): "SYNC" asks for everything after it.
     */
    private fun syncFrom(): Long {
        val now = System.currentTimeMillis() + 86_400_000L
        return byTs.keys.filter { it in 1..now }.maxOrNull() ?: 0L
    }

    private val adapter get() = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    fun start() {
        if (running) return
        running = true
        scan()
    }

    fun stop() {
        running = false
        main.removeCallbacksAndMessages(null)
        try { adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) {}
        try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {}
        gatt = null; rx = null; writes.clear(); writing = false
        set(State.OFF)
    }

    /** Bluetooth is turned off on the phone. */
    val bluetoothOff get() = adapter?.isEnabled != true

    private fun set(s: State) { state = s; main.post(onChange) }

    private fun scan() {
        if (!running) return
        val sc = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (sc == null) { set(State.OFF); retry(); return }
        set(State.SEARCHING)
        try {
            sc.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(SVC)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCb)
        } catch (_: Exception) { set(State.OFF); retry() }
    }

    /** Try again in a few seconds (Bluetooth off, stick out of range or switched off). */
    private fun retry() { if (running) main.postDelayed({ if (running && gatt == null) scan() }, 4000) }

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            if (gatt != null || !running) return
            try { adapter?.bluetoothLeScanner?.stopScan(this) } catch (_: Exception) {}
            connect(r.device)
        }
        override fun onScanFailed(errorCode: Int) { set(State.OFF); retry() }
    }

    private fun connect(d: BluetoothDevice) {
        set(State.CONNECTING)
        gatt = d.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE)
    }

    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                main.post { if (!g.requestMtu(247)) g.discoverServices() }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                g.close()
                main.post {
                    if (gatt === g) { gatt = null; rx = null; writes.clear(); writing = false; inBuf.setLength(0) }
                    if (running) { set(State.SEARCHING); retry() }
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { main.post { g.discoverServices() } }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(SVC)
            val tx = svc?.getCharacteristic(TX)
            rx = svc?.getCharacteristic(RX)
            if (tx == null || rx == null) { g.disconnect(); return }
            g.setCharacteristicNotification(tx, true)
            val cccd = tx.getDescriptor(CCCD) ?: run { g.disconnect(); return }
            main.post {
                if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                else @Suppress("DEPRECATION") run { cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(cccd) }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post {
                set(State.SYNCING)
                counting = 0
                send("TIME ${System.currentTimeMillis()}")
                send("SYNC ${syncFrom()}")
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            main.post { writing = false; pump() }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            val s = String(value, Charsets.UTF_8)
            main.post { received(s) }
        }

        @Deprecated("Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= 33) return
            @Suppress("DEPRECATION") val s = String(c.value ?: return, Charsets.UTF_8)
            main.post { received(s) }
        }
    }

    private fun send(cmd: String) { writes.addLast(cmd + "\n"); pump() }

    private fun pump() {
        val g = gatt ?: return; val c = rx ?: return
        if (writing || writes.isEmpty()) return
        val bytes = writes.removeFirst().toByteArray(Charsets.UTF_8)
        writing = true
        val ok = if (Build.VERSION.SDK_INT >= 33)
            g.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS
        else @Suppress("DEPRECATION") run { c.value = bytes; c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; g.writeCharacteristic(c) }
        if (!ok) { writing = false; writes.addFirst(String(bytes, Charsets.UTF_8)); main.postDelayed({ pump() }, 100) }
    }

    private fun received(chunk: String) {
        inBuf.append(chunk)
        while (true) {
            val nl = inBuf.indexOf("\n"); if (nl < 0) break
            val line = inBuf.substring(0, nl).trim(); inBuf.delete(0, nl + 1)
            handleLine(line)
        }
    }

    private fun handleLine(line: String) {
        when {
            line.startsWith("INFO") -> { info = parseM5Info(line); onChange() }
            line == "END" -> { lastSyncNew = counting; set(State.CONNECTED) }
            line.startsWith("PUTT ") -> if (add(line, save = true)) {
                if (state == State.SYNCING) counting++ else lastSyncNew++
                onChange()
            }
        }
    }

    companion object {
        val SVC: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        val RX: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
        val TX: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
