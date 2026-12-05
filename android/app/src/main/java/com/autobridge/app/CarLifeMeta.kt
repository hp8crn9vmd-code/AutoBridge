package com.autobridge.app

import android.os.SystemClock
import com.autobridge.app.aa.AaBridgeCore
import com.autobridge.app.aa.CarlifeMediaInfo
import com.autobridge.app.aa.NaviTurnInfo
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AA -> CarLife metadata from [CarLifeSession] (ADR 0109, portion 9): MEDIA_INFO with the cover, MEDIA_PROGRESS_BAR,
 * NAVI_NEXT_TURN_INFO with the arrow. Sending, the close flag and the timer come from the session.
 */
internal class CarLifeMeta(
    private val cfg: SessionConfig,
    private val bridge: AaBridgeCore,
    private val sched: ScheduledExecutorService,
    private val closed: AtomicBoolean,
    private val smallPackets: () -> Boolean,
    private val sendCmd: (Int, ByteArray?) -> Unit,
) {
    private val metaExec = Executors.newSingleThreadExecutor { r -> Thread(r, "cl-meta").also { it.isDaemon = true } }
    private var lastArtSrc: ByteArray? = null          // the cl-meta thread only
    private var lastArtJpeg = ByteArray(0)
    private var mediaInfoSeq = 0                        // the cl-meta thread only: the number of the last MEDIA_INFO for the X9 repeat
    private val turnIcons = HashMap<Int, ByteArray>()
    @Volatile private var metaMusicOffLogged = false

    /** The session is closed: cl-meta tasks are no longer needed. */
    fun shutdownNow() {
        metaExec.shutdownNow()
    }

    // All three messages go through one metaExec thread: the MEDIA_INFO -> PROGRESS order is kept, and cover re-encoding
    // and arrow drawing do not hold the bridge monitor (they are called from the AA session thread under it).

    private fun metaSubmit(what: String, task: () -> Unit): Boolean {
        if (closed.get()) return false
        return try {
            metaExec.execute {
                try {
                    if (!closed.get()) task()
                } catch (e: Throwable) {
                    AppLog.e("метаданные: $what", e)
                }
            }
            true
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            false
        }
    }

    fun sendMediaInfo(info: CarlifeMediaInfo): Boolean {
        if (!cfg.metaMusic) {
            if (!metaMusicOffLogged) AppLog.i("метаданные: музыка выключена в настройках, MEDIA_INFO не шлю")
            metaMusicOffLogged = true
            return false
        }
        return metaSubmit("MEDIA_INFO") {
            val art = info.art
            val jpeg = when {
                art == null || art.isEmpty() -> ByteArray(0)
                art.contentEquals(lastArtSrc) -> lastArtJpeg
                else -> {
                    val t = SystemClock.elapsedRealtime()
                    // Mazda 20622111 (h359): a packet > ~16 KiB hangs USB; a 24 KB cover killed the session 3 s after the picture;
                    // Bon-Auto 20362105 (h1063) is under the same limit
                    val limit = MetaImages.artLimit(cfg.metaArt16k || bridge.huSemidriveX9, smallPackets())
                    val j = MetaImages.albumJpeg(art, limit) ?: ByteArray(0)
                    AppLog.i("метаданные: обложка ${PbText.blob(art)} -> ${PbText.blob(j)} за ${SystemClock.elapsedRealtime() - t} мс", ui = false)
                    lastArtSrc = art
                    lastArtJpeg = j
                    j
                }
            }
            val pb = Msgs.mediaInfo(info, jpeg)
            sendCmd(Msg.MEDIA_INFO, pb)
            val seq = ++mediaInfoSeq
            // SEMIDRIVE X9 (CR-V 6, ADR 0067): the cluster icon updates only on the second MEDIA_INFO; the repeat goes via cl-meta
            // and only if nothing newer has gone out, otherwise a copy of the old track would land on top of the new one
            if (bridge.huSemidriveX9) try {
                sched.schedule({
                    metaSubmit("MEDIA_INFO повтор") { if (seq == mediaInfoSeq) sendCmd(Msg.MEDIA_INFO, pb) }
                }, MEDIA_INFO_REPEAT_MS, TimeUnit.MILLISECONDS)
            } catch (_: java.util.concurrent.RejectedExecutionException) {
            }
        }
    }

    fun sendMediaProgress(progressBar: Int): Boolean {
        if (!cfg.metaMusic) return false
        return metaSubmit("MEDIA_PROGRESS_BAR") { sendCmd(Msg.MEDIA_PROGRESS_BAR, Msgs.mediaProgress(progressBar)) }
    }

    private var hondaRoadLogged = false

    /** Honda (channel 2077xxxx/2083xxxx): roadName within ≤24 cells / ≤31 B, otherwise the cluster drops the line. Other head units unchanged. */
    private fun fitRoad(info: NaviTurnInfo): NaviTurnInfo {
        if (!bridge.huHonda) return info
        if (!hondaRoadLogged) {
            hondaRoadLogged = true
            AppLog.i("== Honda приборка: roadName подгоняю под ≤24 клетки / ≤31 Б")
        }
        val road = HondaClusterRoad.fit(info.roadName)
        if (road == info.roadName) return info
        AppLog.i("метаданные: road→\"$road\" (${road.toByteArray(Charsets.UTF_8).size} Б)", ui = false)
        return NaviTurnInfo(info.action, info.nextTurn, road, info.totalDistance, info.remainDistance, info.timeSeconds)
    }

    fun sendNaviTurn(info: NaviTurnInfo): Boolean {
        if (!cfg.metaNavi) return false
        val sent = fitRoad(info)
        return metaSubmit("NAVI_NEXT_TURN_INFO") {
            // route end (action 3) - an empty icon, as Baidu onNaviStateChange(false)
            val icon = if (!cfg.naviField6.icon || info.action == 3) ByteArray(0) else turnIcons.getOrPut(info.nextTurn) {
                MetaImages.turnIcon(info.nextTurn).also {
                    AppLog.i("метаданные: стрелка nextTurn=${info.nextTurn} ${PbText.blob(it)}", ui = false)
                }
            }
            sendCmd(Msg.NAVI_NEXT_TURN_INFO, Msgs.naviNextTurn(sent, cfg.naviField6, icon))
        }
    }

    private companion object {
        const val MEDIA_INFO_REPEAT_MS = 700L
    }
}
