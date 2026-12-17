
    
  
package fr.classe.telecommande

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.*

@SuppressLint("MissingPermission") // All Bluetooth entry points are guarded by permission checks.
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val adapter by lazy { getSystemService(BluetoothManager::class.java)?.adapter }
    private var hid: BluetoothHidDevice? = null
    private var registered = false
    private var registering = false
    private var requestingProxy = false
    private var active = false
    private var destroyed = false
    private var host: BluetoothDevice? = null
    private var selectedHost: BluetoothDevice? = null
    private var pendingHost: BluetoothDevice? = null
    private var state = BluetoothProfile.STATE_DISCONNECTED
    private var devices = emptyList<BluetoothDevice>()
    private var connectionDeadline = 0L
    private val events = ArrayDeque<String>()
    private var lastObserved = ""
    private var busy = false
    private var lastSend = -1000L
    private var heldHost: BluetoothDevice? = null
    private var releaseTask: Runnable? = null
    private var report = HidKeyboard.report()
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var journal: TextView
    private lateinit var spinner: Spinner
    private lateinit var connect: Button
    private lateinit var disconnect: Button
    private lateinit var test: Button
    private lateinit var refresh: Button
    private lateinit var pair: Button

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun permitted() = Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    private fun enabled() = permitted() && adapter?.isEnabled == true
    private fun name(device: BluetoothDevice?): String = if (device == null) "Aucun" else runCatching { device.name ?: device.address }.getOrDefault("Appareil Bluetooth")
    private fun log(message: String) {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.FRANCE).format(java.util.Date())
        events.addLast("$stamp  $message")
        while (events.size > 12) events.removeFirst()
        if (::journal.isInitialized) journal.text = events.joinToString("\n")
    }
    private fun note(message: String) { detail.text = message; log(message) }
    private fun stateName(value: Int?) = when(value) {
        BluetoothProfile.STATE_CONNECTED -> "connecté"
        BluetoothProfile.STATE_CONNECTING -> "connexion en cours"
        BluetoothProfile.STATE_DISCONNECTING -> "déconnexion en cours"
        BluetoothProfile.STATE_DISCONNECTED -> "déconnecté"
        else -> "inconnu"
    }
    // The callback remains the primary signal; polling reconciles a late or missed callback.
    private val connectionMonitor = object : Runnable {
        override fun run() {
            if (!active || destroyed) return
            if (registered && enabled()) reconcileConnection()
            handler.postDelayed(this, 1000L)
        }
    }
    private fun reconcileConnection() {
        val service = hid ?: return
        val device = pendingHost ?: host ?: return
        val actual = runCatching { service.getConnectionState(device) }.getOrNull()
        val observed = "${name(device)} : ${stateName(actual)}"
        if (observed != lastObserved) { lastObserved = observed; log("Profil HID : $observed") }
        if (state == BluetoothProfile.STATE_DISCONNECTING) {
            if (actual == BluetoothProfile.STATE_DISCONNECTED) {
                host=null; pendingHost=null; state=actual; connectionDeadline=0L
                note("Déconnecté. Aucune touche ne sera rejouée."); render()
            }
            return
        }
        if (actual == BluetoothProfile.STATE_CONNECTED) {
            if (state != BluetoothProfile.STATE_CONNECTED || host != device) {
                host=device; pendingHost=null; state=actual; connectionDeadline=0L
                note("Connecté à ${name(device)} (état HID vérifié)."); render()
            }
            return
        }
        if (state == BluetoothProfile.STATE_CONNECTED && actual != null) {
            stopSend()
            if (actual == BluetoothProfile.STATE_DISCONNECTED) {
                host=null; pendingHost=null; state=actual; connectionDeadline=0L
                note("Connexion HID perdue (état vérifié)."); render()
            } else {
                pendingHost=device; host=null; state=BluetoothProfile.STATE_CONNECTING
                connectionDeadline=SystemClock.elapsedRealtime()+30000L
                note("Connexion HID interrompue ; vérification en cours."); render()
            }
            return
        }
        if (state == BluetoothProfile.STATE_CONNECTING && connectionDeadline != 0L && SystemClock.elapsedRealtime() >= connectionDeadline) {
            connectionDeadline=0L
            if (actual == BluetoothProfile.STATE_DISCONNECTED) {
                host=null; pendingHost=null; state=actual
                note("Après 30 s : le profil HID reste déconnecté. Vérifie l’association Windows.")
            } else {
                val accepted=runCatching { service.disconnect(device) }.getOrDefault(false)
                state=if(accepted) BluetoothProfile.STATE_DISCONNECTING else BluetoothProfile.STATE_CONNECTING
                note("Après 30 s : état HID ${stateName(actual)}. Annulation ${if(accepted) "demandée" else "refusée"} ; déconnecte manuellement si nécessaire.")
            }
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED) else registerReceiver(receiver, filter)
        if (!permitted()) askPermissions()

