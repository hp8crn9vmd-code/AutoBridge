package com.autobridge.app.link.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.autobridge.app.AppLog
import com.autobridge.app.CarLifeState
import com.autobridge.app.link.diag.WLog
import java.io.IOException
import java.util.UUID

/**
 * Branch A (Bluetooth + Wi-Fi Direct): `carlife` RFCOMM servers, as in Baidu MD (BluetoothClient:28-29,76,119).
 * If the head unit can do wireless CarLife over Wi-Fi Direct, it connects here by itself. Exchange: WIRELESS_INFO_REQUEST,
 * TARGET_INFO_REQUEST; using the details from TARGET_INFO the phone joins the head unit's P2P group ([P2pJoin]); to IP_REQUEST
 * it answers MD_WIFI_IP with the address in the group. Then the head unit connects the TCP channels to Tcp6Listener (lets in [ownsPeer]).
 * The Bluetooth connection is kept while we wait for the car and the session runs. No secrets in the log (see BtSummary).
 */
class CarlifeBtProbe(
    private val ctx: Context,
    /** The head unit connected to RFCOMM (thread bt-accept-*). */
    private val onAccept: () -> Unit = {},
    /** The head unit sent the Wi-Fi Direct details; mac - its Bluetooth address (thread bt-accept-*). */
    private val onTargetInfo: (mac: String?) -> Unit = {},
    /** Wi-Fi Direct is busy (usually the phone hotspot is on), main thread. */
    private val onP2pBusy: () -> Unit = {},
    /** Phone Wi-Fi is off (false, Wi-Fi Direct cannot join) or on (true) when joining the head-unit group (main thread). */
    private val onWifi: (on: Boolean) -> Unit = {},
    /** The phone joined the head unit's P2P group (including again after a breakup). */
    private val onJoined: () -> Unit = {},
) {
    @Volatile private var running = false
    private val servers = ArrayList<BluetoothServerSocket>()
    private val lock = Any()
    @Volatile private var accepts = 0
    @Volatile private var active: BluetoothSocket? = null
    private val p2p = P2pJoin(ctx, onBusy = { onP2pBusy() }, onWifi = { on -> onWifi(on) }, onJoined = { ip -> onP2pJoined(ip) }, onLost = { onP2pLost() })
    /** The phone address in the head-unit group (after joining) and the IP request from the head unit: MD_WIFI_IP goes out when both exist. */
    @Volatile private var p2pIp: String? = null
    @Volatile private var ipRequested = false
    private val txLock = Any()
    private val main = Handler(Looper.getMainLooper())
    /** The last details from the head unit, even skipped as "already in the group": we rejoin with them after the group breaks up (h211). */
    @Volatile private var lastTarget: P2pTarget? = null
    /** Recovery generation after a group breakup: a new BT session, joining the group or a stop cancels it. */
    @Volatile private var rejoinGen = 0
    @Volatile private var rejoining = false
    private var adapterReceiver: BroadcastReceiver? = null

    /** Incoming TCP from the head unit's P2P group: let into Tcp6Listener on a par with the beacon subnets. */
    fun ownsPeer(a: java.net.InetAddress): Boolean = p2p.owns(a)

    fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 || ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start() {
        synchronized(lock) {
            if (running) return
            running = true
        }
        p2pIp = null
        ipRequested = false
        lastTarget = null
        rejoinGen++
        rejoining = false
        accepts = 0     // for this run: accepts= in the `stop` line counts head-unit connections since the last start
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
        when {
            adapter == null -> return fail("нет адаптера")
            !hasPermission() -> return fail("нет разрешения BLUETOOTH_CONNECT")
            !adapter.isEnabled -> return fail("Bluetooth выключен")
        }
        for ((tag, uuid) in UUIDS) {
            val ss = try {
                adapter!!.listenUsingRfcommWithServiceRecord(SERVICE_NAME, uuid)
            } catch (e: Exception) {
                WLog.ev(WLog.BT, "listen-fail", "uuid" to tag, "err" to e.message)
                continue
            }
            synchronized(lock) { servers += ss }
            WLog.ev(WLog.BT, "listen", "uuid" to tag, "name" to SERVICE_NAME)
            Thread({ acceptLoop(tag, ss) }, "bt-accept-$tag").apply { isDaemon = true }.start()
        }
        CarLifeState.btProbe = if (synchronized(lock) { servers.isEmpty() }) "не слушает" else "слушаю carlife, ГУ не подключалась"
        watchAdapter()
    }

    /**
     * Waiting in vain: no RFCOMM from the head unit, no group join, or the listeners died. h211: the head unit closed RFCOMM right
     * after the invitation and brought the ACL back within ~5 s; the old listeners and P2P to a dead target held for minutes, and the head unit
     * opened SPP only after a clean restart.
     */
    fun idle(): Boolean = active == null && p2pIp == null || synchronized(lock) { running && servers.isEmpty() }

    /** stop + start: new SDP records, P2P to the old target is dropped. */
    fun restart(why: String) {
        stop(why)
        start()
    }

    /** The phone Bluetooth state to the log: otherwise the log cannot tell whose BT was switched off (h211). */
    private fun watchAdapter() {
        if (adapterReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val st = when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    BluetoothAdapter.STATE_OFF -> "off"
                    BluetoothAdapter.STATE_TURNING_OFF -> "turning-off"
                    BluetoothAdapter.STATE_ON -> "on"
                    BluetoothAdapter.STATE_TURNING_ON -> "turning-on"
                    else -> "?"
                }
                WLog.ev(WLog.BT, "adapter", "state" to st)
            }
        }
        adapterReceiver = r
        ctx.registerReceiver(r, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), Context.RECEIVER_NOT_EXPORTED)
    }

    fun stop(why: String) {
        val list = synchronized(lock) {
            if (!running) return
            running = false
            servers.toList().also { servers.clear() }
        }
        for (s in list) try { s.close() } catch (_: IOException) {}
        adapterReceiver?.let { try { ctx.unregisterReceiver(it) } catch (_: IllegalArgumentException) {} }
        adapterReceiver = null
        rejoinGen++
        rejoining = false
        active?.let { try { it.close() } catch (_: IOException) {} }
        p2p.stop(why)
        WLog.ev(WLog.BT, "stop", "why" to why, "accepts" to accepts)
    }

    private fun fail(why: String) {
        running = false
        CarLifeState.btProbe = "не слушает: $why"
        WLog.ev(WLog.BT, "off", "why" to why)
    }

    private fun acceptLoop(tag: String, ss: BluetoothServerSocket) {
        while (running) {
            val s = try {
                ss.accept()
            } catch (e: IOException) {
                // not stop(): the listener died by itself (phone BT switched off); restart on the next ACL brings it up again
                if (running) {
                    synchronized(lock) { servers.remove(ss) }
                    WLog.ev(WLog.BT, "listen-dead", "uuid" to tag, "err" to e.message)
                }
                return
            }
            accepts++
            onAccept()
            talk(tag, s)
        }
    }

    @SuppressLint("MissingPermission")
    private fun talk(tag: String, s: BluetoothSocket) {
        val dev = s.remoteDevice
        val name = try { dev?.name } catch (_: SecurityException) { null }
        WLog.ev(WLog.BT, "accept", "uuid" to tag, "dev" to WLog.maskMac(dev?.address), "devName" to name)
        AppLog.i("BT carlife: ГУ подключилась по Bluetooth ($tag, ${name ?: "?"})")
        CarLifeState.btProbe = "ГУ подключилась ($tag, ${name ?: "?"})"
        val t0 = SystemClock.elapsedRealtime()
        val parser = BtFrameParser()
        var why = "?"
        var targetAsked = false
        active?.let { old -> try { old.close() } catch (_: IOException) {} }      // the head unit reconnected: close the old channel
        active = s
        ipRequested = false
        rejoinGen++      // the head unit reconnected BT: TARGET_INFO will come in the normal exchange, drop our own requests
        rejoining = false
        try {
            val inp = s.inputStream
            Thread.sleep(300)
            send(s, BtMsg.MD_WIRELESS_INFO_REQUEST)
            val buf = ByteArray(1024)
            while (running) {
                val n = inp.read(buf)
                if (n < 0) { why = "EOF"; break }
                for (f in parser.feed(buf, n)) {
                    val kv: List<Pair<String, Any?>> = when (f.type) {
                        BtMsg.HU_WIRELESS_INFO -> BtSummary.wirelessInfo(f.body)
                        BtMsg.HU_TARGET_INFO -> BtSummary.targetInfo(f.body)
                        BtMsg.HU_STATUS -> BtSummary.status(f.body)
                        else -> listOf("shape" to BtSummary.shape(f.body))
                    }
                    WLog.ev(WLog.BT, "rx", "type" to BtMsg.name(f.type), "len" to f.body.size, *kv.toTypedArray())
                    when (f.type) {
                        BtMsg.HU_WIRELESS_INFO -> {
                            CarLifeState.btProbe = "ГУ ответила: ${kv.joinToString(" ") { "${it.first}=${it.second}" }}"
                            if (!targetAsked) {
                                targetAsked = true
                                send(s, BtMsg.MD_TARGET_INFO_REQUEST)
                            }
                        }
                        BtMsg.HU_TARGET_INFO -> {
                            CarLifeState.btProbe = "ГУ прислала реквизиты Wi-Fi Direct, вхожу в группу"
                            val t = P2pTarget.parse(f.body)
                            if (t == null) WLog.ev(WLog.P2P, "off", "why" to "TARGET_INFO не разобран")
                            else {
                                lastTarget = t
                                onTargetInfo(dev?.address)
                                p2p.start(t)
                            }
                        }
                        BtMsg.HU_IP_REQUEST -> {
                            ipRequested = true
                            CarLifeState.btProbe = "ГУ просит IP телефона" + if (p2pIp == null) ", жду вход в группу" else ""
                            sendIpIfReady()
                        }
                    }
                }
            }
            if (why == "?") why = "остановлено"
        } catch (e: Exception) {
            why = "ошибка: ${e.message}"
        } finally {
            if (active === s) active = null
            try { s.close() } catch (_: IOException) {}
            WLog.ev(WLog.BT, "close", "why" to why, "aliveMs" to SystemClock.elapsedRealtime() - t0, "skipped" to parser.skipped)
        }
    }

    private fun send(s: BluetoothSocket, type: Int, body: ByteArray? = null) {
        synchronized(txLock) {
            s.outputStream.write(BtMsg.frame(type, body))
            s.outputStream.flush()
        }
        WLog.ev(WLog.BT, "tx", "type" to BtMsg.name(type), "len" to (body?.size ?: 0))
    }

    private fun onP2pJoined(ip: java.net.Inet4Address) {
        p2pIp = ip.hostAddress
        CarLifeState.btProbe = "телефон в группе ГУ (${ip.hostAddress})" + if (ipRequested) "" else ", ГУ ещё не просила IP"
        if (rejoining) WLog.ev(WLog.P2P, "rejoin-joined", "ipRequested" to ipRequested)
        rejoining = false
        rejoinGen++
        onJoined()
        // MD_WIFI_IP only on IP_REQUEST, as Baidu does (BluetoothWirlessHelper:65-69, 289-291): not sent without a request
        sendIpIfReady()
    }

    /**
     * The head-unit group broke up (main thread). If Bluetooth dropped too, the head unit reconnects it and sends TARGET_INFO by itself.
     * If it is alive (h211: the Mazda G6S drops Wi-Fi Direct in reverse and keeps RFCOMM), no new TARGET_INFO comes until the car
     * sleeps: rejoin with the last details and ask for TARGET_INFO ourselves until we are in.
     */
    private fun onP2pLost() {
        p2pIp = null
        val s = active
        if (!running || s == null) return
        rejoining = true
        val g = ++rejoinGen
        WLog.ev(WLog.P2P, "rejoin-arm", "cached" to (lastTarget != null))
        AppLog.i("Wi-Fi Direct: группа ГУ распалась, Bluetooth жив - сама прошу у ГУ реквизиты")
        scheduleRejoin(g, s, 0)
    }

    private fun scheduleRejoin(g: Int, s: BluetoothSocket, attempt: Int) {
        val d = P2pPolicy.rejoinDelayMs(attempt)
        if (d == null) {
            WLog.ev(WLog.P2P, "rejoin-give-up", "attempts" to attempt)
            AppLog.i("Wi-Fi Direct: ГУ не подняла группу за $attempt запросов, жду переподключения Bluetooth")
            return
        }
        main.postDelayed({ rejoinStep(g, s, attempt) }, d)
    }

    private fun rejoinStep(g: Int, s: BluetoothSocket, attempt: Int) {
        if (g != rejoinGen || !running || active !== s || p2pIp != null) return
        if (P2pPolicy.rejoinDropBt(attempt)) return dropBt(s, attempt)
        if (attempt == 0) lastTarget?.let {
            WLog.ev(WLog.P2P, "rejoin-cached")
            p2p.start(it)
        }
        Thread({
            try {
                WLog.ev(WLog.P2P, "rejoin-ask", "n" to attempt + 1)
                send(s, BtMsg.MD_TARGET_INFO_REQUEST)
            } catch (e: IOException) {
                WLog.ev(WLog.BT, "tx-fail", "type" to "TARGET_INFO_REQUEST", "err" to e.message)
            }
        }, "bt-rejoin").apply { isDaemon = true }.start()
        scheduleRejoin(g, s, attempt + 1)
    }

    /**
     * The head unit answers TARGET_INFO but does not bring up the group (h211, h185): close only the active socket, the listeners stay.
     * The accept loop takes the head unit's reconnect, and TARGET_INFO comes in the normal exchange. Drop the join attempt: otherwise
     * the same TARGET_INFO after the reconnect falls into SKIP "attempt in progress". [stop] is not allowed here: it would cut the listeners.
     */
    private fun dropBt(s: BluetoothSocket, attempts: Int) {
        rejoining = false
        rejoinGen++
        WLog.ev(WLog.P2P, "rejoin-drop-bt", "attempts" to attempts)
        AppLog.i("Wi-Fi Direct: ГУ не подняла группу за $attempts запросов, рву Bluetooth - жду, пока она переподключится")
        CarLifeState.btProbe = "Bluetooth сброшен, жду переподключения ГУ"
        p2p.stop("сброс BT")
        try { s.close() } catch (_: IOException) {}
    }

    /** MD_WIFI_IP after IP_REQUEST and joining the group; a repeated request for the same address is answered again. */
    private fun sendIpIfReady() {
        val ip = p2pIp ?: return
        val s = active ?: return
        if (!ipRequested) return
        try {
            send(s, BtMsg.MD_WIFI_IP, BtMsg.wifiIp(ip))
            ipRequested = false
            CarLifeState.btProbe = "отдал ГУ IP $ip, жду TCP от ГУ"
            AppLog.i("BT carlife: отдал ГУ адрес телефона $ip")
        } catch (e: IOException) {
            WLog.ev(WLog.BT, "tx-fail", "type" to "WIFI_IP", "err" to e.message)
        }
    }

    companion object {
        const val SERVICE_NAME = "carlife"
        val UUIDS = listOf(
            "spp" to UUID.fromString("00001101-0000-1000-8000-00805F9B34FB"),
            "carlife" to UUID.fromString("a45bc7e5-bb50-4949-9de1-f78299cf6d78"),
        )
    }
}
