package com.autobridge.app.link.car

/** Pure logic for auto-start by the car's Bluetooth, without android.*: checked by JVM tests. */
object CarMac {
    /** The same address? Case does not matter (CDM gives the MAC in lower case, BluetoothDevice in upper case); null never equals. */
    fun same(a: String?, b: String?): Boolean = a != null && b != null && a.equals(b, ignoreCase = true)
}

/**
 * Debounce of the car disconnect: on reconnect the head unit gives bursts of ACL_DISCONNECTED/ACL_CONNECTED (5 cycles in 7 s in the Vezel log),
 * so the wait must not be stopped at once. [arm] starts the countdown (again - shifts it), [cancel] clears it (ACL_CONNECTED came),
 * [fire] on the timer answers whether it is time to stop: the period is over and there was no cancel; fires once. One thread (main).
 */
class AutoOffDebounce(private val delayMs: Long, private val clock: () -> Long) {
    private var dueAt = -1L

    val pending: Boolean get() = dueAt >= 0

    fun arm() {
        dueAt = clock() + delayMs
    }

    fun cancel() {
        dueAt = -1L
    }

    fun fire(): Boolean {
        if (dueAt < 0 || clock() < dueAt) return false
        dueAt = -1L
        return true
    }
}

/** At most once per [intervalMs]: other devices send ACL all the time; do not litter the log. */
class MinInterval(private val intervalMs: Long, private val clock: () -> Long) {
    private var last = -1L

    fun tryAcquire(): Boolean {
        val now = clock()
        if (last >= 0 && now - last < intervalMs) return false
        last = now
        return true
    }
}

/** Which security to join the car network with. The working one is remembered ([CarWifi.sec]), no more trying after that: one network, one MAC. */
object CarSecPolicy {
    fun first(remembered: String?, hasPass: Boolean): String = when {
        !hasPass -> "open"
        remembered == "wpa3" -> "wpa3"
        else -> "wpa2"
    }

    /** Retry WPA3 after a WPA2 failure only while the working security is unknown (otherwise the car is just not on air). */
    fun retryWpa3(remembered: String?, tried: String, hasPass: Boolean): Boolean =
        hasPass && tried == "wpa2" && remembered == null
}

/** After how long a Wi-Fi wait without 6/6 we ask to join the car network (before that the head unit may come to the phone network by itself). */
const val CAR_NET_DELAY_MS = 15_000L

/**
 * The car was connected (a USB/air session, the car network) no longer than this ago: ask for the car network at once, without
 * [CAR_NET_DELAY_MS]. The cable was pulled, Wi-Fi dropped: the car is near, no point waiting for it in the phone network (a tester's log
 * 2026-10-17: 15 s of silence on every cable -> air switch).
 */
const val CAR_RECENT_MS = 60_000L

/** How long the system looks for the car network and waits for approval; not found - a hint to join Wi-Fi manually. */
const val CAR_NET_TIMEOUT_MS = 90_000L

/** After how long a wait without accept on the `carlife` RFCOMM we suggest reconnecting Bluetooth (the head unit opens it only on a BT connect). */
const val BT_HINT_MS = 15_000L

/** How the chosen car connects over the air; tied to its Bluetooth address (see CarProfile). */
enum class CarConnMode {
    UNKNOWN,
    /** The head unit sent TARGET_INFO over Bluetooth: Wi-Fi Direct, the phone joins its group. */
    BT_CARLIFE,
    /** 6/6 came up from a peer in the beacon subnet, without Wi-Fi Direct. */
    HOTSPOT,
}

/** Events that decide the fate of the car network request. */
enum class CarNetEvent { AUTO_OFF, STOP, USB_WINS, DESTROY, SESSION_START, SESSION_END }

/** Pure logic for the car network request, without android.*: checked by JVM tests. */
object CarNetPolicy {
    /**
     * Whether to send the request: the car network is set, a Wi-Fi wait is running (auto or manual), no session (neither USB nor
     * air) and no 6/6 yet, no request pending or granted, at least [delayMs] since the wait started.
     * A Wi-Fi Direct car ([wifiDirectCar]) gets no network request: the phone joins the head-unit group, and a request only gets in the way.
     */
    fun shouldRequest(
        carWifiSet: Boolean,
        autoOrManualWaiting: Boolean,
        sessionActive: Boolean,
        usbActive: Boolean,
        alreadyRequesting: Boolean,
        waitedMs: Long,
        sixOfSixReady: Boolean,
        wifiDirectCar: Boolean,
        delayMs: Long = CAR_NET_DELAY_MS,
    ): Boolean = carWifiSet && autoOrManualWaiting && !sessionActive && !usbActive && !alreadyRequesting &&
        !sixOfSixReady && !wifiDirectCar && waitedMs >= delayMs

    /**
     * The car network request delay: 0 if the car was connected less than [CAR_RECENT_MS] ago ([sinceCarMs], null = never
     * was) or the chosen car is connected over Bluetooth now ([carBtNear]): it is near and on, no point waiting for it in the
     * phone network (a tester 2026-10-18: the first tap on the CarLife tile on the head unit failed with "not found" during those 15 s).
     * Also 0 if 6/6 has already come up in this car's network ([carNetProven]): the head unit runs its own Wi-Fi and does not
     * come to the phone network, and not everyone manages to pick the car over Bluetooth (a tester 2026-10-19: CDM failed, 15 s on every start).
     */
    fun delayMs(sinceCarMs: Long?, carBtNear: Boolean = false, carNetProven: Boolean = false): Long =
        if (carBtNear || carNetProven || (sinceCarMs != null && sinceCarMs in 0 until CAR_RECENT_MS)) 0L else CAR_NET_DELAY_MS

    /**
     * The pause before re-requesting after a "no network" refusal (no-network): 5, 10, then 20 s. null - no retry.
     * Retry only for a network where 6/6 already happened ([carNetProven]): there is no system dialog there; otherwise a refusal in it
     * would turn into a dialog every 20 s. The head unit brings up its AP later than the ACL, and the first request fails within tens of ms,
     * and without a retry the next one went only after 10 min on the wait timeout (h1527).
     */
    fun retryMs(reason: String, carNetProven: Boolean, fails: Int): Long? =
        if (reason != "no-network" || !carNetProven) null else RETRY_MS[fails.coerceIn(0, RETRY_MS.lastIndex)]

    private val RETRY_MS = longArrayOf(5_000L, 10_000L, 20_000L)

    /**
     * Whether to release the network. Stopping the wait, the cable and the service dying - yes. The start and end of a wireless session - no: the car
     * network holds its TCP, and after the session ends the wait usually resumes on the same network.
     */
    fun shouldRelease(event: CarNetEvent): Boolean = when (event) {
        CarNetEvent.AUTO_OFF, CarNetEvent.STOP, CarNetEvent.USB_WINS, CarNetEvent.DESTROY -> true
        CarNetEvent.SESSION_START, CarNetEvent.SESSION_END -> false
    }

    /** IPv4 from an `a.b.c.d` string. Not an address - null. */
    fun ipv4(text: String?): Int? {
        if (text.isNullOrEmpty()) return null
        val p = text.split('.')
        if (p.size != 4) return null
        var v = 0
        for (s in p) {
            val n = s.toIntOrNull() ?: return null
            if (n !in 0..255) return null
            v = (v shl 8) or n
        }
        return v
    }

    /**
     * The same subnet as in the previous session with the head unit. Prefixes shorter than /16 are not compared: otherwise all of 10.0.0.0/8
     * would pass for the car. The SSID is not visible from the network snapshot on Android 13+.
     */
    fun sameCarLan(local: Int, localPrefix: Int, remembered: Int, rememberedPrefix: Int): Boolean {
        val n = minOf(localPrefix, rememberedPrefix)
        if (n !in 16..32) return false
        val shift = 32 - n
        return (local ushr shift) == (remembered ushr shift)
    }
}

/** The wireless connection method chosen by the person ([WlModePrefs]). NONE - not chosen yet: everything as before. */
enum class WlMode { NONE, P2P, CAR_WIFI, HOTSPOT, BOX }

/**
 * The wireless stage for the screen (CarLifeState.wlStage). OFF - not started; WAIT - waiting for the first step; LINK - the intermediate link
 * is there (TCP to the box, the Wi-Fi Direct group, the car network); UP - a CarLife session is running; NO_LINK - the link did not work out.
 */
enum class WlStage { OFF, WAIT, LINK, UP, NO_LINK }

/** What the ACL receiver sends the service. */
enum class AclCmd { CAR_AUTO, CAR_AUTO_OFF, BOX_AUTO }

/** The pause before reconnecting the box: after a session ends, after the first [BOX_FAST_FAILS] failures in a row and after the following ones. */
const val BOX_REARM_AFTER_SESSION_MS = 2_000L
const val BOX_REARM_AFTER_FAIL_MS = 1_500L      // the first handshake right after the box appears always fails (logs 28.11), the retry passes
const val BOX_REARM_SLOW_MS = 10_000L
const val BOX_FAST_FAILS = 3
/** This many failures in a row and re-arming stops until the box's next ACL_CONNECTED or a manual start. */
const val BOX_MAX_FAILS = 8
/** "Stop" mutes auto-start while the box's ACL events come more often: less than this has passed since the previous event. */
const val BOX_MUTE_GAP_MS = 180_000L

/** Pure logic of the wireless modes, without android.*: checked by JVM tests. */
object WlPolicy {
    /** The remembered device is the box in BOX mode and the car in the others: it must be forgotten when switching through BOX. */
    fun forgetOnSwitch(old: WlMode, new: WlMode): Boolean = (old == WlMode.BOX) != (new == WlMode.BOX)

    /** null - do nothing: the box drops Bluetooth itself as soon as its Wi-Fi is up; it has no cancel by ACL. */
    fun aclCmd(mode: WlMode, connected: Boolean): AclCmd? = when {
        mode == WlMode.BOX -> if (connected) AclCmd.BOX_AUTO else null
        else -> if (connected) AclCmd.CAR_AUTO else AclCmd.CAR_AUTO_OFF
    }

    /** Whether to start the box on ACL_CONNECTED: not after "Stop" while less than [BOX_MUTE_GAP_MS] has passed since the box's previous ACL event. */
    fun boxAutoStart(muted: Boolean, prevSeenMs: Long, nowMs: Long): Boolean = !muted || nowMs - prevSeenMs >= BOX_MUTE_GAP_MS

    /**
     * Whether to start the box when the app opens: BOX mode, the box remembered, no service ([working] = BridgeService.alive)
     * and "Stop" not pressed. Stricter than ACL: opening the app is not a new trip and does not clear "Stop".
     */
    fun boxOpenStart(mode: WlMode, boxSet: Boolean, working: Boolean, muted: Boolean): Boolean =
        mode == WlMode.BOX && boxSet && !working && !muted

    /**
     * Whether to check on app open that the car is near over Bluetooth (and wait for it over Wi-Fi): any mode except BOX
     * (there it is [boxOpenStart]), a car chosen, no service ([working] = BridgeService.alive), "Stop" not pressed ([muted]).
     * The same [AclCmd.CAR_AUTO] as on ACL.
     */
    fun carOpenCheck(mode: WlMode, carSet: Boolean, working: Boolean, muted: Boolean): Boolean =
        mode != WlMode.BOX && carSet && !working && !muted

    /** The saved car network ([CarWifi]) is requested only in the "car Wi-Fi" and "not chosen" modes. */
    fun useCarWifi(mode: WlMode): Boolean = mode == WlMode.NONE || mode == WlMode.CAR_WIFI

    /**
     * In how long to reconnect the box; null - do not reconnect. Only BOX mode, the box on and not stopped
     * by the person ([wanted]); Bluetooth is not checked. [fails] - failures in a row, including the one that just happened.
     */
    fun boxRearmMs(mode: WlMode, wanted: Boolean, afterSession: Boolean, fails: Int): Long? = when {
        mode != WlMode.BOX || !wanted -> null
        afterSession -> BOX_REARM_AFTER_SESSION_MS
        fails >= BOX_MAX_FAILS -> null
        fails <= BOX_FAST_FAILS -> BOX_REARM_AFTER_FAIL_MS
        else -> BOX_REARM_SLOW_MS
    }
}

/** Pure logic of the "reconnect Bluetooth" hint: without android.*, checked by JVM tests. */
object BtReconnectHint {
    /**
     * Whether to show it: a wait without a session has run for [BT_HINT_MS], the head unit never connected to the `carlife` RFCOMM, although
     * the phone is connected to the car over Bluetooth (Mazda opens carlife only at the moment BT connects), and over the hotspot
     * this car has not connected before. One showing per wait. The head unit has already sent TARGET_INFO ([targetInfoThisWait]) -
     * it opened carlife, no need to reconnect Bluetooth.
     */
    fun shouldShow(
        waiting: Boolean,
        sessionActive: Boolean,
        waitedMs: Long,
        acceptsThisWait: Int,
        targetInfoThisWait: Boolean,
        carBtConnected: Boolean,
        mode: CarConnMode,
        alreadyShown: Boolean,
    ): Boolean = waiting && !sessionActive && waitedMs >= BT_HINT_MS && acceptsThisWait == 0 && !targetInfoThisWait &&
        carBtConnected && mode != CarConnMode.HOTSPOT && !alreadyShown
}
