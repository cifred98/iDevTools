package dev.idev

import android.app.*
import android.content.*
import android.hardware.usb.*
import android.net.nsd.*
import android.os.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.*

data class State(
    val status: String = "Connect an unlocked iPhone with a data cable.",
    val uid: String? = null,
    val transport: String = "",
    val name: String = "",
    val busy: Boolean = false,
    val installing: Boolean = false,
    val installStatus: String = "",
    val saved: Map<String, String> = emptyMap(),
    val customIps: Map<String, String> = emptyMap(),
    val nearby: Map<String, String> = emptyMap(),
    val switchTo: String? = null,
    val setup: String? = null,
    val task: String = "",
    val result: String = "",
    val recentLogs: List<String> = emptyList(),
    val image: ByteArray? = null,
    val file: File? = null,
    val fileOwner: String? = null,
    val workspace: File? = null,
    val meter: BackupMeter? = null,
    val backupStatus: String = "",
    val reports: Map<String, Any> = emptyMap(),
    val elapsed: Int = 0,
    val routePosition: String? = null,
    val fixedPosition: String? = null,
    val paused: Boolean = false,
    val resumeOnConnect: Boolean = false,
    val reconnecting: Boolean = false,
    val canRetryPaired: Boolean = false,
    val info: String = "",
    val idle: Int = 10,
    val connectionDiagnostic: ConnectionDiagnostic? = null,
    val developerDiagnostic: ConnectionDiagnostic? = null,
    val connectionNetwork: String? = null,
    val routeReturning: Boolean = false,
    val routeLegTotal: Int? = null,
)

fun display(v: Any): String =
    when (v) {
            is JSONObject -> v.keys().asSequence().joinToString("\n\n") { "$it  ·  ${v.opt(it)}" }
            is JSONArray -> (0 until v.length()).joinToString("\n\n") { v.optString(it) }
            else -> v.toString()
        }
        .ifBlank { "No entries returned" }
        .take(180000)

fun batterySummary(v: Any): String {
    val root = v as? JSONObject ?: return display(v)
    val d = root.optJSONObject("IORegistry") ?: root
    val details = d.optJSONObject("BatteryData")
    fun read(key: String) = d.opt(key) ?: details?.opt(key)
    val current = read("NominalChargeCapacity")?.toString()?.toDoubleOrNull()
    val design = read("DesignCapacity")?.toString()?.toDoubleOrNull()
    return buildString {
        read("CurrentCapacity")?.let { appendLine("Charge   $it%") }
        read("IsCharging")?.let { appendLine("Charging   $it") }
        read("CycleCount")?.let { appendLine("Cycles   $it") }
        if (current != null && design != null && design > 0)
            appendLine("Estimated capacity   %.1f%% of design".format(current * 100 / design))
        read("Temperature")?.toString()?.toDoubleOrNull()?.let {
            appendLine("Temperature   %.1f °C".format(it / 100))
        }
        appendLine("\nRegistry details\n")
        append(display(v))
    }
}

class Tools : Application(), dev.idev.studio.StudioHost {
    override val studio by lazy { dev.idev.studio.Studio(this) }
    val draft = RouteDraft()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val state = MutableStateFlow(State())
    override val studioDevice = state.map { it.uid }.distinctUntilChanged()
    val prefs by lazy { getSharedPreferences("settings", 0) }
    private val usb by lazy { getSystemService(UsbManager::class.java)!! }
    private val vault by lazy { Vault(this) }
    private var link: Link? = null
    private var candidate: Link? = null
    private var connecting = false
    private var connectionEpoch = 0L
    private var pendingUsb = false
    private var operation = 0L
    private var ticket = 0L
    val savedBackups by lazy { File(noBackupFilesDir, "device-library") }
    private val backupRoot by lazy { File(noBackupFilesDir, "browse-session") }
    private var task: Job? = null
    private var route: Route? = null
    private var simulatedPin: Pair<String, String>? = null
    private var wifiService = false

    private fun monitorWifi(enabled: Boolean) {
        if (enabled == wifiService) return
        wifiService = enabled
        if (enabled) startForegroundService(Intent(this, Work::class.java))
        else if (state.value.task.isEmpty()) stopService(Intent(this, Work::class.java))
    }

    private fun finishWork() {
        if (wifiService) startService(Intent(this, Work::class.java))
        else stopService(Intent(this, Work::class.java))
    }
    private var background: Job? = null
    private var lastUid: String? = null
    private var idle = false
    private var retryTarget: TrustedEndpoint? = null
    private var retryJob: Job? = null
    private val grant by lazy { "$packageName.USB" }
    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val device =
                    i.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java) ?: return
                if (device.vendorId != 1452) return
                when (i.action) {
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        link?.takeIf { it.usbId == device.deviceId }?.let {
                            connectionLost(it, retry = true)
                        }
                        if (candidate?.usbId == device.deviceId) cancelSwitch()
                    }
                    grant ->
                        if (usb.hasPermission(device)) connectUsb(device)
                        else message("USB permission declined. Tap Connect to retry.")
                }
            }
        }

    override fun onCreate() {
        super.onCreate()
        // Moving between the dashboard and Studio keeps the same device session active.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var visible = 0
            override fun onActivityStarted(activity: Activity) {
                if (visible++ == 0) foreground()
            }
            override fun onActivityStopped(activity: Activity) {
                if (--visible == 0) background()
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        val oldSession = File(noBackupFilesDir, "browse-session")
        if (oldSession.exists()) {
            val stale = File(noBackupFilesDir, "expired-" + java.util.UUID.randomUUID())
            oldSession.renameTo(stale)
        }
        val interrupted = savedBackups.listFiles()?.filter { it.cachedDevice() == null }
        scope.launch(Dispatchers.IO) {
            interrupted?.forEach { it.deleteRecursively() }
            noBackupFilesDir
                .listFiles()
                ?.filter { it.name.startsWith("expired-") }
                ?.forEach { it.deleteRecursively() }
        }
        File(cacheDir, "documents").deleteRecursively()

        runCatching {
            android.net.http.HttpResponseCache.install(
                java.io.File(cacheDir, "map"),
                32L * 1024 * 1024,
            )
        }
        lastUid = prefs.getString("last", null)
        val saved = vault.devices()
        state.value = State(
            saved = saved,
            customIps = saved.keys.mapNotNull { uid ->
                prefs.getString("ip.$uid", null)?.let { uid to it }
            }.toMap(),
            idle = prefs.getInt("idle", 10),
        )
        registerReceiver(
            receiver,
            IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            },
            RECEIVER_EXPORTED,
        )
        registerReceiver(receiver, IntentFilter(grant), RECEIVER_NOT_EXPORTED)
        startDiscovery()
        scope.launch {
            while (isActive) {
                delay(12000)
                val attached = link?.takeIf { it.mux == null } ?: continue
                try {
                    attached.call("info")
                    if (attached === link) recordConnectionDiagnostic(attached, attached.lastConnectionDiagnostic)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    if (attached === link) {
                        recordConnectionDiagnostic(attached, (failure as? LinkCallFailure)?.diagnostic, failed = true)
                        connectionLost(attached, (failure as? LinkCallFailure)?.retryableTransport == true)
                    }
                }
            }
        }
    }

    // Describe the app's default network without changing Android/VPN routing.
    // LinkProperties is informational; only a connected socket proves its own local endpoint.
    private fun defaultNetworkFor(address: String): String? {
        if (address.isEmpty()) return null
        return runCatching {
            val manager = getSystemService(android.net.ConnectivityManager::class.java)!!
            val network = manager.activeNetwork ?: return@runCatching "No available default network"
            val caps = manager.getNetworkCapabilities(network)
            val props = manager.getLinkProperties(network)
            val transport = when {
                caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true -> "VPN"
                caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
                caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
                caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Cellular"
                else -> "Unknown"
            }
            val match = if (validDeviceIp(address)) {
                val destination = java.net.InetAddress.getByAddress(address.split('.').map { it.toInt().toByte() }.toByteArray())
                props?.routes?.filter { it.matches(destination) }?.maxByOrNull { it.destination.prefixLength }
            } else null
            buildString {
                append(transport)
                props?.interfaceName?.let { append(" · "); append(it) }
                append(" · ")
                append(if (match != null) "Advertised route ${match.destination}" else "No matching advertised route")
            }
        }.getOrElse { "Default network unavailable" }
    }

    private fun recordConnectionDiagnostic(n: Link?, diagnostic: ConnectionDiagnostic?, failed: Boolean = false) {
        val report = diagnostic ?: if (failed) ConnectionDiagnostic("local-preflight", "not-verified") else null
        val network = n?.address?.let(::defaultNetworkFor)
        state.update { it.copy(connectionDiagnostic = report, connectionNetwork = network) }
    }

    fun message(text: String) {
        state.update { it.copy(status = text) }
        android.util.Log.i("iDevTools", "Status changed: " + text.substringBefore(" • ").take(55))
    }

    fun scan() {
        idle = false
        val d = usb.deviceList.values.firstOrNull { it.vendorId == 1452 }
        if (d == null) {
            message("No Apple USB device found. Check the cable and unlock the iPhone.")
            return
        }
        if (usb.hasPermission(d)) connectUsb(d)
        else {
            message("Allow USB access on this phone.")
            usb.requestPermission(
                d,
                PendingIntent.getBroadcast(
                    this,
                    1,
                    Intent(grant).setPackage(packageName),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
    }

    private fun connectUsb(d: UsbDevice) {
        cancelPairedRetry(clearTarget = false)
        if (connecting) {
            pendingUsb = true
            return
        }
        if (link?.usbId == d.deviceId) {
            checkSetup()
            return
        }
        connect { usbLink(d) }
    }

    private fun usbLink(device: UsbDevice): Link {
        val mux = Mux(usb, device)
        try {
            mux.start(device)
            val serial = runCatching { device.serialNumber }.getOrNull()?.takeIf(String::isNotBlank)
            return Link(mux, usbId = device.deviceId, usbSerial = serial)
        } catch (e: Exception) {
            mux.close()
            throw e
        }
    }

    fun setDeviceIp(uid: String, ip: String?) {
        if (uid !in state.value.saved || (ip != null && !validDeviceIp(ip))) return
        if (retryTarget is TrustedEndpoint.Wifi && retryTarget?.uid == uid)
            cancelPairedRetry(clearTarget = true)
        prefs.edit().putString("ip.$uid", ip).apply()
        state.update {
            it.copy(customIps = if (ip == null) it.customIps - uid else it.customIps + (uid to ip))
        }
        if (ip != null && !(link?.uid == uid && link?.mux != null)) wifi(ip, uid)
    }

    fun isConnectedTo(uid: String, address: String) =
        link?.let { it.uid == uid && it.address == address } == true

    fun wifi(address: String, uid: String? = lastUid) {
        idle = false
        if (uid != null && isConnectedTo(uid, address)) return
        cancelPairedRetry(clearTarget = false)
        if (connecting) {
            message("Connection in progress. Retry when it finishes.")
            return
        }
        if (link == null && uid != null && uid == lastUid && uid in state.value.saved) {
            retryTarget = TrustedEndpoint.Wifi(uid, address)
            retryPaired()
            return
        }
        connect { Link(address = address).also { it.uid = uid.orEmpty() } }
    }

    private fun connect(make: () -> Link) {
        if (connecting || candidate != null) return
        connecting = true
        val epoch = connectionEpoch
        scope.launch {
            var next: Link? = null
            try {
                state.update { it.copy(connectionDiagnostic = null, developerDiagnostic = null, connectionNetwork = null) }
                message("Identifying iPhone…")
                val n = withContext(Dispatchers.IO) { make() }
                next = n
                if (epoch != connectionEpoch) return@launch
                if (n.mux != null) n.identify()
                else n.uid = n.uid.ifEmpty { lastUid ?: error("Pair this iPhone via USB first") }
                if (epoch != connectionEpoch) return@launch

                when (choose(lastUid, n.uid, n.mux != null, explicit = true)) {
                    Choice.IGNORE -> message("Select a paired iPhone from nearby devices.")
                    Choice.ASK -> {
                        candidate = n
                        state.update {
                            it.copy(switchTo = it.saved[n.uid] ?: ("iPhone • " + n.uid.takeLast(4)))
                        }
                    }
                    Choice.CONNECT -> activate(n, epoch)
                }
            } catch (e: Exception) {
                if (epoch == connectionEpoch) {
                    val d = (e as? LinkCallFailure)?.diagnostic
                    recordConnectionDiagnostic(next, d, failed = true)
                    message("Connection failed • ${d?.brief ?: "Local connection setup not verified"}")
                }
            } finally {
                if (next !== link && next !== candidate) next?.close()
                finishConnectionAttempt()
            }
        }
    }

    fun cancelSwitch() {
        candidate?.close()
        candidate = null
        state.update { it.copy(switchTo = null, status = "Kept current device") }
        if (wifiService && link == null) retryPaired()
    }

    fun switch() {
        cancelPairedRetry(clearTarget = true)
        val n = candidate ?: return
        candidate = null
        state.update { it.copy(switchTo = null) }
        stop()
        connecting = true
        val epoch = connectionEpoch
        scope.launch {
            try {
                activate(n, epoch)
            } catch (e: Exception) {
                if (epoch == connectionEpoch) {
                    val d = (e as? LinkCallFailure)?.diagnostic
                    recordConnectionDiagnostic(n, d, failed = true)
                    message("Switch failed • ${d?.brief ?: "Local connection setup not verified"}")
                }
            } finally {
                if (n !== link) n.close()
                finishConnectionAttempt()
            }
        }
    }

    private fun finishConnectionAttempt() {
        connecting = false
        if (pendingUsb) {
            pendingUsb = false
            scan()
        }
        // A drop during USB setup or a failed switch must not strand the monitor.
        if (wifiService && link == null && retryTarget is TrustedEndpoint.Wifi) retryPaired()
    }

    private suspend fun activate(n: Link, epoch: Long) {
        message(
            if (n.mux == null) "Checking saved pairing…"
            else "Unlock the iPhone and tap Trust if asked."
        )
        val info = n.authenticate(vault)
        if (epoch != connectionEpoch) {
            runCatching { n.call("reset") }
            return
        }
        installConnection(n, info, reconnected = false)
        if (n.mux != null)
            runCatching { n.call("wireless") }
                .onFailure { message("USB connected • Wireless setup needs attention") }
        if (link === n) checkSetup()
    }

    private fun installConnection(n: Link, info: JSONObject, reconnected: Boolean) {
        retryTarget = null
        android.util.Log.i("iDevTools", "Authenticated")
        touches.clear()
        val name = info.optString("DeviceName", "iPhone")
        val reconnectStatus = "Reconnected to $name"
        vault.name(n.uid, name)
        if (lastUid != null && lastUid != n.uid) {
            clearResult()
            simulatedPin = null
            closeWorkspace()
        }
        val old = link
        link = n
        old?.close()
        if (old != null) scope.launch { runCatching { old.call("reset") } }
        lastUid = n.uid
        prefs.edit().putString("last", n.uid).apply()
        state.update {
            val retained = it.retainOpenFile(n.uid)
            retained.onAuthenticated().copy(
                saved = vault.devices(),
                uid = n.uid,
                fixedPosition = null,
                name = name,
                transport = when {
                    n.mux != null -> "USB"
                    n.address == it.customIps[n.uid] -> "Direct IP"
                    else -> "Wi-Fi"
                },
                status = if (reconnected) reconnectStatus else "Connected",
                reconnecting = false,
                canRetryPaired = false,
                info = display(info),
                reports = retained.reports + ("info" to info),
                recentLogs = emptyList(),
                result = "",
                image = null,
                busy = false,
            )
        }
        recordConnectionDiagnostic(n, n.lastConnectionDiagnostic)
        state.update { it.copy(developerDiagnostic = null) }
        monitorWifi(n.mux == null)
        if (prefs.getBoolean("clear." + n.uid, false)) {
            clearLocation(n)
        } else simulatedPin?.takeIf { it.first == n.uid && route == null }?.let { pin ->
            scope.launch {
                while (link === n && simulatedPin === pin && route == null) {
                    try {
                        n.call("gps", pin.second)
                        if (link === n && simulatedPin === pin && route == null)
                            state.update { it.copy(fixedPosition = pin.second) }
                        break
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        if (link !== n || simulatedPin !== pin) break
                        if ((e as? LinkCallFailure)?.retryableTransport == true) {
                            connectionLost(n, true)
                            break
                        }
                        message("Waiting to restore simulated location • ${e.message}")
                        delay(3000)
                    }
                }
            }
        }
    }

    fun checkSetup() {
        val l = link ?: return
        scope.launch {
            var serviceFailure: ConnectionDiagnostic? = null
            val result =
                runCatching {
                        val mode = runCatching { l.call("mode") as JSONObject }.getOrNull()
                        if (mode?.optBoolean("Developer Mode") == false) {
                            if (l.mux != null) l.call("reveal")
                            "Enable Developer Mode in Settings → Privacy & Security on the iPhone. Restart and confirm, then reconnect."
                        } else {
                            val services = l.call("services") as JSONArray
                            val names = services.toString()
                            when {
                                !names.contains("dtservicehub") ->
                                    "Developer services aren't ready. Check Developer Mode and the developer image."
                                !names.contains("com.apple.coredevice.displayservice") ->
                                    "Screen control needs a compatible developer image. Open Developer Mode and choose Prepare developer image. Other tools may already work."
                                else -> null
                            }
                        }
                    }
                    .getOrElse {
                        serviceFailure = (it as? LinkCallFailure)?.diagnostic
                        "Developer services unavailable. Unlock the iPhone and retry. ${serviceFailure?.brief.orEmpty()}"
                    }
            if (l === link)
                state.update {
                    it.copy(
                        setup = result,
                        developerDiagnostic = serviceFailure ?: l.lastDeveloperDiagnostic,
                        status = if (it.busy || it.status.startsWith("Restoration unconfirmed")) it.status
                            else if (result == null) "Developer services ready" else "Partial setup",
                    )
                }
        }
    }

    fun disconnect() {
        connectionEpoch++
        pendingUsb = false
        cancelPairedRetry(clearTarget = true)
        if (candidate != null) cancelSwitch()
        simulatedPin = null
        state.update { it.copy(resumeOnConnect = false) }
        releaseConnection("Disconnected. Connect when you're ready.")
        state.update { it.copy(connectionDiagnostic = null, developerDiagnostic = null, connectionNetwork = null) }
    }

    private fun connectionLost(attached: Link, retry: Boolean) {
        if (attached !== link) return
        cancelPairedRetry(clearTarget = true)
        retryTarget = if (attached.address.isNotEmpty())
            TrustedEndpoint.Wifi(attached.uid, attached.address)
        else attached.usbSerial?.let { TrustedEndpoint.Usb(attached.uid, it) }
        state.update { it.awaitRouteReconnect() }
        releaseConnection(
            when {
                retryTarget is TrustedEndpoint.Wifi && retry -> "Waiting for your paired iPhone…"
                retryTarget is TrustedEndpoint.Wifi -> "Wi-Fi reconnect paused. Review the connection diagnostics."
                !retry -> "Connection ended. Unlock your iPhone and reconnect."
                else -> "Connection lost. Reconnect your iPhone."
            }
        )
        if (retry) retryPaired()
        else if (retryTarget is TrustedEndpoint.Wifi) monitorWifi(false)
    }

    fun cancelPairedRetry() {
        if (retryJob == null) return
        cancelPairedRetry(clearTarget = false)
        message("Automatic reconnect stopped. You can try again when ready.")
    }

    private fun cancelPairedRetry(clearTarget: Boolean) {
        val old = retryJob
        retryJob = null
        if (clearTarget) retryTarget = null
        old?.cancel()
        if (link == null && (clearTarget || old != null)) monitorWifi(false)
        state.update { it.copy(reconnecting = false, canRetryPaired = link == null && retryTarget != null) }
    }

    fun retryPaired() {
        val target = retryTarget ?: return
        if (link != null || connecting || candidate != null || idle || retryJob != null ||
            lastUid != target.uid || target.uid !in state.value.saved) return
        if (target is TrustedEndpoint.Wifi) monitorWifi(true)
        state.update { it.copy(reconnecting = true, status = "Reconnecting to your paired iPhone…") }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (target is TrustedEndpoint.Wifi) {
                    retryWifi(wait = { delay(it) }) {
                        ensureActive()
                        if (retryTarget != target || link != null || lastUid != target.uid)
                            return@retryWifi true
                        val probe = Link(address = target.address).also { it.uid = target.uid }
                        try {
                            // authenticate() requires an existing record on Wi-Fi. Native info
                            // verifies the paired session and UniqueDeviceID before returning.
                            val info = probe.authenticate(vault)
                            ensureActive()
                            if (retryTarget != target || link != null || lastUid != target.uid)
                                return@retryWifi true
                            installConnection(probe, info, reconnected = true)
                            checkSetup()
                            true
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (e: Exception) {
                            if (retryTarget != target || link != null || lastUid != target.uid) return@retryWifi true
                            val failure = e as? LinkCallFailure
                            recordConnectionDiagnostic(probe, failure?.diagnostic, failed = true)
                            if (failure?.retryableTransport == true) {
                                message("Waiting for your paired iPhone • ${failure.diagnostic?.brief ?: "Transport unavailable"}")
                                false
                            } else {
                                // Never keep retrying a trust denial, identity error, or unsupported request.
                                message("Reconnect paused • ${failure?.diagnostic?.brief ?: "Verify saved pairing"}")
                                monitorWifi(false)
                                true
                            }
                        } finally {
                            if (probe !== link) {
                                probe.close()
                                withContext(NonCancellable) { runCatching { probe.call("reset") } }
                            }
                        }
                    }
                    return@launch
                }
                check(target is TrustedEndpoint.Usb)
                val result = withTimeoutOrNull(75_000) {
                    retryTrusted(wait = { delay(it) }) { index, total ->
                        ensureActive()
                        if (retryTarget != target || link != null || lastUid != target.uid)
                            return@retryTrusted RetryResult.NeedsAttention
                        message("Reconnecting to your paired iPhone ($index of $total)…")
                        reconnectAttempt(target)
                    }
                }
                when (result) {
                    is RetryResult.Connected -> Unit
                    RetryResult.NeedsAttention -> message("Couldn't verify the saved pairing. Unlock your iPhone and reconnect.")
                    else -> message("iPhone still unavailable. Check the cable or Wi-Fi and try again.")
                }
            } finally {
                if (retryJob === coroutineContext[Job]) {
                    retryJob = null
                    state.update { it.copy(reconnecting = false, canRetryPaired = link == null && retryTarget != null) }
                }
            }
        }
        retryJob = job
        job.start()
    }

    private suspend fun reconnectAttempt(target: TrustedEndpoint.Usb): RetryResult<Unit> {
        var next: Link? = null
        try {
            val device = usb.deviceList.values.singleOrNull { d ->
                d.vendorId == 1452 && usb.hasPermission(d) &&
                    runCatching { d.serialNumber }.getOrNull() == target.serial
            } ?: return RetryResult.Transient
            // Retain ownership if cancellation arrives while its short negotiation is in flight.
            val probe = withContext(NonCancellable + Dispatchers.IO) {
                usbLink(device).also { next = it }
            }
            next = probe
            currentCoroutineContext().ensureActive()
            val info = probe.authenticateExisting(vault, target.uid)
            currentCoroutineContext().ensureActive()
            if (retryTarget != target || lastUid != target.uid || link != null)
                return RetryResult.NeedsAttention
            // Publish only the already verified connection; no pairing, setup or replay.
            installConnection(probe, info, reconnected = true)
            return RetryResult.Connected(Unit)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            return if ((failure as? LinkCallFailure)?.retryableTransport == true)
                RetryResult.Transient else RetryResult.NeedsAttention
        } finally {
            if (next !== link) next?.close()
        }
    }

    private fun releaseConnection(status: String) {
        if (retryTarget !is TrustedEndpoint.Wifi) monitorWifi(false)
        if (state.value.task == "screen") stop()
        touches.clear()
        val old = link
        link = null
        if (joystickLink === old && old != null) {
            joystickLink = null
            joystickTarget = null
            simulatedPin?.takeIf { it.first == old.uid }?.let { draft.pin.value = Geo.parse(it.second) }
        }
        old?.close()
        if (old != null) scope.launch { runCatching { old.call("reset") } }
        state.update {
            it.retainOpenFile(null).pauseRouteOnDisconnect().copy(
                uid = null,
                fixedPosition = null,
                transport = "",
                busy = false,
                status = status,
                reconnecting = false,
                canRetryPaired = retryTarget != null,
                recentLogs = emptyList(),
                info = "",
                image = null,
                result = "",
                setup = null,
            )
        }
    }

    fun forget(uid: String) {
        if (uid == lastUid) {
            closeWorkspace()
            clearResult()
            stop()
            disconnect()
            lastUid = null
            prefs.edit().remove("last").apply()
        }
        prefs.edit().remove("clear." + uid).apply()
        setDeviceIp(uid, null)
        vault.forget(uid)
        state.update {
            it.copy(saved = vault.devices(), name = if (lastUid == null) "" else it.name)
        }
    }

    private var discovering = false

    fun startDiscovery() {
        if (
            discovering ||
                (Build.VERSION.SDK_INT >= 37 &&
                    checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED)
        )
            return
        discovering = true
        val nsd = getSystemService(NsdManager::class.java)!!
        runCatching {
            nsd.discoverServices(
                "_apple-mobdev2._tcp.",
                NsdManager.PROTOCOL_DNS_SD,
                object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(s: String) {}

                    override fun onDiscoveryStopped(s: String) { discovering = false }

                    override fun onStartDiscoveryFailed(s: String, e: Int) {
                        discovering = false
                        message("Local discovery unavailable. Use an allowed saved IP or USB.")
                    }

                    override fun onStopDiscoveryFailed(s: String, e: Int) {}

                    override fun onServiceLost(s: NsdServiceInfo) {
                        state.update { it.copy(nearby = it.nearby - s.serviceName) }
                    }

                    override fun onServiceFound(s: NsdServiceInfo) {
                        nsd.resolveService(
                            s,
                            object : NsdManager.ResolveListener {
                                override fun onResolveFailed(i: NsdServiceInfo, e: Int) {}

                                override fun onServiceResolved(i: NsdServiceInfo) {
                                    val ip =
                                        i.hostAddresses
                                            .firstOrNull { it is java.net.Inet4Address }
                                            ?.hostAddress ?: return
                                    state.update {
                                        it.copy(nearby = it.nearby + (i.serviceName to ip))
                                    }
                                }
                            },
                        )
                    }
                },
            )
        }

    }

    fun clearResult() {
        ticket++
        state.value.file?.delete()
        state.update { it.copy(result = "", file = null, fileOwner = null, image = null) }
    }

    // Panel reads belong to the visible screen. Keep cached results visible during refresh.
    suspend fun refreshPanel(page: Int) {
        val l = link ?: return
        val commands =
            when (page) {
                -1 -> listOf("battery")
                0 -> listOf("info")
                1 -> listOf("battery")
                2 -> listOf("mode", "ddi", "images", "services")
                3 -> listOf("crashes", "diagnostics")
                4 -> listOf("apps")
                5 -> listOf("monitor", "processes")
                8 -> listOf("browse")
                else -> return
            }
        var first = true
        var samples = 0
        while (l === link && currentCoroutineContext().isActive) {
            for (cmd in commands) {
                if (!first && cmd == "processes" && ++samples % 5 != 0) continue
                if (l !== link || state.value.task.isNotEmpty()) return
                state.first { !it.busy }
                if (l !== link || state.value.task.isNotEmpty()) return
                val version = operation
                val old = state.value.reports[cmd]
                if (cmd == "browse" && old != null) continue
                try {
                    val value = l.call(cmd, if (cmd == "browse") "/" else "")
                    if (l === link && version == operation && state.value.task.isEmpty()) {
                        state.update {
                            it.copy(
                                reports = it.reports + (cmd to value),
                                info = if (cmd == "info") display(value) else it.info,
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (page >= 0 && l === link && version == operation && old == null)
                        message("Unable to read $cmd • ${e.message}")
                    if (cmd == "monitor") return
                }
            }
            first = false
            delay(
                when (page) {
                    5 -> 1500L
                    1,
                    -1 -> 30000L
                    else -> return
                }
            )
        }
    }

    fun installIpa(uri: android.net.Uri, expected: String) {
        val active = link
        if (active == null || active.uid != expected || state.value.busy || state.value.installing ||
            state.value.task.isNotEmpty() || uri.scheme != "content") {
            state.update { it.copy(installStatus = "Device or file unavailable. Choose the IPA again.") }
            return
        }
        val destination = state.value.name
        state.update { it.copy(installing = true, busy = true, installStatus = "Checking IPA…") }
        scope.launch {
            val file = File(cacheDir, "install-${java.util.UUID.randomUUID()}.ipa")
            try {
                withContext(Dispatchers.IO) {
                    val stream = contentResolver.openInputStream(uri) ?: error("Cannot open IPA")
                    stream.use { input -> file.outputStream().use { input.copyTo(it, 262144) } }
                    java.util.zip.ZipFile(file).use { zip ->
                        val apps = zip.entries().asSequence().filter {
                            it.name.matches(Regex("Payload/[^/]+[.]app/Info[.]plist"))
                        }.toList()
                        val base = apps.singleOrNull()?.name?.removeSuffix("Info.plist")
                            ?: error("Choose an IPA with one application")
                        require(zip.getEntry(base + "_CodeSignature/CodeResources") != null &&
                            zip.getEntry(base + "embedded.mobileprovision") != null) {
                            "Choose an IPA signed with a development or distribution profile"
                        }
                    }
                }
                check(link === active) { "Connection changed before installation" }
                state.update { it.copy(installStatus = "Installing on $destination…") }
                active.call("installIpa", data = file.path)
                state.update { it.copy(installStatus = "Installed on $destination") }
            } catch (e: Exception) {
                state.update { it.copy(installStatus = "Install failed · ${e.message}") }
            } finally {
                file.delete()
                state.update { it.copy(installing = false, busy = if (link === active) false else it.busy) }
            }
        }
    }

    /** A single AFC session probes at most one screen of items after scrolling settles. */
    suspend fun visibleKinds(dir: String, names: List<String>): Map<String, Boolean> {
        val active = link ?: return emptyMap()
        val snapshot = state.value.reports["browse"] as? JSONObject ?: return emptyMap()
        if (snapshot.optString("path") != dir || state.value.busy) return emptyMap()
        val kinds = active.call("entryKinds", dir, JSONArray(names.take(24)).toString()) as JSONObject
        if (active !== link || snapshot !== state.value.reports["browse"]) return emptyMap()
        return kinds.keys().asSequence().associateWith { kinds.getBoolean(it) }
    }

    /** Only operate on the displayed AFC directory. Takes ownership of a scratch upload. */
    fun browserAction(action: String, dir: String, source: String, name: String, data: File? = null) {
        val active = link
        val snapshot = state.value
        val listing = snapshot.reports["browse"] as? JSONObject
        val upload = action == "push"
        val staged = data?.takeIf { it.parentFile == scratchDir() && it.name.startsWith("edit-") }
        val target = try {
            require(active != null && snapshot.uid == active.uid && !snapshot.busy) {
                "Reconnect your iPhone or wait for the current operation."
            }
            require(listing?.optString("path") == dir && listing.has("entries")) {
                "Folder changed. Select the item again."
            }
            require(if (upload) staged != null && staged.isFile else data == null)
            val path = checkedFileAction(action, dir, source, name)
            val names = listing.browserNames()
            if (action == "delete") require(source.substringAfterLast('/') in names) {
                "Item moved. Refresh the folder."
            } else browserNameError(name, names)?.let { throw IllegalArgumentException(it) }
            path
        } catch (e: IllegalArgumentException) {
            staged?.delete()
            return message("Unable to update folder • " + (e.message ?: "Invalid file operation."))
        }
        val current = ++operation
        val screenTicket = ticket
        val foreground = upload && task == null && snapshot.task.isEmpty()
        state.update { it.copy(busy = true, status = "Updating folder…", task = if (foreground) "push" else it.task) }
        scope.launch {
            var completed = false
            try {
                if (foreground) startForegroundService(Intent(this@Tools, Work::class.java))
                val args = JSONObject().put("action", action).put("source", source).put("file", staged?.path)
                val result = active.call("fileAction", target, args.toString())
                completed = true
                if (active !== link || current != operation) return@launch
                val latest = active.call("browse", dir)
                if (active === link && current == operation) {
                    if (ticket == screenTicket) {
                        publish("browse", latest)
                        message(result.toString())
                    } else if (state.value.reports["browse"] === listing) {
                        state.update { it.copy(reports = it.reports + ("browse" to latest)) }
                    }
                }
            } catch (e: Exception) {
                if (active === link && current == operation) {
                    message(if (completed) "Change saved. Refresh the folder to see it."
                            else "Unable to update folder • ${e.message}. Refresh before retrying.")
                }
            } finally {
                staged?.delete()
                if (active === link && current == operation) state.update { it.copy(busy = false) }
                if (foreground && current == operation && state.value.task == "push") {
                    state.update { it.copy(task = "") }
                    finishWork()
                }
            }
        }
    }

    private fun rememberPin(uid: String, point: String) {
        simulatedPin = uid to point
        state.update { it.copy(fixedPosition = point) }
        if (prefs.contains("clear.$uid")) prefs.edit().remove("clear.$uid").apply()
    }

    private var joystickTarget: Geo? = null
    private var joystickLink: Link? = null

    // Integrate continuously on the UI clock. Keep at most one in-flight update
    // and one latest position, including the final position after release.
    fun steer(direction: androidx.compose.ui.geometry.Offset, seconds: Double): Boolean {
        val active = link ?: return false
        if (state.value.task.isNotEmpty() || (state.value.busy && joystickLink !== active)) return false
        val point = draft.pin.value.advance(direction, draft.speed.intValue, seconds)
        draft.pin.value = point
        joystickTarget = point
        if (joystickLink === active) return true
        joystickLink = active
        state.update { it.copy(busy = true, status = "Requesting location simulation…") }
        scope.launch {
            try {
                while (link === active) {
                    val target = joystickTarget ?: break
                    joystickTarget = null
                    active.call("gps", target.toString())
                    if (link !== active) break
                    rememberPin(active.uid, target.toString())
                    delay(150)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                if (link === active) {
                    if ((e as? LinkCallFailure)?.retryableTransport == true) connectionLost(active, true)
                    else message("Unable to simulate location • ${e.message}")
                }
            } finally {
                if (joystickLink === active) {
                    joystickLink = null
                    joystickTarget = null
                    if (link === active) state.update {
                        it.copy(busy = false, status = if (it.status.startsWith("Requesting location")) "Simulated" else it.status)
                    }
                }
            }
        }
        return true
    }

    fun command(cmd: String, arg: String = "", data: String = "") {
        val l = link ?: return message("Connect your iPhone first.")
        if (state.value.busy) return
        if (cmd == "clear") {
            simulatedPin = null
            clearLocation(l)
            return
        }
        val screenTicket = ticket
        val current = ++operation
        val staging = if (cmd == "pull") scratch() else if (cmd == "push") File(data) else null
        val transfer = cmd == "pull" || cmd == "push"
        if (transfer && task == null) {
            state.update { it.copy(task = cmd) }
            startForegroundService(Intent(this, Work::class.java))
        }
        state.update {
            it.copy(
                busy = true,
                status = "Requesting $cmd…",
                reports = if (cmd == "report") it.reports - "report" else it.reports,
            )
        }
        scope.launch {
            try {
                val param =
                    if (cmd == "install" && !(l.call("ddi") as JSONObject).optBoolean("Installed"))
                        prepareImage(this@Tools) { message(it) }
                    else arg
                check(l === link)
                val v = l.call(cmd, param, staging?.path ?: data)
                if (cmd == "gps" && l === link) rememberPin(l.uid, arg)
                if (l === link && current == operation && screenTicket == ticket) {
                    publish(cmd, v)
                    if (cmd == "push") {
                        val listing = l.call("browse", arg)
                        if (l === link && current == operation && screenTicket == ticket)
                            publish("browse", listing)
                    }
                }
                if (cmd == "install" && l === link) checkSetup()
            } catch (e: Exception) {
                if (l === link && cmd == "gps" && l.mux == null &&
                    (e as? LinkCallFailure)?.retryableTransport == true) connectionLost(l, true)
                else if (l === link) message("Unable to run $cmd • ${e.message}")
            } finally {
                if (l === link && current == operation) state.update { it.copy(busy = false) }
                if (staging != null && state.value.file != staging) staging.delete()
                if (transfer && state.value.task == cmd) {
                    state.update { it.copy(task = "") }
                    finishWork()
                }
            }
        }
    }

    private fun publish(cmd: String, v: Any) {
        if (cmd == "browse") state.value.file?.delete()
        state.update { old ->
            val s =
                if (
                    cmd in
                        setOf(
                            "info",
                            "battery",
                            "apps",
                            "processes",
                            "monitor",
                            "browse",
                            "crashes",
                            "diagnostics",
                            "services",
                            "mode",
                            "ddi",
                            "images",
                            "report",
                            "logs",
                        )
                )
                    old.copy(
                        reports = old.reports + (cmd to v),
                        info = if (cmd == "info") display(v) else old.info,
                        file = if (cmd == "browse") null else old.file,
                        fileOwner = if (cmd == "browse") null else old.fileOwner,
                    )
                else old
            when (cmd) {
                "screen" ->
                    s.copy(
                        image = (v as JSONObject).getString("image").bytes64(),
                        status = "Frame received",
                    )
                "pull" ->
                    s.copy(
                        file = File((v as JSONObject).getString("file")),
                        fileOwner = s.uid,
                        status = "Ready to save",
                    )
                "touch",
                "type",
                "key" -> s.copy(status = "Input sent")
                "gps",
                "clear",
                "launch",
                "close",
                "push",
                "reveal",
                "restart",
                "shutdown" -> s.copy(status = display(v), result = display(v))
                "logs" -> {
                    val batch = v as JSONArray
                    val lines =
                        (0 until batch.length()).map { batch.optString(it).trim().take(4096) }
                    val recent = (s.recentLogs + lines).takeLast(300)
                    s.copy(
                        recentLogs = recent,
                        result = recent.joinToString("\n").takeLast(40000),
                        status = "Connected",
                    )
                }
                "battery" -> s.copy(result = batterySummary(v), status = "Battery data received")
                else -> s.copy(result = display(v), status = "Connected")
            }
        }
    }

    private val touches = TouchQueue()
    private var sending = false

    // Keep press and release transitions, coalescing intermediate moves if transport is slow.
    fun pointer(x: Int, y: Int, phase: Phase) {
        val active = link ?: return
        if (phase != Phase.UP && state.value.task != "screen") return
        touches.offer(Pointer(active.id, x, y, phase))
        if (sending) return
        sending = true
        scope.launch {
            try {
                while (true) {
                    val p = touches.next() ?: break
                    val dest = link ?: break
                    if (dest.id != p.session) continue
                    try {
                        dest.call(
                            "touch",
                            listOf(p.x, p.y, if (p.phase == Phase.UP) 0 else 1).toString(),
                        )
                    } catch (e: Exception) {
                        if (link === dest) message("Unable to send touch • ${e.message}")
                    }
                }
            } finally {
                sending = false
            }
        }
    }

    private val videoLock = kotlinx.coroutines.sync.Mutex()

    suspend fun stream(surface: android.view.Surface, size: (Int, Int) -> Unit, frame: () -> Unit) {
        videoLock.lock()
        try {
            val active = link ?: error("Connect the iPhone")
            renderVideo(active, surface, size, frame)
        } finally {
            videoLock.unlock()
        }
    }

    suspend fun saveAppDocument(
        domain: String,
        path: String,
        original: File,
        updated: File,
        device: String,
    ) {
        val l = checkNotNull(link) { "Connect the iPhone first." }
        check(l.uid == device && !state.value.busy) { "Device changed or busy. Reopen this file." }
        val bundle = checkNotNull(domain.appId())
        val params =
            JSONObject().put("bundle", bundle).put("old", original.path).put("new", updated.path)
        l.call("appReplace", path, params.toString())
    }

    suspend fun replaceDocument(path: String, original: File, updated: File) {
        val l = checkNotNull(link)
        check(state.value.fileOwner == l.uid && state.value.file === original && !state.value.busy &&
            (state.value.reports["browse"] as? JSONObject)?.optString("path") == path) {
            "The open file changed. Reopen it before saving."
        }
        val data =
            withContext(Dispatchers.Default) {
                JSONObject().put("old", original.path).put("new", updated.path).toString()
            }
        check(l === link)
        try {
            l.call("replace", path, data)
        } catch (e: Exception) {
            updated.delete()
            throw e
        }
        if (l !== link || state.value.file !== original) {
            updated.delete()
            error("Connection or file changed. Verify the saved file on your iPhone.")
        }
        original.delete()
        state.update {
            val info =
                JSONObject((it.reports["browse"] as JSONObject).toString())
                    .put("size", updated.length())
                    .put("modified", "Just saved")
            it.copy(file = updated, status = "Saved", reports = it.reports + ("browse" to info))
        }
    }

    suspend fun viewerFrame(): android.graphics.Bitmap {
        val active = link ?: error("Disconnected")
        check(state.value.task == "screen")
        val image =
            withContext(Dispatchers.IO) {
                val bytes = (active.call("screen") as JSONObject).getString("image").bytes64()
                checkNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            }
        check(active === link && state.value.task == "screen")
        return image
    }

    fun startDisplay() {
        if (link == null) return message("Connect your iPhone first.")
        if (state.value.task.isNotEmpty()) return message("Stop the current task first.")
        clearResult()
        state.update { it.copy(task = "screen", status = "Starting display") }
    }

    fun toggleRoutePause() {
        val active = link
        if (route == null) return
        state.update { it.toggleRoutePause(active != null && active.uid == it.uid) }
    }

    fun loop(cmd: String, points: List<String> = emptyList()) {
        require(cmd in setOf("gps", "logs", "monitor"))
        val uid = link?.uid ?: return message("Connect your iPhone first.")
        if (state.value.busy) return message("Wait for the current operation to finish.")
        if (task != null || state.value.task.isNotEmpty())
            return message("Stop the current task first.")
        val r = if (points.isNotEmpty()) Route(points) else null
        if (r != null) simulatedPin = null
        route = r
        state.update {
            it.copy(task = cmd, paused = false, elapsed = 0, routePosition = null,
                routeReturning = false, routeLegTotal = r?.points?.lastIndex,
                fixedPosition = if (r != null) null else it.fixedPosition)
        }
        startForegroundService(Intent(this, Work::class.java))
        task =
            scope.launch(start = CoroutineStart.LAZY) {
                var previous: Link? = null
                try {
                    while (isActive && lastUid == uid) {
                        if (r != null && state.value.paused) {
                            delay(200)
                            continue
                        }
                        val start = SystemClock.elapsedRealtime()
                        val l = link
                        if (l == null) {
                            delay(500)
                            continue
                        }
                        if (previous != null && previous !== l) r?.reconnect()
                        previous = l
                        val arg = r?.current() ?: if (r != null) break else ""
                        val v =
                            try {
                                l.call(cmd, arg)
                            } catch (e: Exception) {
                                ensureActive()
                                if (link !== l) continue
                                if (r == null) throw e
                                if (l.mux != null && (e as? LinkCallFailure)?.retryableTransport != true)
                                    throw e
                                if (l.mux == null && (e as? LinkCallFailure)?.retryableTransport != true) {
                                    // Lockdown may be available before the developer service wakes.
                                    val reachable = runCatching { l.call("info") }.isSuccess
                                    ensureActive()
                                    if (l !== link) continue
                                    if (reachable) {
                                        message("Waiting for location simulation • ${e.message}")
                                        delay(3000)
                                        continue
                                    }
                                }
                                connectionLost(l, retry = true)
                                continue
                            }
                        ensureActive()
                        if (l !== link) continue
                        if (r != null && prefs.contains("clear.$uid"))
                            prefs.edit().remove("clear.$uid").apply()
                        r?.accepted()
                        if (r != null)
                            state.update { it.copy(routePosition = arg, elapsed = r.legElapsed, routeReturning = r.returning) }
                        publish(cmd, v)
                        delay(
                            if (r == null) 1000L
                            else (1000L - SystemClock.elapsedRealtime() + start).coerceAtLeast(0L)
                        )
                    }
                } catch (e: Exception) {
                    if (isActive) message("Task stopped • ${e.message}")
                } finally {
                    if (task === coroutineContext[Job]) stop()
                }
            }

        task?.start()
    }

    private fun clearLocation(l: Link) {
        val key = "clear." + l.uid
        prefs.edit().putBoolean(key, true).apply()
        val ownsBusy = !state.value.busy
        state.update { it.copy(busy = true, fixedPosition = null, status = "Restoring real location…") }
        scope.launch {
            try {
                val v = l.call("clear")
                if (link === l) {
                    prefs.edit().remove(key).apply()
                    publish("clear", v)
                }
            } catch (e: Exception) {
                if (link === l)
                    message("Restoration unconfirmed. Reconnect or tap Reset in GPS.")
            } finally {
                if (link === l && ownsBusy) state.update { it.copy(busy = false) }
            }
        }
    }

    fun openCache(dir: File) {
        if (state.value.task.isNotEmpty() || state.value.workspace != null) return
        val root = dir.parentFile?.parentFile ?: return
        if (root.parentFile == savedBackups && root.cachedDevice() == dir)
            state.update { it.copy(workspace = dir, backupStatus = "") }
    }

    private fun closeWorkspace() {
        val root = state.value.workspace?.parentFile?.parentFile ?: return
        clearWorkspace(root.parentFile != savedBackups)
    }

    fun clearWorkspace(remove: Boolean = true) {
        if (state.value.task == "backup") return
        val old = state.value.workspace ?: return
        val root = old.parentFile!!.parentFile!!
        if (remove) File(root, "ready").delete()
        state.update { it.copy(workspace = null, backupStatus = "") }
        if (remove) scope.launch(Dispatchers.IO) { root.deleteRecursively() }
    }

    fun collectBackup(skip: Boolean, keep: Boolean = false, previous: File? = null) {
        val l = link ?: return message("Connect your iPhone first.")
        if (state.value.busy || state.value.task.isNotEmpty() || state.value.workspace != previous)
            return
        if (keep && skip) return
        val root =
            if (previous != null) {
                val cached = previous.parentFile!!.parentFile!!
                if (
                    !keep ||
                        previous.name != l.uid ||
                        cached.parentFile != savedBackups ||
                        cached.cachedDevice() != previous
                )
                    return
                cached
            } else
                File(if (keep) savedBackups else backupRoot, java.util.UUID.randomUUID().toString())
        root.mkdirs()
        File(root, "progress").delete()
        File(root, "cancel").delete()
        val cancel = File(root, "cancel")
        cancellation = cancel
        state.update {
            it.copy(
                task = "backup",
                workspace = null,
                meter = null,
                backupStatus = "iPhone is preparing the backup",
            )
        }
        startForegroundService(Intent(this, Work::class.java))
        task =
            scope.launch(start = CoroutineStart.LAZY) {
                var success = false
                val progress = launch {
                    while (isActive) {
                        delay(1000)
                        if (l !== link) cancel.createNewFile()
                        val meter =
                            withContext(Dispatchers.IO) {
                                runCatching { BackupMeter.parse(File(root, "progress").readText()) }
                                    .getOrNull()
                            }
                        if (meter != null && !cancel.exists())
                            state.update {
                                it.copy(backupStatus = "Transferring files", meter = meter)
                            }
                    }
                }
                try {
                    l.call("backup", root.path, if (skip) "filter" else "all")
                    progress.cancel()
                    check(!cancel.exists() && l === link)
                    val dir = File(root, "transfer/" + l.uid)
                    state.update {
                        it.copy(meter = null, backupStatus = "Preparing searchable index…")
                    }
                    if (skip) withContext(Dispatchers.IO) { filterWorkspace(dir, cancel) }
                    check(!cancel.exists() && l === link)
                    if (keep) check(File(root, "ready").createNewFile())
                    state.update { it.copy(workspace = dir, backupStatus = "") }
                    success = true
                } catch (e: Exception) {
                    state.update {
                        it.copy(
                            backupStatus =
                                if (cancel.exists()) "Transfer cancelled"
                                else "Backup unavailable · ${e.message}"
                        )
                    }
                } finally {
                    progress.cancel()
                    if (!success && !File(root, "ready").exists())
                        withContext(Dispatchers.IO) { root.deleteRecursively() }
                    cancellation = null
                    task = null
                    state.update { it.copy(task = "", meter = null) }
                    finishWork()
                }
            }
        task?.start()
    }

    private var cancellation: File? = null

    fun stop() {
        cancellation?.let {
            it.createNewFile()
            state.update { v -> v.copy(backupStatus = "Stopping transfer…") }
            return
        }
        if (state.value.task in listOf("pull", "push")) {
            operation++
            state.update {
                it.copy(
                    busy = false,
                    status = "Transfer interrupted. Verify the destination before retrying.",
                )
            }
            disconnect()
        }
        val clear = route != null
        route?.stop()
        route = null
        val old = task
        task = null
        old?.cancel()
        state.update { it.copy(task = "", resumeOnConnect = false, routeReturning = false, routeLegTotal = null) }
        finishWork()
        if (clear) {
            val active = link
            if (active == null) {
                lastUid?.let { prefs.edit().putBoolean("clear." + it, true).apply() }
                message("Route stopped. Reconnect to clear simulated location.")
            } else clearLocation(active)
        }
    }

    fun foreground() {
        background?.cancel()
        idle = false
    }

    fun background() {
        if (state.value.task == "screen") stop()
        background =
            scope.launch {
                while (isActive) {
                    delay(state.value.idle * 60000L)
                    if (!wifiService && task == null && !state.value.busy) {
                        idle = true
                        disconnect()
                        message("Idle. Tap Connect to resume.")
                        break
                    }
                }
            }
    }
}

class Work : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val tools = application as Tools
        if (intent?.action == "stop") {
            if (tools.state.value.task.isNotEmpty()) tools.stop()
            else if (tools.state.value.reconnecting) tools.cancelPairedRetry()
            else tools.disconnect()
            return START_NOT_STICKY
        }
        val channel = "connected"
        getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            NotificationChannel(channel, "Active tools", NotificationManager.IMPORTANCE_LOW)
        )
        val stop =
            PendingIntent.getService(
                this,
                0,
                Intent(this, Work::class.java).setAction("stop"),
                PendingIntent.FLAG_IMMUTABLE,
            )
        startForeground(
            17,
            Notification.Builder(this, channel)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("iDevTools · " + tools.state.value.task.ifEmpty { "Wi-Fi monitoring" })
                .setContentText(tools.state.value.name)
                .setOngoing(true)
                .addAction(Notification.Action.Builder(null, "Stop", stop).build())
                .build(),
        )
        return START_NOT_STICKY
    }
}
