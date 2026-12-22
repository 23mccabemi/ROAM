package com.michael.roam.radio

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.michael.roam.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom
import java.util.concurrent.Executors
import kotlin.random.asKotlinRandom

/** Keeps one radio connected for as long as the user wants it, and finds new ones. */
@SuppressLint("MissingPermission")
class BleRadio(context: Context, scope: CoroutineScope) : Radio {
    private val app: Context = context.applicationContext

    // One thread, so the session and everything below need no locks.
    private val scope = CoroutineScope(
        scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) +
            Executors.newSingleThreadExecutor { Thread(it, "roam-radio").apply { isDaemon = true } }.asCoroutineDispatcher(),
    )
    private val session = Session(
        this.scope, SystemClock::elapsedRealtime, System::currentTimeMillis, SecureRandom().asKotlinRandom(),
    )
    private val adapter: BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter

    override val status: StateFlow<RadioStatus> = session.status.asStateFlow()
    override val channels: StateFlow<List<ChannelInfo>> = session.channels.asStateFlow()
    override val lora: StateFlow<LoraInfo?> = session.lora.asStateFlow()
    override val events: Flow<RadioEvent> = session.events
    private val _found = MutableStateFlow<List<FoundRadio>>(emptyList())
    override val found: StateFlow<List<FoundRadio>> = _found.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    override val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    /**
     * Keeps the phone awake just long enough to connect again or hand the waiting to Android. Always taken with a time
     * limit, and let go as soon as either is done.
     */
    private val awake: PowerManager.WakeLock? = app.getSystemService(PowerManager::class.java)
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "roam:reconnect")?.apply { setReferenceCounted(false) }

    /** The radio the user chose. Null after [disconnect]. */
    @Volatile private var wanted: String? = null
    private var last: String? = null
    private var keeper: Job? = null
    @Volatile private var transport: BleTransport? = null
    private val switching = Mutex()
    /** Something changed that makes it worth trying again now. */
    private val poke = Channel<Unit>(Channel.CONFLATED)

    private var scanner: BluetoothLeScanner? = null
    private var scanEnd: Job? = null
    private var pairingFailures = 0

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    this@BleRadio.scope.launch { onBluetooth(state) }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    @Suppress("DEPRECATION")
                    val device: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    val now = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    val before = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)
                    val address = device?.address ?: return
                    this@BleRadio.scope.launch { onPairing(address, before, now) }
                }
            }
        }
    }

    init {
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED) }
        // Bluetooth isn't the system process, so its broadcasts only reach exported receivers. Only Android can send these.
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        showIdle()
    }

    // Connection

    override fun connect(address: String) {
        scope.launch {
            switching.withLock {
                if (wanted == address && keeper?.isActive == true) { tryNow(); return@withLock }
                hangUp()
                if (!BluetoothAdapter.checkBluetoothAddress(address)) { session.notice("That radio can't be used."); return@withLock }
                if (last != address) session.forgetRadio()
                last = address
                wanted = address
                pairingFailures = 0
                // Searching slows down connecting.
                stopScanning()
                keeper = scope.launch { keepConnected(address) }
            }
        }
    }

    override fun reconnectNow() {
        scope.launch {
            pairingFailures = 0
            if (wanted != null) tryNow() else last?.let { connect(it) }
        }
    }

    override fun disconnect() {
        scope.launch {
            switching.withLock {
                hangUp()
                session.status.value = RadioStatus()
                showIdle()
            }
        }
    }

    private suspend fun hangUp() {
        wanted = null
        // Cut the link first: whatever is waiting on it then ends at once.
        transport?.close()
        keeper?.cancelAndJoin()
        keeper = null
    }

    override fun recheck() {
        scope.launch { if (wanted != null) tryNow() else showIdle() }
    }

    private fun tryNow() { if (status.value.state != LinkState.READY) poke.trySend(Unit) }

    private fun stayAwake() { awake?.acquire(AWAKE_MS) }

    private fun mayDoze() { awake?.let { if (it.isHeld) it.release() } }

    private suspend fun keepConnected(address: String) = try { keepTrying(address) } finally { mayDoze() }

    /** Never gives up. After one direct try Android itself watches for the radio, which works in a sleeping phone. */
    private suspend fun keepTrying(address: String) {
        val retry = Retry()
        var hadLink = false
        while (true) {
            waitForBluetooth()
            stayAwake()
            show(if (hadLink) LinkState.LOST else LinkState.CONNECTING, status.value.note)
            // A poke from before this attempt has nothing left to say.
            poke.tryReceive()
            val startedAt = SystemClock.elapsedRealtime()
            val link = BleTransport(app, adapter!!.getRemoteDevice(address), ::stayAwake)
            transport = link
            val calm = scope.launch {
                status.first { it.state == LinkState.READY }
                mayDoze()
            }
            var keyMismatch = false
            var note: String? = null
            var waitForUser = false
            var ran = false
            try {
                nameOf(address)?.let { name -> session.status.update { it.copy(deviceName = name) } }
                if (retry.patient) openOrPoke(link) else link.open(false, CONNECT_MS)
                ran = true
                session.run(link)
            } catch (e: CancellationException) {
                throw e
            } catch (e: NoPermission) {
                note = e.message
            } catch (e: StalePairing) {
                keyMismatch = true
            } catch (e: PairingFailed) {
                note = PAIRING_NOTE
            } catch (e: LinkLost) {
                note = e.message
            } catch (e: Exception) {
                // Some phones' Bluetooth code throws when it's restarting.
                note = "The phone's Bluetooth had a problem. Trying again."
            } finally {
                calm.cancel()
                link.close()
                transport = null
            }

            val worked = ran && session.synced
            if (worked) { retry.worked(); pairingFailures = 0; hadLink = true }
            else retry.failed(SystemClock.elapsedRealtime() - startedAt, keyMismatch)
            if (pairingFailures >= 2) {
                note = "Pairing didn't finish. Tap reconnect to try again, then enter the code shown on the radio."
                waitForUser = true
            } else if (pairingFailures == 1) note = PAIRING_NOTE

            // Stays up while it keeps trying: bad reception can look the same, and then it clears by itself.
            if (retry.pairingBroken && !waitForUser)
                note = "The phone and this radio no longer recognise each other. If this doesn't clear, forget the radio in the phone's Bluetooth settings, then connect again."
            if (session.restarting) note = "The radio is restarting. This takes about 15 seconds."
            val state = if (hadLink || waitForUser) LinkState.LOST else LinkState.CONNECTING
            if (bluetoothOn() && canConnect()) show(state, note ?: "Looking for the radio.")

            if (waitForUser) {
                poke.tryReceive()
                mayDoze()
                poke.receive()
                retry.reset()
                pairingFailures = 0
            } else {
                val wait = retry.waitMs(session.restarting)
                if (wait > AWAKE_MS) mayDoze()
                if (withTimeoutOrNull(wait) { poke.receive() } != null) retry.reset()
            }
        }
    }

    /** Waits for the radio to come into range. A poke ends the wait, so a direct attempt can follow. */
    private suspend fun openOrPoke(link: BleTransport) = coroutineScope {
        val cut = launch {
            poke.receive()
            link.close()
            poke.trySend(Unit)
        }
        try {
            link.open(true, PATIENT_MS, ::mayDoze)
        } finally {
            cut.cancel()
        }
    }

    private suspend fun waitForBluetooth() {
        while (true) {
            when {
                !canConnect() -> show(LinkState.NEEDS_PERMISSION, null)
                !bluetoothOn() -> show(LinkState.BLUETOOTH_OFF, null)
                else -> return
            }
            mayDoze()
            // The slow check covers phones that don't announce it.
            withTimeoutOrNull(60_000) { poke.receive() }
        }
    }

    private fun onBluetooth(state: Int) {
        when (state) {
            BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                scanEnd?.cancel()
                scanEnd = null
                scanner = null
                _scanning.value = false
                transport?.close()
                if (wanted == null) showIdle() else show(LinkState.BLUETOOTH_OFF, null)
            }
            BluetoothAdapter.STATE_ON -> if (wanted == null) showIdle() else tryNow()
        }
    }

    private fun onPairing(address: String, before: Int, now: Int) {
        if (address != wanted) return
        when {
            now == BluetoothDevice.BOND_BONDING -> session.status.update { it.copy(note = PAIRING_NOTE) }
            now == BluetoothDevice.BOND_BONDED -> {
                pairingFailures = 0
                session.status.update { if (it.note == PAIRING_NOTE) it.copy(note = null) else it }
            }
            // Cancelled or a wrong code. Some radios keep the link open without a usable key, so end it here.
            before == BluetoothDevice.BOND_BONDING -> {
                pairingFailures++
                transport?.close()
            }
            // The old pairing was removed, so a new one can work.
            before == BluetoothDevice.BOND_BONDED -> tryNow()
        }
    }

    private fun show(state: LinkState, note: String?) = session.status.update { it.copy(state = state, note = note) }

    /** What to say while no radio is chosen. */
    private fun showIdle() {
        if (wanted != null) return
        show(
            when {
                !canConnect() -> LinkState.NEEDS_PERMISSION
                !bluetoothOn() -> LinkState.BLUETOOTH_OFF
                else -> LinkState.NO_RADIO
            },
            null,
        )
    }

    private fun bluetoothOn() = adapter?.isEnabled == true

    private fun has(permission: String) = ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED

    private fun canConnect() = Build.VERSION.SDK_INT < 31 || has(Manifest.permission.BLUETOOTH_CONNECT)

    private fun canScan() =
        if (Build.VERSION.SDK_INT >= 31) has(Manifest.permission.BLUETOOTH_SCAN) && canConnect()
        else has(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun nameOf(address: String): String? =
        _found.value.firstOrNull { it.address == address }?.name
            ?: try { adapter?.getRemoteDevice(address)?.name } catch (e: SecurityException) { null }

    // Finding radios

    override fun startScan() {
        scope.launch {
            stopScanning()
            _found.value = emptyList()
            if (!canScan()) {
                if (wanted == null) show(LinkState.NEEDS_PERMISSION, null)
                return@launch
            }
            if (Build.VERSION.SDK_INT < 31 && !LocationManagerCompat.isLocationEnabled(app.getSystemService(LocationManager::class.java)))
                session.notice("Turn on location so this phone can find radios.")
            val s = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
            if (s == null) {
                showIdle()
                return@launch
            }
            if (wanted == null) showIdle()
            val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(BleTransport.SERVICE)).build()
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            try {
                s.startScan(listOf(filter), settings, onScan)
            } catch (e: SecurityException) {
                if (wanted == null) show(LinkState.NEEDS_PERMISSION, null)
                return@launch
            } catch (e: IllegalStateException) {
                // Bluetooth went off a moment ago.
                return@launch
            }
            scanner = s
            _scanning.value = true
            scanEnd = scope.launch {
                delay(SCAN_MS)
                scanEnd = null
                stopScanning()
            }
        }
    }

    override fun stopScan() {
        scope.launch {
            stopScanning()
            _found.value = emptyList()
        }
    }

    /** What was found stays on the list, so it doesn't vanish while someone is choosing. */
    private fun stopScanning() {
        scanEnd?.cancel()
        scanEnd = null
        _scanning.value = false
        val s = scanner ?: return
        scanner = null
        try { s.stopScan(onScan) } catch (e: SecurityException) { /* the scan ended with the permission */ } catch (e: IllegalStateException) { /* and with Bluetooth */ }
    }

    private val onScan = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val radio = try {
                val device = result.device
                FoundRadio(device.address, result.scanRecord?.deviceName ?: device.name ?: "", result.rssi, device.bondState == BluetoothDevice.BOND_BONDED)
            } catch (e: SecurityException) {
                return
            }
            _found.update { list ->
                val old = list.indexOfFirst { it.address == radio.address }
                // The name comes in a separate packet and is sometimes missing.
                val named = if (radio.name.isNotEmpty()) radio else radio.copy(name = list.getOrNull(old)?.name ?: "Meshtastic radio")
                if (old < 0) list + named else list.toMutableList().also { it[old] = named }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            // 1 means a scan is already running, which is fine.
            if (errorCode == SCAN_FAILED_ALREADY_STARTED) return
            session.notice("The phone wouldn't search for radios. Wait half a minute and try again.")
            scope.launch { stopScanning() }
        }
    }

    // The rest is the session's

    override fun send(packet: OutPacket): Long = session.send(packet)
    override fun clearQueue(match: (OutPacket) -> Boolean) = session.clearQueue(match)

    override suspend fun writeChannel(channel: ChannelInfo) = wanted != null && session.writeChannel(channel)
    override suspend fun setRegion(code: Int) = wanted != null && session.setRegion(code)
    override suspend fun writeLora(lora: LoraInfo) = wanted != null && session.writeLora(lora)
    override suspend fun setOwner(longName: String, shortName: String) = wanted != null && session.setOwner(longName, shortName)
    override suspend fun setScreenSeconds(seconds: Int) = wanted != null && session.setScreenSeconds(seconds)

    private companion object {
        const val CONNECT_MS = 35_000L
        const val PATIENT_MS = 15 * 60_000L
        const val SCAN_MS = 20_000L
        /** Covers one direct try and the longest ordinary pause. */
        const val AWAKE_MS = 90_000L
        const val PAIRING_NOTE = "To pair, enter the code shown on the radio. A radio without a screen uses 123456."
    }
}
