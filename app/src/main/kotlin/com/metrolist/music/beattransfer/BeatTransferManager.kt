package com.metrolist.music.beattransfer

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Beat-transfer orchestration (Phase 4a: pairing core over LAN).
 * Owns the pairing-window server socket + NSD advertisement (pairing window only,
 * random per-window ID, no stable device ID in NSD attributes), PairInfo key rotation,
 * and the typed-code caller flow. BLE/shake/offer land in later phases.
 */
class BeatTransferManager(private val context: Context) : BeatLocal {

    val store = PairingStore(context.applicationContext)
    override val device: String get() = store.deviceId
    override val name: String get() = displayName(context)
    override val appType: String get() = Beat.APP_METROLIST

    private val _shownCode = MutableStateFlow<Pair<String, String>?>(null) // code to from-device
    val shownCode: StateFlow<Pair<String, String>?> = _shownCode

    private val _asking = MutableStateFlow<String?>(null)
    val asking: StateFlow<String?> = _asking

    private val _events = MutableStateFlow<String?>(null)
    val events: StateFlow<String?> = _events

    @Volatile private var pairingWindowOpen = false
    @Volatile private var currentCode: String? = null
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile var listenPort: Int = -1
        private set

    private val gate = LinkGate(Beat.MAX_LINKS, Beat.MAX_LINKS_PER_ADDRESS) { socket ->
        runCatching { peer.serve(BLink(socket), offers::serve) }
            .onFailure { Log.w("BeatTransfer", "serve failed", it) }
    }

    private val peer = BeatPeer(this)

    /** Set by the app (see the host class); null means this phone can't take songs yet. */
    @Volatile var host: BeatHost? = null
    val reveal = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val offers = BeatOffers { host }

    // --- BeatLocal ---
    override fun secretFor(device: String): ByteArray? = store.pairingKey(device)
    override fun savePairing(device: String, name: String, appType: String, secret: ByteArray) {
        store.savePairing(device, appType, name, secret)
    }
    override fun forget(device: String) = store.forget(device)
    override fun discoveryKeyFor(device: String): String? = store.discoveryKeyFor(device)
    override fun saveDiscoveryKey(device: String, discoveryKeyHex: String) = store.saveDiscoveryKey(device, discoveryKeyHex)
    override fun outgoingDiscoveryKey(): String = store.outgoingDiscoveryKeyHex
    override fun touchSeen(device: String) = store.touchSeen(device)

    override fun showCode(code: String?, from: String, fromName: String) {
        if (code == null) {
            if (_shownCode.value?.second == from) _shownCode.value = null
            if (currentCode != null) currentCode = null
        } else {
            currentCode = code
            _shownCode.value = code to from
        }
    }

    @Synchronized
    override fun pairingCode(from: String, fromName: String): String? {
        // Receiver-first flow: "Show a code" pre-mints with owner "" (any first caller adopts it).
        val existing = currentCode
        val shown = _shownCode.value
        if (existing != null) {
            if (shown == null) {
                _shownCode.value = existing to from
                return existing
            }
            val owner = shown.second
            if (owner.isEmpty() || owner == from) {
                _shownCode.value = existing to from
                return existing
            }
            return null
        }
        if (shown != null && shown.second != from) return null
        return Beat.newCode().also { showCode(it, from, fromName) }
    }

    /** Receiver-first: mint + display a code now (used by "Show a code"). Reuses an already-shown code. */
    @Synchronized
    fun mintShownCode(): String {
        currentCode?.let { return it }
        val code = Beat.newCode()
        currentCode = code
        _shownCode.value = code to ""
        Log.i(TAG, "code minted (receiver-first)")
        return code
    }

    override fun takesPairing(): Boolean = pairingWindowOpen
    override fun pairingEnded(code: String, matched: Boolean): Boolean = matched && currentCode == code

    // --- Pairing window / server ---
    @Synchronized
    fun openPairingWindow() {
        if (pairingWindowOpen) return
        pairingWindowOpen = true
        startServer()
        registerNsd()
        Log.i(TAG, "pairing window open port=$listenPort")
    }

    @Synchronized
    fun closePairingWindow() {
        if (!pairingWindowOpen) return
        pairingWindowOpen = false
        currentCode = null
        _shownCode.value = null
        unregisterNsd()
        if (!receiving) stopServer()
        Log.i(TAG, "pairing window closed")
    }

    private fun startServer() {
        if (serverSocket != null) return
        val socket = runCatching {
            try {
                ServerSocket(Beat.PORT)
            } catch (_: Exception) {
                ServerSocket(0)
            }
        }.getOrNull() ?: return
        serverSocket = socket
        listenPort = socket.localPort
        Thread({
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                gate.take(client)
            }
        }, "beat-accept").apply { isDaemon = true }.start()
    }

    private fun stopServer() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        listenPort = -1
    }

    // --- NSD (pairing window only; random per-window ID; no stable device ID) ---
    private var nsdManager: NsdManager? = null
    private var nsdService: NsdServiceInfo? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    private var windowId: String? = null

    private fun registerNsd() {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        nsdManager = nsd
        val wid = Beat.newRandomId()
        windowId = wid
        // Clamp name for mDNS; display name only, never the stable device ID.
        val svcName = ("Beat · " + name).take(40)
        val info = NsdServiceInfo().apply {
            serviceName = svcName
            serviceType = Beat.SERVICE_TYPE
            port = if (listenPort > 0) listenPort else Beat.PORT
            setAttribute("w", wid)
            setAttribute("n", name.take(60))
        }
        nsdService = info
        lateinit var listener: NsdManager.RegistrationListener
        listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) {
                Log.i(TAG, "nsd registered ${serviceInfo?.serviceName}")
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                Log.w(TAG, "nsd register failed $errorCode")
                // Name collision fallback: retry once with a suffixed name.
                runCatching {
                    val retry = NsdServiceInfo().apply {
                        serviceName = svcName + " " + wid.take(4)
                        serviceType = Beat.SERVICE_TYPE
                        port = info.port
                        setAttribute("w", wid)
                        setAttribute("n", name.take(60))
                    }
                    nsdService = retry
                    nsd.registerService(retry, NsdManager.PROTOCOL_DNS_SD, listener)
                }
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
        }
        nsdListener = listener
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun unregisterNsd() {
        val nsd = nsdManager ?: return
        val listener = nsdListener ?: return
        runCatching { nsd.unregisterService(listener) }
        nsdListener = null
        nsdService = null
        windowId = null
    }

    // --- Receiving (4b): listen while the receive service runs; advertise a rotating ID only ---
    @Volatile private var receiving = false
    private var rxListener: NsdManager.RegistrationListener? = null
    private var rxPeriod = -1L
    private var rxTimer: java.util.concurrent.ScheduledExecutorService? = null

    @Synchronized
    fun startReceiving() {
        if (receiving) return
        receiving = true
        startServer()
        advertiseRx()
        rxTimer = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({ advertiseRx() }, 60, 60, TimeUnit.SECONDS)
        }
        Log.i(TAG, "receiving on port=$listenPort")
    }

    @Synchronized
    fun stopReceiving() {
        if (!receiving) return
        receiving = false
        rxTimer?.shutdownNow()
        rxTimer = null
        unadvertiseRx()
        if (!pairingWindowOpen) stopServer()
        Log.i(TAG, "receiving stopped")
    }

    private fun rotatingId(keyHex: String, period: Long): String? = LinkKeys.unhex(keyHex)?.let {
        LinkKeys.hex(LinkKeys.hmac(it, "beat-rpi|$period".toByteArray())).take(16)
    }

    @Synchronized
    private fun advertiseRx() {
        if (!receiving || listenPort <= 0) return
        val period = System.currentTimeMillis() / RX_PERIOD_MS
        if (period == rxPeriod && rxListener != null) return
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val id = rotatingId(store.outgoingDiscoveryKeyHex, period) ?: return
        unadvertiseRx()
        val info = NsdServiceInfo().apply {
            serviceName = "bt-" + id.take(8)
            serviceType = RX_TYPE
            port = listenPort
            setAttribute("r", id)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) { Log.i(TAG, "rx advertised") }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) { Log.w(TAG, "rx advertise failed $errorCode") }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }.onSuccess {
            rxListener = listener
            rxPeriod = period
        }
    }

    private fun unadvertiseRx() {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        rxListener?.let { runCatching { nsd.unregisterService(it) } }
        rxListener = null
        rxPeriod = -1L
    }

    // --- Sending (4b) ---
    private val lastAddress = java.util.concurrent.ConcurrentHashMap<String, InetSocketAddress>()

    /** Finds [device] by its rotating ID. Resolves one service at a time (NsdManager refuses more on old Android). */
    private fun findPeer(device: String, timeoutMs: Long = 6_000): InetSocketAddress? {
        val key = store.discoveryKeyFor(device) ?: return null
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return null
        val period = System.currentTimeMillis() / RX_PERIOD_MS
        val wanted = (period - 1..period + 1).mapNotNull { rotatingId(key, it) }.toSet()
        val found = java.util.concurrent.LinkedBlockingQueue<NsdServiceInfo>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) { Log.w(TAG, "rx discovery failed $errorCode") }
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) { found.offer(serviceInfo) }
            override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit
        }
        runCatching { nsd.discoverServices(RX_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
        try {
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) {
                val next = found.poll(end - System.currentTimeMillis(), TimeUnit.MILLISECONDS) ?: break
                val latch = java.util.concurrent.CountDownLatch(1)
                var match: InetSocketAddress? = null
                nsd.resolveService(next, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = latch.countDown()
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val id = resolved.attributes["r"]?.let { String(it, Charsets.UTF_8) }
                        val host = resolved.host
                        if (id in wanted && host != null) match = InetSocketAddress(host, resolved.port)
                        latch.countDown()
                    }
                })
                latch.await(3, TimeUnit.SECONDS)
                match?.let { return it }
            }
            return null
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    /** Sends the playing song to the paired [device]. Blocking: call on an IO thread. */
    fun sendCurrentSong(device: String): SendResult {
        val h = host ?: return SendResult(false, "Play a song first")
        val raw = h.currentSong() ?: return SendResult(false, "Nothing is playing")
        val song = BeatRules.clean(raw) ?: return SendResult(false, BeatRules.describe(BeatRules.refusal(raw)))
        if (store.pairingKey(device) == null) return SendResult(false, "Not paired: pair again")
        val offerId = Beat.newOfferId()
        repeat(2) { attempt ->
            val at = (if (attempt == 0) lastAddress[device] else null) ?: findPeer(device)
            if (at != null) {
                val result = runCatching {
                    var answer: SendResult? = null
                    val socket = Socket()
                    socket.use {
                        it.tcpNoDelay = true
                        it.connect(at, 5_000)
                        BLink(it).use { link ->
                            peer.requestPair(
                                link,
                                expectDevice = device,
                                onSealed = { sealed, _ -> answer = offers.send(sealed, offerId, song, h.isOnline()) },
                            ) { null }
                        }
                    }
                    answer
                }.onFailure { Log.w(TAG, "send attempt $attempt failed: $it") }.getOrNull()
                if (result != null) {
                    lastAddress[device] = at
                    Log.i(TAG, "send result ok=${result.ok} ${result.text}")
                    return result
                }
                lastAddress.remove(device)
            }
        }
        return SendResult(false, "No answer. Open the app on the other phone.")
    }

    // --- Caller: typed-code pairing by discovery ---
    data class Found(val name: String, val host: String, val port: Int, val windowId: String?)

    /** Resolve `_beattransfer._tcp` within [timeoutMs]; returns candidates (name/host/port). */
    fun discover(timeoutMs: Long = 6_000): List<Found> {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return emptyList()
        val results = mutableListOf<Found>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                runCatching { nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val host = resolved.host?.hostAddress ?: return
                        val disp = resolved.attributes["n"]?.let { String(it, Charsets.UTF_8) } ?: resolved.serviceName
                        val wid = resolved.attributes["w"]?.let { String(it, Charsets.UTF_8) }
                        synchronized(results) {
                            if (results.none { it.host == host && it.port == resolved.port }) {
                                results.add(Found(disp, host, resolved.port, wid))
                            }
                        }
                    }
                }) }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit
        }
        runCatching { nsd.discoverServices(Beat.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
        try { Thread.sleep(timeoutMs) } catch (_: InterruptedException) {}
        runCatching { nsd.stopServiceDiscovery(listener) }
        return synchronized(results) { results.toList() }
    }

    /** Caller side: dial [host]:[port], pair with [code] (or reuse stored key). Blocking. */
    fun pairWith(host: String, port: Int, code: String?, expectDevice: String? = null): BeatResult {
        Log.i(TAG, "pairWith dial $host:$port expect=$expectDevice")
        fun attempt(repair: Boolean): BeatResult {
            val socket = Socket()
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), 5_000)
            return BLink(socket).use { link ->
                peer.requestPair(link, expectDevice = expectDevice, repair = repair) { _ ->
                    code
                }
            }
        }
        val first = attempt(repair = false)
        // Known on their side but removed locally (no local key): retry once asking to pair.
        if (first == BeatResult.Unpaired) {
            Log.i(TAG, "pairWith unpaired on peer, retrying repair")
            return attempt(repair = true)
        }
        return first
    }

    fun removeDevice(device: String) {
        store.forget(device)
        _events.value = "Removed"
    }

    companion object {
        private const val TAG = "BeatTransfer"
        private const val RX_TYPE = "_beatrx._tcp"
        private const val RX_PERIOD_MS = 900_000L

        fun displayName(context: Context): String {
            val model = Build.MODEL ?: "phone"
            val label = runCatching {
                context.packageManager.getApplicationLabel(context.applicationInfo).toString()
            }.getOrNull()
            return if (label.isNullOrBlank() || label == "Prism") model else "$model ($label)"
        }
    }
}

/** Bounded connection gate (mirrors Prism LinkGate): excess sockets closed at once. */
class LinkGate(
    private val max: Int,
    private val perAddress: Int,
    private val serve: (Socket) -> Unit,
) {
    private val threads = ThreadPoolExecutor(
        0, max, 30, TimeUnit.SECONDS, java.util.concurrent.SynchronousQueue(),
    ) { r -> Thread(r, "beat-link").apply { isDaemon = true } }
    private val from = HashMap<String, Int>()

    fun take(s: Socket): Boolean {
        val who = s.inetAddress?.hostAddress ?: "?"
        val ok = synchronized(from) {
            val n = from[who] ?: 0
            (n < perAddress).also { if (it) from[who] = n + 1 }
        }
        if (!ok) { runCatching { s.close() }; return false }
        val done = { synchronized(from) { val n = (from[who] ?: 1) - 1; if (n <= 0) from.remove(who) else from[who] = n } }
        return try {
            threads.execute { try { serve(s) } finally { runCatching { s.close() }; done() } }
            true
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            runCatching { s.close() }; done(); false
        }
    }
}
