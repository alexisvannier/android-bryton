package fr.brytonfit

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import java.io.File
import java.io.PrintWriter
import java.util.UUID

class Progress(val current: Int, val total: Int) {
    val text get() = "Téléchargement $current/$total"
}

/** Waits for the Rider One and downloads its new rides each time it connects. */
@SuppressLint("MissingPermission") // MainActivity starts the service only once permissions are granted
class SyncService : Service() {
    private lateinit var store: FitStore
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var gatt: BluetoothGatt? = null
    private var raw: PrintWriter? = null

    // Used on the handler thread only.
    private val session = SyncSession(SessionIo())
    private val writes = ArrayDeque<ByteArray>()
    private var writing = false
    private var ready = false
    private val timeout = Runnable {
        writes.clear()
        session.onTimeout()
    }
    private val retryWrite = Runnable { writeNext() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = FitStore(this)
        thread = HandlerThread("ble").apply { start() }
        handler = Handler(thread.looper)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Synchronisation", NotificationManager.IMPORTANCE_LOW))
    }

    /** Also called while running, to look for new rides. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(1, notification("En attente du Rider One"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        running = true
        if (gatt == null) {
            connect()
        } else {
            handler.post {
                when {
                    !ready -> Journal.add("Compteur non connecté : allume-le")
                    session.busy -> Journal.add("Téléchargement déjà en cours")
                    else -> session.start()
                }
            }
        }
        // Only the user starts the service: Android must not bring it back after closing the app.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        gatt?.close()
        gatt = null
        handler.post {
            session.stop()
            writes.clear()
            raw?.close()
        }
        thread.quitSafely()
        Journal.add("Synchronisation arrêtée")
        super.onDestroy()
    }

    private fun connect() {
        val adapter = getSystemService(BluetoothManager::class.java).adapter
        val device = adapter?.bondedDevices?.firstOrNull { it.name?.replace(" ", "").equals("RiderOne", true) }
        if (device == null) {
            Journal.add("Aucun RiderOne appairé, ou Bluetooth coupé")
            stopSelf()
            return
        }
        raw = PrintWriter(File(getExternalFilesDir(null), "paquets-${System.currentTimeMillis()}.txt"))
        Journal.add("En attente du RiderOne")
        // autoConnect waits for the device and reconnects after each loss.
        gatt = device.connectGatt(
            this, true, callback, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, handler,
        )
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Journal.add("Connecté au RiderOne")
                if (!g.discoverServices()) Journal.add("Lecture des services refusée")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Journal.add("Déconnecté (code $status)")
                ready = false
                writes.clear()
                writing = false
                session.stop()
                raw?.flush()
                show("En attente du Rider One")
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = subscribe(g, COMMAND)

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            when {
                status != BluetoothGatt.GATT_SUCCESS -> Journal.add("Abonnement refusé (code $status)")
                d.characteristic.uuid == COMMAND -> subscribe(g, DATA)
                else -> {
                    ready = true
                    session.start()
                }
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writing = false
            // A lost command is caught by the session timeout.
            if (status != BluetoothGatt.GATT_SUCCESS) Journal.add("Commande refusée (code $status)")
            writeNext()
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            when (c.uuid) {
                COMMAND -> {
                    trace("<c", value)
                    session.onCommand(value)
                }
                DATA -> {
                    trace("<d", value)
                    session.onData(value)
                }
            }
        }
    }

    private fun subscribe(g: BluetoothGatt, uuid: UUID) {
        val c = g.getService(SERVICE)?.getCharacteristic(uuid)
        val d = c?.getDescriptor(CLIENT_CONFIG)
        val ok = c != null && d != null && g.setCharacteristicNotification(c, true) &&
            g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
        if (!ok) Journal.add("Canal du compteur inaccessible")
    }

    /** Android accepts one write at a time. */
    private fun writeNext() {
        if (writing) return
        val g = gatt ?: return
        val c = g.getService(SERVICE)?.getCharacteristic(COMMAND) ?: return
        val value = writes.firstOrNull() ?: return
        val code = g.writeCharacteristic(c, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        if (code == BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY) {
            // Another app is writing to the device. The session timeout ends this if it lasts.
            handler.removeCallbacks(retryWrite)
            handler.postDelayed(retryWrite, BUSY_RETRY_MS)
            return
        }
        writes.removeFirst()
        trace(">c", value)
        writing = code == BluetoothStatusCodes.SUCCESS
        if (!writing) Journal.add("Envoi impossible (code $code)")
    }

    private fun trace(direction: String, value: ByteArray) {
        raw?.println("${System.currentTimeMillis()} $direction ${value.joinToString("") { "%02x".format(it) }}")
    }

    private inner class SessionIo : SyncSession.Io {
        private val saved by lazy { getSharedPreferences("rides", MODE_PRIVATE) }

        override fun send(command: ByteArray) {
            writes.addLast(command)
            writeNext()
        }

        override fun startTimer() {
            handler.removeCallbacks(timeout)
            handler.postDelayed(timeout, TIMEOUT_MS)
        }

        override fun stopTimer() = handler.removeCallbacks(timeout)

        override fun isSaved(id: Int) = saved.contains(id.toString())

        override fun save(id: Int?, ride: ByteArray): Boolean = try {
            val name = FitFile.fileName(ride) ?: "sortie-${id ?: System.currentTimeMillis()}.fit"
            val new = store.save(name, ride)
            if (id != null) saved.edit().putBoolean(id.toString(), true).apply()
            Journal.add(if (new) "Sauvegardé : $name (${ride.size} octets)" else "Déjà sauvegardé : $name")
            true
        } catch (e: Exception) {
            Journal.add("ÉCHEC d'écriture : ${e.message}")
            false
        }

        override fun progress(current: Int, total: Int) {
            progress = if (total > 0) Progress(current, total) else null
            Journal.changed()
            progress?.let { show(it.text) }
        }

        override fun log(message: String) {
            raw?.flush()
            Journal.add(message)
            if (!session.busy) show(message)
        }
    }

    private fun show(text: String) {
        if (running) getSystemService(NotificationManager::class.java).notify(1, notification(text))
    }

    private fun notification(text: String): Notification =
        Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Bryton FIT")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply { progress?.let { setProgress(it.total, it.current, false) } }
            .setContentIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
            .addAction(
                Notification.Action.Builder(
                    null,
                    "Arrêter",
                    PendingIntent.getService(
                        this,
                        0,
                        Intent(this, SyncService::class.java).setAction(ACTION_STOP),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).build(),
            )
            .build()

    companion object {
        private const val ACTION_STOP = "fr.brytonfit.STOP"
        private const val CHANNEL = "listen"
        private const val TIMEOUT_MS = 10_000L
        private const val BUSY_RETRY_MS = 20L
        private val SERVICE = UUID.fromString("454D7788-A122-058D-9B42-9D0F3772AF82")
        private val COMMAND = UUID.fromString("454D2288-A122-058D-9B42-9D0F3772AF82")
        private val DATA = UUID.fromString("454D1188-A122-058D-9B42-9D0F3772AF82")
        private val CLIENT_CONFIG = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        @Volatile var running = false
            private set

        /** Null when no ride is being downloaded. */
        @Volatile var progress: Progress? = null
            private set
    }
}
