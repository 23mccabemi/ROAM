package com.michael.roam.radio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** Android's Bluetooth permission is missing or was taken away. */
class NoPermission(cause: Throwable? = null) : LinkLost("ROAM needs the Nearby devices permission to reach the radio.", cause)

/** The phone thinks it's paired and the radio doesn't agree. Only the user can clear that. */
class StalePairing : LinkLost("The phone and the radio no longer recognise each other.")

/** The user cancelled pairing or typed the wrong code. */
class PairingFailed : LinkLost("Pairing didn't finish.")

/** One GATT connection to one radio. Used once, then closed. Android allows a single operation at a time, so all go through [once]. */
@SuppressLint("MissingPermission")
class BleTransport(
    private val context: Context,
    private val device: BluetoothDevice,
    /** Called the moment the link comes or goes, on Android's thread, so the phone can be kept from dozing off again. */
    private val onChange: () -> Unit,
) : Link {
    @Volatile override var onNews: () -> Unit = {}

    private class Result(val status: Int, val bytes: ByteArray)

    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var pending: CompletableDeferred<Result>? = null
    private val connected = CompletableDeferred<Unit>()
    @Volatile private var lost: LinkLost? = null
    private val turn = Mutex()

    private var toRadio: BluetoothGattCharacteristic? = null
    private var fromRadio: BluetoothGattCharacteristic? = null
    private var pairedAtStart = false
    @Volatile private var mtuAsked = false

    /** Connects, pairs if needed, and gets ready to read and write. With [patient], waits for the radio to come into range. */
    suspend fun open(patient: Boolean, timeoutMs: Long, onWaiting: () -> Unit = {}) {
        pairedAtStart = guarded { device.bondState == BluetoothDevice.BOND_BONDED }
        gatt = guarded { device.connectGatt(context, patient, callback, BluetoothDevice.TRANSPORT_LE) }
            ?: throw LinkLost("Bluetooth couldn't start a connection.")
        // From here on Android does the waiting.
        if (patient) {
            onWaiting()
            if (connected.isCompleted) onChange()
        }
        withTimeoutOrNull(timeoutMs) { connected.await() } ?: throw LinkLost("The radio is out of range or switched off.")

        // A refused MTU isn't fatal, only slower. Never answering would be, and the next step finds that out.
        mtuAsked = true
        once(10_000) { it.requestMtu(MTU) }
        mtuAsked = false
        val found = once(30_000) { it.discoverServices() }
        val service = guarded { gatt?.getService(SERVICE) }
        if (found?.status != BluetoothGatt.GATT_SUCCESS || service == null) throw LinkLost("This device didn't answer like a Meshtastic radio.")
        toRadio = service.getCharacteristic(TO_RADIO)
        fromRadio = service.getCharacteristic(FROM_RADIO)
        val fromNum = service.getCharacteristic(FROM_NUM)
        if (toRadio == null || fromRadio == null || fromNum == null) throw LinkLost("This device didn't answer like a Meshtastic radio.")
        val switch = fromNum.getDescriptor(NOTIFY_SWITCH) ?: throw LinkLost("This device didn't answer like a Meshtastic radio.")
        // Reading this is protected on every radio that wants pairing, so the code box appears here, where there's time to
        // type. Some radios let the notification switch through unprotected. One without a code just answers.
        allowed { it.readCharacteristic(fromNum) }
        guarded { gatt?.setCharacteristicNotification(fromNum, true) }
        allowed { writeSwitch(it, switch) }
    }

    /** Repeats a protected step until the radio allows it, pairing in between. */
    private suspend fun allowed(start: (BluetoothGatt) -> Boolean) {
        repeat(3) {
            val status = once(if (pairedAtStart) 30_000 else PAIRING_MS, start)?.status ?: end(LinkLost("The radio stopped answering."))
            when {
                status == BluetoothGatt.GATT_SUCCESS -> return
                status !in REFUSED -> throw LinkLost("The radio refused the connection ($status).")
                pairedAtStart -> throw StalePairing()
                else -> pair()
            }
        }
        throw PairingFailed()
    }

    /** Some phones report the refusal at once and pair in the background, others leave starting it to the app. */
    private suspend fun pair() {
        val started = withTimeoutOrNull(3_000) {
            while (guarded { device.bondState } == BluetoothDevice.BOND_NONE) { alive(); delay(200) }
        }
        if (started == null) guarded { device.createBond() }
        var pairingSeen = false
        val done = withTimeoutOrNull(PAIRING_MS) {
            while (true) {
                alive()
                when (guarded { device.bondState }) {
                    BluetoothDevice.BOND_BONDED -> break
                    BluetoothDevice.BOND_BONDING -> pairingSeen = true
                    else -> if (pairingSeen) throw PairingFailed()
                }
                delay(300)
            }
        }
        if (done == null) throw PairingFailed()
    }

    override suspend fun read(): ByteArray {
        val c = fromRadio ?: throw LinkLost("The radio isn't connected.")
        // The radio may hold a read for up to 20 s while it's busy.
        val r = once(30_000) { it.readCharacteristic(c) } ?: end(LinkLost("The radio stopped answering."))
        accept(r.status)
        return r.bytes
    }

    override suspend fun write(bytes: ByteArray) {
        val c = toRadio ?: throw LinkLost("The radio isn't connected.")
        val r = once(20_000) { writeBytes(it, c, bytes) } ?: end(LinkLost("The radio stopped answering."))
        accept(r.status)
    }

    override fun hurry(on: Boolean) {
        val priority = if (on) BluetoothGatt.CONNECTION_PRIORITY_HIGH else BluetoothGatt.CONNECTION_PRIORITY_BALANCED
        try { gatt?.requestConnectionPriority(priority) } catch (e: SecurityException) { die(NoPermission(e)) }
    }

    private fun accept(status: Int) {
        if (status == BluetoothGatt.GATT_SUCCESS) return
        end(if (status in REFUSED && pairedAtStart) StalePairing() else LinkLost("The radio refused a request ($status)."))
    }

    /** Marks the whole connection dead, so the reader notices even when a writer found out first. */
    private fun end(why: LinkLost): Nothing {
        die(why)
        throw why
    }

    /** Safe to call twice and from any thread. */
    fun close() {
        die(LinkLost("The connection was closed."))
        val g = gatt ?: return
        gatt = null
        // Without close(), Android runs out of connections after a few dozen.
        try { g.disconnect() } catch (e: SecurityException) { /* closing anyway */ }
        try { g.close() } catch (e: SecurityException) { /* nothing left to close */ }
    }

    private fun die(why: LinkLost) {
        if (lost == null) lost = why
        connected.completeExceptionally(why)
        pending?.completeExceptionally(why)
        onNews()
    }

    private fun alive() { lost?.let { throw it } }

    /**
     * Runs one GATT operation and waits for its callback. Null when none came, which leaves Android's queue stuck,
     * so callers must treat it as the end of the connection (only the MTU request may shrug it off).
     * It can't be cancelled halfway, because the next operation would then be refused. [close] ends it early.
     */
    private suspend fun once(timeoutMs: Long, start: (BluetoothGatt) -> Boolean): Result? = withContext(NonCancellable) {
        turn.withLock {
            val answer = CompletableDeferred<Result>()
            pending = answer
            try {
                alive()
                var tries = 0
                while (true) {
                    val g = gatt ?: throw LinkLost("The connection was closed.")
                    if (guarded { start(g) }) break
                    // Android says no while it finishes something of its own.
                    if (++tries == 10) end(LinkLost("Bluetooth is stuck."))
                    delay(100)
                    alive()
                }
                withTimeoutOrNull(timeoutMs) { answer.await() }
            } finally {
                pending = null
            }
        }
    }

    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: SecurityException) {
        throw NoPermission(e)
    }

    private fun writeBytes(g: BluetoothGatt, c: BluetoothGattCharacteristic, bytes: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                c.value = bytes
                g.writeCharacteristic(c)
            }
        }

    private fun writeSwitch(g: BluetoothGatt, d: BluetoothGattDescriptor): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(d)
            }
        }

    private fun finish(status: Int, bytes: ByteArray = ByteArray(0)) { pending?.complete(Result(status, bytes)) }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) connected.complete(Unit)
            else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS)
                die(if (pairedAtStart && status in KEY_MISMATCH) StalePairing() else LinkLost("The radio is out of range or switched off."))
            onChange()
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            // Android 14 and some radios change the MTU on their own, possibly while something else is pending.
            if (mtuAsked) finish(status)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = finish(status)
        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = finish(status)
        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) = finish(status)

        // Android 13 and later call the versions with a value; older ones call the others. Never both.
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
            finish(status, value)

        @Deprecated("Needed below Android 13")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
            finish(status, characteristic.value?.copyOf() ?: ByteArray(0))

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) = onNews()

        @Deprecated("Needed below Android 13")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) = onNews()
    }

    companion object {
        val SERVICE: UUID = UUID.fromString("6ba1b218-15a8-461f-9fa8-5dcae273eafd")
        private val TO_RADIO: UUID = UUID.fromString("f75c76d2-129e-4dad-a1dd-7866124401e7")
        private val FROM_RADIO: UUID = UUID.fromString("2c55e69e-4993-11ed-b878-0242ac120002")
        private val FROM_NUM: UUID = UUID.fromString("ed9da18c-a800-4f66-a670-aa7547e34453")
        private val NOTIFY_SWITCH: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        private const val MTU = 517
        /** Someone has to find the radio, read six digits and type them. */
        private const val PAIRING_MS = 90_000L

        /** Answers to a request: not authenticated, not authorised, not encrypted, and Android's own "authentication failed". */
        private val REFUSED = setOf(5, 8, 15, 137)
        /** Reasons for a drop: authentication failed, key missing, bad encryption. Here 8 is an ordinary timeout. */
        private val KEY_MISMATCH = setOf(5, 6, 61, 137)
    }
}
