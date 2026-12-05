package com.autobridge.app.aa


/**
 * AA metadata (ch9 MEDIA_PLAYBACK, ch10 NAVIGATION) -> CarLife (MEDIA_INFO, MEDIA_PROGRESS_BAR, NAVI_NEXT_TURN_INFO).
 * Pure JVM logic: parsing, maneuver mapping, deciding what to send and when. Images (PNG -> JPEG, arrows) are made by
 * the CarLife side. Recon: docs/cluster-metadata-recon.md.
 */

/** ch9 0x8001 MediaPlaybackStatus. state: 1 STOPPED, 2 PLAYING, 3 PAUSED. */
class AaMediaStatus(
    val state: Int?,
    val source: String?,
    val playbackSeconds: Int?,
    val shuffle: Boolean?,
    val repeat: Boolean?,
    val repeatOne: Boolean?,
) {
    val playing: Boolean get() = state == AaMeta.STATE_PLAYING
    override fun toString() = "state=${AaMeta.stateName(state)} source=$source pos=${playbackSeconds}s shuffle=$shuffle repeat=$repeat repeat_one=$repeatOne"
}

/** ch9 0x8003 MediaPlaybackMetadata; art is usually PNG 256x256. */
class AaMediaMetadata(
    val song: String?,
    val artist: String?,
    val album: String?,
    val art: ByteArray?,
    val playlist: String?,
    val durationSeconds: Int?,
    val rating: Int?,
) {
    override fun toString() =
        "song=\"$song\" artist=\"$artist\" album=\"$album\" duration=${durationSeconds}s playlist=$playlist rating=$rating art=${AaMeta.blobInfo(art)}"
}

/** Next maneuver: from legacy 0x8004 or from the first step of 0x8006. nextTurn is already in CarLife codes (RouteGuideParams). */
class AaNavTurn(
    val nextTurn: Int,
    val road: String,
    val maneuver: String,
    val roundaboutExit: Int?,
    val image: ByteArray?,
    /** From legacy 0x8004 (otherwise from 0x8006). */
    val legacy: Boolean = false,
    /** Road for the maneuver key: only road.name, without the cue text (it may change on approach). */
    val keyRoad: String = road,
) {
    override fun toString() = "maneuver=$maneuver -> nextTurn=$nextTurn road=\"$road\"" +
        (if (roundaboutExit != null) " exit=$roundaboutExit" else "") + (if (image != null) " image=${AaMeta.blobInfo(image)}" else "")
}

/** Distance to the maneuver: legacy 0x8005 or step_distance from 0x8007. */
class AaNavDistance(
    val meters: Int,
    val timeSeconds: Int?,
    val destinationMeters: Int? = null,
    val currentRoad: String? = null,
    /** From legacy 0x8005 (otherwise from 0x8007). */
    val legacy: Boolean = false,
) {
    override fun toString() = "remain=${meters}m time=${timeSeconds}s" +
        (if (destinationMeters != null) " до цели=${destinationMeters}m" else "") + (if (currentRoad != null) " текущая=\"$currentRoad\"" else "")
}

/** Receiver of AA metadata (implemented by AaBridgeCore); called from the AA session thread. */
interface AaMetaSink {
    fun onMediaStatus(s: AaMediaStatus) {}
    fun onMediaMetadata(m: AaMediaMetadata) {}

    /** ch10 INSTRUMENT_CLUSTER_START (true) / STOP (false). */
    fun onNavCluster(start: Boolean) {}

    /** ch10 0x8003 NavigationStatus: 0 UNAVAILABLE, 1 ACTIVE, 2 INACTIVE, 3 REROUTING. */
    fun onNavStatus(status: Int) {}
    fun onNavTurn(t: AaNavTurn) {}
    fun onNavDistance(d: AaNavDistance) {}
}

/** One CarLife MEDIA_INFO message; art as received from AA (PNG), the CarLife side re-encodes it. */
class CarlifeMediaInfo(
    val source: String,
    val song: String,
    val artist: String,
    val album: String,
    val art: ByteArray?,
    val durationSeconds: Int,
    val playlistNum: Int = 0,
    val songId: String = "-1",
    val mode: Int = 0,
) {
    override fun toString() = "song=\"$song\" artist=\"$artist\" album=\"$album\" duration=${durationSeconds}s source=$source art=${AaMeta.blobInfo(art)}"
}

/** One CarLife NAVI_NEXT_TURN_INFO message (field 6 and the icon are chosen by the CarLife side per setting). */
class NaviTurnInfo(
    val action: Int,
    val nextTurn: Int,
    val roadName: String,
    val totalDistance: Int,
    val remainDistance: Int,
    val timeSeconds: Int,
) {
    override fun toString() = "action=$action nextTurn=$nextTurn road=\"$roadName\" total=${totalDistance}m remain=${remainDistance}m time=${timeSeconds}s"
}

/**
 * What to put in field 6 of NAVI_NEXT_TURN_INFO: in 8.6.7 it is bytes turnIconData (PNG), in apollo-DuerOS/CarProjection int32 time.
 * BOTH - both under number 6: a parser expecting the other wire type moves the foreign one to unknown fields. The choice is in "For developers".
 */
enum class NaviField6(val icon: Boolean, val time: Boolean) {
    BOTH(true, true), ICON(true, false), TIME(false, true), NONE(false, false);

    companion object {
        fun of(icon: Boolean, time: Boolean) = values().first { it.icon == icon && it.time == time }
    }
}

object AaMeta {
    // ch9 MediaPlaybackStatusMessageId
    const val MEDIA_STATUS = 0x8001
    const val MEDIA_INPUT = 0x8002
    const val MEDIA_METADATA = 0x8003

    // ch10 NavigationStatusMessageId
    const val NAV_START = 0x8001
    const val NAV_STOP = 0x8002
    const val NAV_STATUS = 0x8003
    const val NAV_TURN = 0x8004
    const val NAV_DISTANCE = 0x8005
    const val NAV_STATE = 0x8006
    const val NAV_POSITION = 0x8007

    const val STATE_STOPPED = 1
    const val STATE_PLAYING = 2
    const val STATE_PAUSED = 3

    const val NAV_UNAVAILABLE = 0
    const val NAV_ACTIVE = 1
    const val NAV_INACTIVE = 2
    const val NAV_REROUTING = 3

    // CarLife nextTurn (RE/core/base/subscribe/RouteGuideParams.java, gTurnIconName)
    const val T_FRONT = 1
    const val T_RIGHT_FRONT = 2
    const val T_RIGHT = 3
    const val T_RIGHT_BACK = 4
    const val T_BACK = 5
    const val T_LEFT_BACK = 6
    const val T_LEFT = 7
    const val T_LEFT_FRONT = 8
    const val T_RING = 9
    const val T_RING_OUT = 10
    const val T_LEFT_SIDE = 11
    const val T_RIGHT_SIDE = 12
    const val T_LEFT_SIDE_MAIN = 13
    const val T_BRANCH_LEFT_STRAIGHT = 14
    const val T_RIGHT_SIDE_MAIN = 15
    const val T_BRANCH_RIGHT_STRAIGHT = 16
    const val T_BRANCH_CENTER = 17
    const val T_LEFT_SIDE_IC = 18
    const val T_RIGHT_SIDE_IC = 19
    const val T_BRANCH_LEFT = 20
    const val T_BRANCH_RIGHT = 21
    const val T_START = 23
    const val T_DEST = 24
    const val T_IN_FERRY = 29

    /** End of route, like Baidu onNaviStateChange(false): nextTurn 24, roadName "目的地". */
    const val END_ROAD = "目的地"

    /**
     * Honda: maneuver caption when AA sent an empty street (Google Maps when leaving a yard, legacy 0x8004 road="").
     * Baidu sends "无名路" in this case, Yandex substitutes "Turn left" itself. Texts no longer than 16 B UTF-8,
     * HondaClusterRoad passes them without truncation.
     */
    fun noRoadName(nextTurn: Int): String = when (nextTurn) {
        T_FRONT, T_BRANCH_CENTER -> "Прямо"
        T_RIGHT_FRONT, T_RIGHT, T_RIGHT_BACK -> "Направо"
        T_BACK -> "Разворот"
        T_LEFT_FRONT, T_LEFT, T_LEFT_BACK -> "Налево"
        T_RING, T_RING_OUT -> "Круг"
        T_LEFT_SIDE, T_LEFT_SIDE_MAIN, T_BRANCH_LEFT_STRAIGHT, T_LEFT_SIDE_IC, T_BRANCH_LEFT -> "Левее"
        T_RIGHT_SIDE, T_RIGHT_SIDE_MAIN, T_BRANCH_RIGHT_STRAIGHT, T_RIGHT_SIDE_IC, T_BRANCH_RIGHT -> "Правее"
        T_DEST -> "Финиш"
        else -> "Вперёд"
    }

    fun stateName(s: Int?) = when (s) {
        1 -> "STOPPED"
        2 -> "PLAYING"
        3 -> "PAUSED"
        null -> "-"
        else -> "?$s"
    }

    fun navStatusName(s: Int) = when (s) {
        0 -> "UNAVAILABLE"
        1 -> "ACTIVE"
        2 -> "INACTIVE"
        3 -> "REROUTING"
        else -> "?$s"
    }

    /** "<N B PNG>" for the log. */
    fun blobInfo(b: ByteArray?): String {
        if (b == null) return "нет"
        val kind = when {
            b.size >= 4 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() -> "PNG"
            b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "JPEG"
            b.isEmpty() -> "пусто"
            else -> "bin"
        }
        return "<${b.size} Б $kind>"
    }

    // --- parsing ---
    /**
     * How to draw the arrow for nextTurn: kind and exit angle in degrees (0 up, + right).
     * Drawn by the Android helper TurnIcons; only the table is here, so a JVM test can check it.
     */
    enum class GlyphKind { ARROW, U_TURN, RING, RING_OUT, DEST, START }

    class Glyph(val kind: GlyphKind, val angle: Int)

    fun glyph(nextTurn: Int): Glyph = when (nextTurn) {
        T_FRONT, T_BRANCH_CENTER, 22, T_IN_FERRY, 30 -> Glyph(GlyphKind.ARROW, 0)
        T_RIGHT_FRONT -> Glyph(GlyphKind.ARROW, 45)
        T_RIGHT -> Glyph(GlyphKind.ARROW, 90)
        T_RIGHT_BACK -> Glyph(GlyphKind.ARROW, 135)
        T_LEFT_FRONT -> Glyph(GlyphKind.ARROW, -45)
        T_LEFT -> Glyph(GlyphKind.ARROW, -90)
        T_LEFT_BACK -> Glyph(GlyphKind.ARROW, -135)
        T_BACK -> Glyph(GlyphKind.U_TURN, -180)
        T_RING -> Glyph(GlyphKind.RING, 45)
        T_RING_OUT -> Glyph(GlyphKind.RING_OUT, 45)
        T_LEFT_SIDE, T_LEFT_SIDE_MAIN, T_BRANCH_LEFT_STRAIGHT -> Glyph(GlyphKind.ARROW, -25)
        T_RIGHT_SIDE, T_RIGHT_SIDE_MAIN, T_BRANCH_RIGHT_STRAIGHT -> Glyph(GlyphKind.ARROW, 25)
        T_LEFT_SIDE_IC, T_BRANCH_LEFT -> Glyph(GlyphKind.ARROW, -40)
        T_RIGHT_SIDE_IC, T_BRANCH_RIGHT -> Glyph(GlyphKind.ARROW, 40)
        T_START -> Glyph(GlyphKind.START, 0)
        T_DEST -> Glyph(GlyphKind.DEST, 0)
        else -> Glyph(GlyphKind.ARROW, 0)
    }
}

/**
 * Decides what to send to CarLife and when, from AA metadata. No locking: called under the AaBridgeCore monitor.
 * ready() - CarLife START already happened and the link is alive; navHold(on) - whether to hold MODULE_STATUS NAVI for the route
 * (the core combines it with the NAVI hold for TTS).
 */
class MetaRelay(
    private val log: (String, Boolean) -> Unit,
    private val clockMs: () -> Long,
    private val link: () -> CarlifeLink,
    private val ready: () -> Boolean,
    private val navHold: (Boolean) -> Unit,
    private val musicState: (Boolean) -> Unit,
    /** Before the first SHOW and a repeated one after silence: re-arm MODULE_STATUS NAVI 0->1 if the HU requires it (Honda). */
    private val navRearm: () -> Unit = {},
    /** Replace an empty street with the maneuver caption (AaMeta.noRoadName) - Honda. */
    private val emptyRoadText: () -> Boolean = { false },
) {
    // HU subscriptions (CARLIFE_DATA_SUBSCRIBE_START/STOP): music on by default, navigation only on START moduleID=0
    var musicSubscribed = true
        private set
    var navSubscribed = false
        private set

    // music
    var playing = false
        private set
    private var mediaSource = ""
    private var info: CarlifeMediaInfo? = null
    private var infoKey: String? = null
    private var infoPending = false            // MEDIA_INFO deferred while AA is not playing
    private var trackSeq = 0
    private var posMs: Int? = null
    private var lastProgressMs: Int? = null
    private var lastProgressAt = NEVER

    // navigation
    var routeActive = false
        private set
    private var turn: AaNavTurn? = null
    private var turnKey: String? = null
    private var remain: AaNavDistance? = null
    private var total = 0
    private var shown = false
    private var turnDirty = false
    private var lastTurnAt = NEVER
    private var lastShowAt = NEVER
    private var lastSent: String? = null
    private var routeEndedAt = NEVER
    private var navNewSeen = false             // this AA session had 0x8006/0x8007
    private var legacySeen = false
    private var legacyIgnoredLogged = false
    private var awaitSubAt = NEVER             // Honda: after our NAVI 0->1 arrows are held until SUBSCRIBE_START from the HU
    private var heldTurns = 0

    /** New CarLife session: default subscriptions, nothing shown on the HU yet. */
    fun onAttach() {
        musicSubscribed = true
        navSubscribed = false
        shown = false
        lastSent = null
        awaitSubAt = NEVER
        lastProgressMs = null
        lastProgressAt = NEVER
    }

    /** CarLife START (cold): resend what is known, the HU may not know the track and maneuver yet. */
    fun onCarlifeStart() {
        shown = false
        lastSent = null
        awaitSubAt = NEVER
        replayMusic("CarLife START")
        if (routeActive) {
            navHold(true)
            emitTurn(force = true, why = "CarLife START")
        }
    }

    /** SUBSCRIBE_START/STOP from the HU: moduleID 0 navigation, 2 music (subscription numbers, not MODULE_STATUS). */
    fun onSubscribe(moduleId: Int, on: Boolean) {
        when (moduleId) {
            SUB_NAVI -> {
                navSubscribed = on
                log("META подписка навигации: ${if (on) "START, шлю NAVI_NEXT_TURN_INFO" else "STOP"}", true)
                if (on && awaitSubAt != NEVER) {
                    log("META ГУ подписалась через ${clockMs() - awaitSubAt} мс после NAVI=1, придержано стрелок: $heldTurns", true)
                    awaitSubAt = NEVER
                }
                // nothing is sent before CarLife START: everything is resent on START (onCarlifeStart)
                if (on && routeActive && ready()) {
                    // The HU (Honda) resubscribes after every NAVI=1 and takes the arrow only from a SHOW after the subscription.
                    // Honda Breeze 2026-10-17 16:15/16:18: SHOW went out before SUBSCRIBE_START, then only UPDATE -
                    // the HUD showed only a distance without an arrow, the cluster was empty until the end of the route.
                    shown = false
                    lastSent = null
                    navHold(true)
                    emitTurn(force = true, why = "SUBSCRIBE_START", rearm = false)
                }
            }
            SUB_MUSIC -> {
                musicSubscribed = on
                log("META подписка музыки: ${if (on) "START" else "STOP, MEDIA_INFO не шлю"}", true)
                if (on) replayMusic("SUBSCRIBE_START")
            }
            else -> log("META подписка moduleID=$moduleId ${if (on) "START" else "STOP"}: не поддерживаю", false)
        }
    }

    // --- music ---
    /** [notifyPlayer]=false - desktop player (h1054): only the track to the HU, no core reactions to the AA player (MUSIC, HU pause). */
    fun onMediaStatus(s: AaMediaStatus, notifyPlayer: Boolean = true) {
        s.source?.takeIf { it.isNotBlank() }?.let { mediaSource = it }
        s.playbackSeconds?.let { posMs = it * PROGRESS_UNIT }
        if (s.state != null && s.playing != playing) {
            playing = s.playing
            log("META музыка: ${AaMeta.stateName(s.state)}", true)
            if (notifyPlayer) musicState(playing)
            if (playing && infoPending) {
                replayMusic("AA заиграл")
                return
            }
        }
        sendProgress(force = false)
    }

    fun onMediaMetadata(m: AaMediaMetadata) {
        val key = listOf(m.song, m.artist, m.album, m.durationSeconds, m.art?.contentHashCode(), m.art?.size).joinToString("|")
        if (key == infoKey) return
        // the same track with a new cover - same source (the HU tells tracks apart by source), a new track - a new key
        val sameTrack = info?.let { it.song == (m.song ?: "") && it.artist == (m.artist ?: "") && it.album == (m.album ?: "") } == true
        if (!sameTrack) trackSeq++
        infoKey = key
        info = CarlifeMediaInfo(
            source = "${mediaSource.ifEmpty { "aa" }}#$trackSeq",
            song = m.song ?: "",
            artist = m.artist ?: "",
            album = m.album ?: "",
            art = m.art,
            durationSeconds = m.durationSeconds ?: 0,
            // Some HUs cache the cover by songId; "-1" on all tracks left the first track's picture
            // on the cluster while the title changed.
            songId = trackSeq.toString(),
        )
        if (!sameTrack) lastProgressMs = null
        sendInfo(if (sameTrack) "обложка/поля трека обновились" else "новый трек")
    }

    private fun replayMusic(why: String) {
        lastProgressMs = null
        lastProgressAt = NEVER
        if (info != null) sendInfo(why)
        else sendProgress(force = true)
    }

    private fun sendInfo(why: String) {
        val i = info ?: return
        // a paused track is not shown: the HU (Desay G6S, Mazda) considers CarLife music active and mutes the radio
        if (!playing) {
            infoPending = true
            log("META MEDIA_INFO отложен ($why): AA не играет; $i", false)
            return
        }
        infoPending = false
        if (!ready() || !musicSubscribed) {
            log("META MEDIA_INFO отложен ($why): ${if (!ready()) "CarLife не START" else "музыка не подписана"}; $i", false)
            return
        }
        if (link().sendMediaInfo(i)) log("META -> MEDIA_INFO ($why): $i", true)
        sendProgress(force = true)
    }

    private fun sendProgress(force: Boolean) {
        val p = posMs ?: return
        if (!playing || !ready() || !musicSubscribed || info == null) return
        val now = clockMs()
        val last = lastProgressMs
        if (!force && last != null) {
            if (p == last) return
            // like MusicInfoSender: forward no more than once a second, backward (seek) right away
            if (p > last && now - lastProgressAt < PROGRESS_MIN_MS) return
        }
        if (link().sendMediaProgress(p)) {
            lastProgressMs = p
            lastProgressAt = now
            log("META -> MEDIA_PROGRESS_BAR progressBar=$p (${p / PROGRESS_UNIT} с)", false)
        }
    }

    // --- navigation ---
    fun onNavCluster(start: Boolean) {
        log("META навигация: instrument cluster ${if (start) "START" else "STOP"}", true)
        if (!start) endRoute("cluster STOP")
    }

    /**
     * Honda: the core has just raised MODULE_STATUS NAVI=1 - the HU will reply SUBSCRIBE_START and take the arrow only from a SHOW
     * after it. Before the subscription (or SUB_WAIT_MS) arrows are not sent but held: turn/remain keep the latest, and that goes out.
     */
    fun awaitSubscribe() {
        awaitSubAt = clockMs()
        heldTurns = 0
    }

    fun onNavStatus(status: Int) {
        when (status) {
            AaMeta.NAV_ACTIVE, AaMeta.NAV_REROUTING -> startRoute("status ${AaMeta.navStatusName(status)}")
            else -> {
                if (routeActive) endRoute("status ${AaMeta.navStatusName(status)}")
                else log("META навигация: status ${AaMeta.navStatusName(status)}, маршрута нет", false)
            }
        }
    }

    /**
     * Whether to accept a maneuver/distance event. One source per AA session: as soon as new 0x8006/0x8007 arrive,
     * legacy 0x8004/0x8005 are ignored (otherwise the maneuver key jumps between two names). Without a route an event
     * starts one implicitly (the phone may not send the status), except for the tail within TAIL_MS after the route ends.
     */
    private fun acceptNav(legacy: Boolean, what: String): Boolean {
        if (!legacy && !navNewSeen) {
            navNewSeen = true
            if (legacySeen) log("META навигация: пришли новые 0x8006/0x8007, legacy 0x8004/0x8005 дальше игнорирую", true)
        }
        if (legacy) {
            if (navNewSeen) {
                if (!legacyIgnoredLogged) log("META навигация: legacy $what игнорирую, источник - 0x8006/0x8007", false)
                legacyIgnoredLogged = true
                return false
            }
            legacySeen = true
        }
        if (!routeActive) {
            if (clockMs() - routeEndedAt < TAIL_MS) {
                log("META навигация: $what через ${clockMs() - routeEndedAt} мс после конца маршрута - хвост, игнор", false)
                return false
            }
            startRoute("пришёл $what")
        }
        return true
    }

    fun onNavTurn(t: AaNavTurn) {
        if (!acceptNav(t.legacy, "манёвр")) return
        val key = "${t.nextTurn}|${t.keyRoad}|${t.roundaboutExit}"
        val changed = key != turnKey
        turn = t
        if (changed) {
            turnKey = key
            remain = null              // the old distance belongs to the previous maneuver
            total = 0
            turnDirty = true           // the first distance of a new maneuver is sent without throttling
            log("META манёвр: $t", true)
        }
        emitTurn(force = changed, why = if (changed) "новый манёвр" else "манёвр повторён")
    }

    fun onNavDistance(d: AaNavDistance) {
        if (!acceptNav(d.legacy, "дистанция")) return
        // two identical turns in a row (same nextTurn|road|exit): the key does not change, the new maneuver is visible only
        // by the distance jumping up (h137: 10 -> 170 m). Otherwise total stays from the previous turn.
        val prev = remain
        if (prev != null && d.meters - prev.meters >= NEW_TURN_JUMP_M) {
            total = 0
            turnDirty = true
            log("META манёвр: тот же ключ, дистанция ${prev.meters} -> ${d.meters} м - новый поворот", true)
        }
        remain = d
        // totalDistance - the distance at the moment the maneuver changes (Baidu fixes it when the road changes)
        if (total == 0 || d.meters > total) total = d.meters
        emitTurn(force = false, why = "дистанция")
    }

    private fun startRoute(why: String) {
        if (routeActive) return
        routeActive = true
        shown = false
        lastSent = null
        log("META маршрут начат ($why)", true)
        // NAVI=1 without a subscription: VW BT 1538 (h244) sends SUBSCRIBE_START only after NAVI=1
        if (ready()) navHold(true)
    }

    private fun endRoute(why: String) {
        if (!routeActive) return
        routeActive = false
        routeEndedAt = clockMs()
        log("META маршрут закончен ($why)", true)
        if (shown && ready() && navSubscribed) {
            val end = NaviTurnInfo(ACTION_END, AaMeta.T_DEST, AaMeta.END_ROAD, 0, 0, 0)
            if (link().sendNaviTurn(end)) log("META -> NAVI_NEXT_TURN_INFO $end", true)
        }
        shown = false
        turnDirty = false
        turn = null
        turnKey = null
        remain = null
        total = 0
        lastSent = null
        navHold(false)
    }

    /** rearm=false: SHOW in reply to SUBSCRIBE_START - the subscription is the HU's answer to 0->1, otherwise the re-arm would loop. */
    private fun emitTurn(force: Boolean, why: String, rearm: Boolean = true) {
        val t = turn ?: return
        val d = remain ?: return                    // not sent without a distance: the HU would show "0 m"
        if (!ready() || !navSubscribed) return
        val now = clockMs()
        val idle = now - lastTurnAt
        if (!force && !turnDirty && idle < TURN_MIN_MS) return
        // h137 (Honda Civic, empty HU_INFO): after ~40 s without packets the cluster hides the hint and does not revive on UPDATE
        val reshow = shown && idle >= NAVI_RESHOW_MS
        // h243: a car service message or a display mode change hides the hint, the HU does not report it -
        // a periodic SHOW brings it back within NAVI_SHOW_EVERY_MS
        val periodic = shown && now - lastShowAt >= NAVI_SHOW_EVERY_MS
        val road = if (t.road.isBlank() && emptyRoadText()) AaMeta.noRoadName(t.nextTurn) else t.road
        val info = NaviTurnInfo(
            // h137: a hidden hint returns only on SHOW, so the first packet of every maneuver is a SHOW
            if (shown && !reshow && !turnDirty && !periodic) ACTION_UPDATE else ACTION_SHOW, t.nextTurn, road, maxOf(total, d.meters), d.meters, d.timeSeconds ?: 0
        )
        val sig = "${info.action}|${info.nextTurn}|${info.roadName}|${info.totalDistance}|${info.remainDistance}|${info.timeSeconds}"
        // when parked AA sends the same thing: repeat every NAVI_KEEPALIVE_MS so the HU does not decide there is no route
        val keepalive = sig == lastSent
        if (keepalive && idle < NAVI_KEEPALIVE_MS) return
        if (awaitSubAt != NEVER && now - awaitSubAt >= SUB_WAIT_MS) {
            log("META SUBSCRIBE_START от ГУ не пришёл за ${now - awaitSubAt} мс, шлю без него (придержано $heldTurns)", true)
            awaitSubAt = NEVER
        }
        // Honda: re-arm NAVI 0->1 only before the first SHOW and a repeated one after silence (not on a maneuver SHOW or the periodic one)
        if (awaitSubAt == NEVER && info.action == ACTION_SHOW && rearm && (!shown || reshow)) navRearm()   // may set a wait
        if (awaitSubAt != NEVER) {
            if (heldTurns++ == 0) log("META стрелку придерживаю: жду SUBSCRIBE_START от ГУ ($why)", true)
            return
        }
        if (link().sendNaviTurn(info)) {
            val loud = !shown || turnDirty || reshow
            val tag = if (reshow) "$why, повторный показ после ${idle / 1000} с"
                else if (keepalive) "$why, keepalive"
                else if (periodic && !turnDirty) "$why, периодический SHOW"
                else why
            if (info.action == ACTION_SHOW) lastShowAt = now
            shown = true
            turnDirty = false
            lastTurnAt = now
            lastSent = sig
            log("META -> NAVI_NEXT_TURN_INFO ($tag) $info", loud)
        }
    }

    /** The AA session ended: the route and the player went away with it. */
    fun onAaEnded() {
        endRoute("AA-сессия закончилась")
        navNewSeen = false
        legacySeen = false
        legacyIgnoredLogged = false
        routeEndedAt = NEVER
        if (playing) {
            playing = false
            musicState(false)
        }
        posMs = null
        // the track died with AA: do not show a stale one after a restart
        info = null
        infoKey = null
        infoPending = false
    }

    companion object {
        const val SUB_NAVI = 0
        const val SUB_MUSIC = 2

        const val ACTION_SHOW = 1
        const val ACTION_UPDATE = 2
        const val ACTION_END = 3

        /**
         * progressBar in ms: MusicInfoSender (regular channel, not isSecondVehi) sends curTime in ms and throttles on a difference < 1000.
         * duration in MEDIA_INFO is in seconds. If the HU shows progress 1000 times too large, set 1.
         */
        @Volatile @JvmStatic var PROGRESS_UNIT = 1000

        const val PROGRESS_MIN_MS = 1000L
        const val TURN_MIN_MS = 1000L
        /** Repeat of an unchanged maneuver while the route is active (when parked AA sends the same data, dedup silenced it). */
        const val NAVI_KEEPALIVE_MS = 5000L
        /** A pause longer than this: the next packet is a SHOW again, the HU may already have removed the hint. */
        const val NAVI_RESHOW_MS = 10_000L
        /** Honda: how long to wait for SUBSCRIBE_START after NAVI=1 (14-670 ms in logs). Checked on the next AA event (~1 s). */
        const val SUB_WAIT_MS = 1500L
        /** Distance growing with the same maneuver key: this is already the next identical turn (AA step is 10 m). */
        const val NEW_TURN_JUMP_M = 40
        /** SHOW no less often than this while the route is active: the cluster may have hidden the hint by itself (h243, h137). */
        const val NAVI_SHOW_EVERY_MS = 10_000L

        /** Late maneuver/distance after the route ends do not restart it within this window. */
        const val TAIL_MS = 5000L
        private const val NEVER = Long.MIN_VALUE / 4
    }
}
