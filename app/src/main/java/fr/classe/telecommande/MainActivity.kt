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
    }

    private fun buildUi() {
        val dark=Color.rgb(34,60,50); val green=Color.rgb(56,104,84)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12),dp(12),dp(12),dp(24)); setBackgroundColor(Color.rgb(237,242,235)) }
        fun label(s: String, size: Float, color: Int = dark): TextView = TextView(this).apply { text=s; textSize=size; setTextColor(color); setPadding(0,dp(5),0,dp(5)) }
        fun panel(title: String): LinearLayout = LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL; setPadding(dp(12),dp(8),dp(12),dp(10))
            background=GradientDrawable().apply { setColor(Color.WHITE); cornerRadius=dp(12).toFloat(); setStroke(dp(1),Color.rgb(214,225,215)) }
            root.addView(this,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(9) })
            if(title.isNotEmpty()) addView(label(title,17f).apply { setTypeface(null,Typeface.BOLD) })
        }
        fun makeButton(s: String, action: (() -> Unit)? = null): Button = Button(this).apply {
            text=s; isAllCaps=false; textSize=15f; minHeight=dp(50); minimumHeight=dp(50)
            if(action==null) isEnabled=false else setOnClickListener { action() }
        }
        fun addButton(parent: LinearLayout,s:String, action: (() -> Unit)? = null): Button = makeButton(s,action).also { parent.addView(it,LinearLayout.LayoutParams(-1,-2)) }
        fun row(parent:LinearLayout,vararg buttons:Button) { parent.addView(LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; buttons.forEach { addView(it,LinearLayout.LayoutParams(0,-2,1f)) } }) }
        val header=panel("")
        header.addView(label("Télécommande pédagogique",23f).apply { setTypeface(null,Typeface.BOLD) })
        header.addView(label("Les Chroniques d’un inconnu",16f))
        header.addView(label("PROTOTYPE 0.1.0 · CORRECTIF HID 1",12f,green))
        status = label("Initialisation…", 17f); header.addView(status)
        header.addView(label("Ordinateur associé", 14f))
        spinner = Spinner(this).apply { minimumHeight=dp(48); onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) { selectedHost=null }
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) { selectedHost=devices.getOrNull(position); render() }
        } }; header.addView(spinner)
        connect=makeButton("Connecter") { connectHost() }; disconnect=makeButton("Déconnecter") { disconnectHost() }; row(header,connect,disconnect)
        refresh=addButton(header,"Actualiser / autoriser") { if (!permitted()) askPermissions() else if (!enabled()) startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) else prepare() }
        pair=addButton(header,"Associer un ordinateur dans Windows") { discover() }
        val diagnostic=panel("Test Bluetooth")
        test=addButton(diagnostic,"Envoyer la touche H (test)") { sendTest() }
        detail=label("Ouvre la page de diagnostic sur le PC avant le test.",14f); diagnostic.addView(detail)
        diagnostic.addView(Switch(this).apply { text="Maintenir l’écran allumé"; isChecked=true; setOnCheckedChangeListener { _, checked -> if (checked) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } })
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val logs=panel("Journal Bluetooth")
        journal=label("Aucun événement pour le moment.",12f); logs.addView(journal)
        addButton(logs,"Copier le journal") {
            val clipboard=getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("Diagnostic HID",events.joinToString("\n")))
            Toast.makeText(this,"Journal copié",Toast.LENGTH_SHORT).show()
        }
        root.addView(label("APERÇU DE LA FUTURE TÉLÉCOMMANDE · commandes inactives",12f))
        val nav=panel("Navigation")
        row(nav,makeButton("Retour"),makeButton("Continuer")); row(nav,makeButton("Suspendre"),makeButton("Reprendre")); addButton(nav,"Sauvegarder")
        val choices=panel("Choix majoritaire")
        val abcd=listOf("A","B","C","D").map { makeButton(it).apply { textSize=24f; minHeight=dp(64) } }
        row(choices,*abcd.toTypedArray())
        val rate=panel("Réussite collective")
        rate.addView(label("50 %   ·   Coefficient × 1,00",23f))
        row(rate,makeButton("−5 %"),makeButton("+5 %"))
        rate.addView(SeekBar(this).apply { max=100; progress=50; isEnabled=false; contentDescription="Aperçu de la jauge de réussite" })
        row(rate,makeButton("0 %"),makeButton("25 %"),makeButton("50 %")); row(rate,makeButton("75 %"),makeButton("90 %"),makeButton("100 %"))
        addButton(rate,"Valider le taux"); addButton(rate,"Saisir les effectifs A / B / C / D")
        val combat=panel("Combat")
        addButton(combat,"Choix de l’arme · aperçu")
        addButton(combat,"Afficher la correction"); addButton(combat,"Valider les résultats"); addButton(combat,"Attaque du héros"); addButton(combat,"Contre-attaque éventuelle"); addButton(combat,"Attaque de l’adversaire"); addButton(combat,"Tour suivant")
        root.addView(label("Aucune commande de jeu ne part de ce prototype. Garde l’application au premier plan.",14f))
        setContentView(ScrollView(this).apply { addView(root); isFillViewport=true }); render()
    }

    private fun askPermissions() {
        if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_ADVERTISE), 101)
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if (requestCode == 101) { if (permitted()) prepare() else { note("Autorisation requise : Appareils à proximité."); render() } }
    }
    override fun onResume() {
        super.onResume(); active=true
        if (permitted()) prepare() else render()
        handler.removeCallbacks(connectionMonitor); handler.post(connectionMonitor)
    }
    override fun onStop() {
        active=false; handler.removeCallbacks(connectionMonitor); stopSend()
        log("Application quittée : arrêt volontaire du HID.")
        if (permitted()) {
            (host ?: pendingHost)?.let { runCatching { hid?.disconnect(it) } }
            if (registered || registering) runCatching { hid?.unregisterApp() }
        }
        registered=false; registering=false; host=null; pendingHost=null; connectionDeadline=0L; state=BluetoothProfile.STATE_DISCONNECTED
        super.onStop()
    }
    override fun onDestroy() {
        destroyed=true; handler.removeCallbacksAndMessages(null); runCatching { unregisterReceiver(receiver) }
        hid?.let { runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE,it) } }; hid=null
        super.onDestroy()
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            if (!enabled()) { stopSend(); registered=false; registering=false; host=null; pendingHost=null; state=BluetoothProfile.STATE_DISCONNECTED; render() }
            else if (active) prepare()
        }
    }
    private fun refreshDevices() {
        val previous = selectedHost
        devices = if (enabled()) runCatching { adapter?.bondedDevices.orEmpty().sortedBy { name(it) } }.getOrDefault(emptyList()) else emptyList()
        spinner.adapter=ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, if(devices.isEmpty()) listOf("Aucun appareil associé") else devices.map { "${name(it)} · ${it.address.takeLast(5)}" })
        val index=devices.indexOf(previous).coerceAtLeast(0); spinner.setSelection(index); selectedHost=devices.getOrNull(index)
    }
    private fun prepare() {
        if (!active || destroyed) return
        if (!enabled()) { render(); return }
        refreshDevices()
        if (hid != null) { registerHid(); render(); return }
        if (requestingProxy) return
        requestingProxy=true
        val requested=runCatching { adapter?.getProfileProxy(this, listener, BluetoothProfile.HID_DEVICE)==true }.getOrDefault(false)
        if (!requested) { requestingProxy=false; note("Le service HID Device n’est pas accessible.") }
        else handler.postDelayed({ if (requestingProxy && hid==null) { requestingProxy=false; note("Pas de réponse du service HID. Actualise ou redémarre le Bluetooth."); render() } },10000)
        render()
    }
    private val listener = object: BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) { handler.post {
            if(profile != BluetoothProfile.HID_DEVICE) return@post
            if(destroyed) { adapter?.closeProfileProxy(profile,proxy); return@post }
            if(hid != null && hid !== proxy) adapter?.closeProfileProxy(profile,hid)
            hid=proxy as BluetoothHidDevice; requestingProxy=false; registered=false; registering=false
            if(active) registerHid(); render()
        } }
        override fun onServiceDisconnected(profile: Int) { handler.post {
            if(profile!=BluetoothProfile.HID_DEVICE || destroyed) return@post
            stopSend(); hid=null; registered=false; registering=false; requestingProxy=false; host=null; pendingHost=null; state=BluetoothProfile.STATE_DISCONNECTED; note("Service HID déconnecté. Actualise manuellement."); render()
        } }
    }
    private fun registerHid() {
        if (!active || !enabled() || registered || registering) return
        val service=hid ?: return
        registering=true
        val accepted=runCatching { service.registerApp(HidKeyboard.settings(),null,null,mainExecutor,callback) }.getOrDefault(false)
        if(!accepted) { registering=false; note("Enregistrement HID refusé. Ferme l’autre application clavier Bluetooth et réessaie.") }
        else { note("Enregistrement du clavier HID…"); handler.postDelayed({ if(registering) { registering=false; note("Aucune confirmation HID. Actualise après avoir fermé les autres applications HID."); render() } },10000) }
    }
    private val callback=object: BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, isRegistered: Boolean) {
            if(destroyed) return
            log("Notification enregistrement HID : $isRegistered")
            registering=false; registered=isRegistered
            if(!active && isRegistered) { runCatching { hid?.unregisterApp() }; registered=false; return }
            if(!isRegistered) { stopSend(); host=null; pendingHost=null; state=BluetoothProfile.STATE_DISCONNECTED; note("Clavier HID désenregistré. Actualise pour reconnecter.") }
            else { note("Clavier HID enregistré. Sélectionne ton ordinateur."); val connected=runCatching { hid?.connectedDevices.orEmpty() }.getOrDefault(emptyList()); connected.firstOrNull()?.let { host=it; state=BluetoothProfile.STATE_CONNECTED } }
            render()
        }
        override fun onConnectionStateChanged(device: BluetoothDevice, newState: Int) {
            if(destroyed) return
            log("Notification ${name(device)} : ${stateName(newState)}")
            if(!active || !registered) { if(newState==BluetoothProfile.STATE_CONNECTED) runCatching { hid?.disconnect(device) }; return }
            if(state==BluetoothProfile.STATE_DISCONNECTING && newState==BluetoothProfile.STATE_CONNECTED) return
            if(newState==BluetoothProfile.STATE_CONNECTED) {
                if(host!=null && host!=device) { runCatching { hid?.disconnect(device) }; return }
                if(pendingHost!=null && pendingHost!=device) { runCatching { hid?.disconnect(device) }; return }
                host=device; pendingHost=null; state=newState; connectionDeadline=0L; note("Connecté à ${name(device)}. Ouvre la page de diagnostic sur le PC.")
            } else if(device==host || device==pendingHost) {
                stopSend(); state=newState
                if(newState==BluetoothProfile.STATE_DISCONNECTED) { host=null; pendingHost=null; connectionDeadline=0L; note("Déconnecté (notification Android). Aucune touche ne sera rejouée.") }
            }
            render()
        }
        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            if(!enabled()) return
            if(id.toInt()==0 && type==BluetoothHidDevice.REPORT_TYPE_INPUT) runCatching { hid?.replyReport(device,type,id,report.copyOf()) }
            else if(id.toInt()==0 && type==BluetoothHidDevice.REPORT_TYPE_OUTPUT) runCatching { hid?.replyReport(device,type,id,byteArrayOf(0)) }
            else runCatching { hid?.reportError(device,BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID) }
        }
        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            if(!enabled()) return
            val result=if(id.toInt()==0 && type==BluetoothHidDevice.REPORT_TYPE_OUTPUT && data.size==1) BluetoothHidDevice.ERROR_RSP_SUCCESS else BluetoothHidDevice.ERROR_RSP_INVALID_PARAM
            runCatching { hid?.reportError(device,result) }
        }
    }
    private fun discover() {
        if(!enabled()) { prepare(); return }
        if(Build.VERSION.SDK_INT>=31 && checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)!=PackageManager.PERMISSION_GRANTED) { askPermissions(); return }
        runCatching { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION,120)) }.onFailure { note("Impossible d'activer la visibilité. Utilise les paramètres Bluetooth Android.") }
    }
    private fun connectHost() {
        if(!active || !enabled() || !registered || state!=BluetoothProfile.STATE_DISCONNECTED) return
        val device=selectedHost ?: return
        pendingHost=device; state=BluetoothProfile.STATE_CONNECTING; lastObserved=""; connectionDeadline=SystemClock.elapsedRealtime()+30000L; render()
        val accepted=runCatching { hid?.connect(device)==true }.getOrDefault(false)
        if(!accepted) { pendingHost=null; state=BluetoothProfile.STATE_DISCONNECTED; note("Demande refusée. Vérifie l’association Windows, puis réessaie."); render(); return }
        note("Connexion demandée… vérification HID pendant 30 s.")
        reconcileConnection()
    }
    private fun disconnectHost() {
        val device=host ?: pendingHost ?: return
        stopSend()
        if(!enabled()) return
        val accepted=runCatching { hid?.disconnect(device)==true }.getOrDefault(false)
        if(accepted) { state=BluetoothProfile.STATE_DISCONNECTING; connectionDeadline=0L; note("Déconnexion demandée…"); handler.postDelayed({ if(state==BluetoothProfile.STATE_DISCONNECTING && (host ?: pendingHost)==device) { reconcileConnection(); if(state==BluetoothProfile.STATE_DISCONNECTING) note("Déconnexion non confirmée. Vérifie Windows ou coupe le Bluetooth.") } },5000) }
        else note("Déconnexion refusée ; vérifie Windows.")
        render()
    }
    private fun sendTest() {
        val device=host ?: return; val service=hid ?: return
        val now=SystemClock.elapsedRealtime()
        if(!active || !enabled() || !registered || state!=BluetoothProfile.STATE_CONNECTED || busy || now-lastSend<500) return
        if(runCatching { service.getConnectionState(device) }.getOrNull()!=BluetoothProfile.STATE_CONNECTED) { note("Connexion non confirmée ; envoi annulé."); reconcileConnection(); render(); return }
        busy=true; lastSend=now; heldHost=device; report=HidKeyboard.report(HidKeyboard.TEST_USAGE); render()
        val accepted=runCatching { service.sendReport(device,HidKeyboard.REPORT_ID,report) }.getOrDefault(false)
        if(!accepted) { stopSend(); note("Envoi refusé. Aucun rejeu automatique."); render(); return }
        val task=Runnable {
            releaseTask=null; report=HidKeyboard.report()
            val released=if(enabled() && host==device && registered && state==BluetoothProfile.STATE_CONNECTED) runCatching { service.sendReport(device,HidKeyboard.REPORT_ID,report) }.getOrDefault(false) else false
            heldHost=null; busy=false
            if(released) note("Rapports appui et relâchement acceptés par Android. Vérifie le PC.")
            else { note("Relâchement non confirmé. Déconnecte/reconnecte avant un nouvel essai."); disconnectHost() }
            render()
        }
        releaseTask=task; handler.postDelayed(task,60)
    }
    private fun stopSend() {
        releaseTask?.let { handler.removeCallbacks(it) }; releaseTask=null; report=HidKeyboard.report()
        heldHost?.let { device -> if(enabled()) runCatching { hid?.sendReport(device,HidKeyboard.REPORT_ID,report) } }
        heldHost=null; busy=false
    }
    private fun render() {
        if(!::status.isInitialized || !::test.isInitialized || !::pair.isInitialized || destroyed) return
        val ready=enabled() && registered && active
        status.text=when { !permitted() -> "Autorisation Bluetooth requise"; adapter==null -> "Bluetooth indisponible"; !enabled() -> "Bluetooth désactivé"; state==BluetoothProfile.STATE_CONNECTED && ready -> "Connecté : ${name(host)}"; state==BluetoothProfile.STATE_CONNECTING -> "Connexion en cours…"; state==BluetoothProfile.STATE_DISCONNECTING -> "Déconnexion en cours…"; registered -> "HID prêt · non connecté"; registering || requestingProxy -> "Initialisation HID…"; else -> "HID non enregistré" }
        connect.isEnabled=ready && selectedHost!=null && state==BluetoothProfile.STATE_DISCONNECTED
        disconnect.isEnabled=ready && (host!=null || pendingHost!=null) && state!=BluetoothProfile.STATE_DISCONNECTING
        test.isEnabled=ready && host!=null && state==BluetoothProfile.STATE_CONNECTED && !busy
        spinner.isEnabled=state==BluetoothProfile.STATE_DISCONNECTED
        pair.isEnabled=ready && state==BluetoothProfile.STATE_DISCONNECTED
    }
}
