package com.michael.roam.engine

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/** [Nearby] over Bluetooth Low Energy broadcasts. Nothing connects, so it doesn't disturb the radio's link. */
@SuppressLint("MissingPermission")
class BleNearby(private val context: Context) : Nearby {
    private val main = Handler(Looper.getMainLooper())
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }

    private fun may(permission: String) = Build.VERSION.SDK_INT < 31 || context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    // ---- Broadcasting

    private var next: (() -> ByteArray)? = null
    private var advertiser: BluetoothLeAdvertiser? = null

    private val told = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) { Log.w("ROAM", "Couldn't broadcast: $errorCode") }
    }

    override fun shout(next: (() -> ByteArray)?) {
        main.post {
            this.next = next
            main.removeCallbacks(renew)
            renew.run()
        }
    }

    /** Starting again also gives the phone a new random Bluetooth address, so the old code and the new one can't be linked by it. */
    private val renew = object : Runnable {
        override fun run() {
            try { advertiser?.stopAdvertising(told) } catch (e: RuntimeException) { Log.w("ROAM", "Couldn't stop broadcasting", e) }
            advertiser = null
            val code = next ?: return
            main.postDelayed(this, RENEW_MS)
            if (!may("android.permission.BLUETOOTH_ADVERTISE")) return
            val a = adapter?.bluetoothLeAdvertiser ?: return
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(false)
                .build()
            val data = AdvertiseData.Builder().setIncludeDeviceName(false).addManufacturerData(NO_COMPANY, MARK + code()).build()
            try {
                a.startAdvertising(settings, data, told)
                advertiser = a
            } catch (e: RuntimeException) {
                Log.w("ROAM", "Couldn't broadcast", e)
            }
        }
    }

    // ---- Listening

    private var heard: ((ByteArray, Int) -> Unit)? = null
    private var scanner: BluetoothLeScanner? = null

    private val results = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val bytes = result.scanRecord?.getManufacturerSpecificData(NO_COMPANY) ?: return
            if (bytes.size == MARK.size + FindCode.SIZE) heard?.invoke(bytes.copyOfRange(MARK.size, bytes.size), result.rssi)
        }
        override fun onScanFailed(errorCode: Int) { Log.w("ROAM", "Couldn't listen: $errorCode") }
    }

    override fun listen(heard: ((ByteArray, Int) -> Unit)?) {
        main.post {
            this.heard = heard
            main.removeCallbacks(startScan)
            startScan.run()
        }
    }

    /** Android quietly slows a scan down after a while, so a long search starts over now and then. */
    private val startScan = object : Runnable {
        override fun run() {
            try { scanner?.stopScan(results) } catch (e: RuntimeException) { Log.w("ROAM", "Couldn't stop listening", e) }
            scanner = null
            if (heard == null) return
            main.postDelayed(this, SCAN_MS)
            if (!may(Manifest.permission.BLUETOOTH_SCAN)) return
            val s = adapter?.bluetoothLeScanner ?: return
            val filter = ScanFilter.Builder().setManufacturerData(NO_COMPANY, MARK, ByteArray(MARK.size) { -1 }).build()
            try {
                s.startScan(listOf(filter), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), results)
                scanner = s
            } catch (e: RuntimeException) {
                Log.w("ROAM", "Couldn't listen", e)
            }
        }
    }

    private companion object {
        /** Reserved by the Bluetooth SIG for things without a company number. */
        const val NO_COMPANY = 0xFFFF
        val MARK = byteArrayOf('R'.code.toByte(), 'F'.code.toByte())
        const val RENEW_MS = 60_000L
        const val SCAN_MS = 5 * 60_000L
    }
}
