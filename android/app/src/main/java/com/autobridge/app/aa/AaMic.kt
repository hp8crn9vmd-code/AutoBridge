package com.autobridge.app.aa


/** Where to take audio for the AA microphone from. */
enum class MicMode(val key: String, val label: String) {
    /** HU microphone only (recording request over CarLife); no data - keep waiting. */
    CAR("car", "машина"),

    /** Phone microphone only. */
    PHONE("phone", "телефон"),

    /** HU first; if there is no data within HU_TIMEOUT_MS - the phone microphone. */
    AUTO("auto", "авто");

    companion object {
        fun parse(key: String?): MicMode = values().firstOrNull { it.key == key } ?: AUTO
    }
}

/** AA microphone format (MicCaptureFormat in headunit-revived): PCM 16 kHz 16 bit mono, frames of 2048 samples. */
object AaMicFormat {
    const val SAMPLE_RATE = 16000
    const val BITS = 16
    const val CHANNELS = 1
    const val BYTES_PER_SEC = SAMPLE_RATE * 2
    const val CHUNK_FRAMES = 2048
    const val CHUNK_BYTES = CHUNK_FRAMES * 2

    /** Duration of n bytes of PCM in microseconds. */
    fun usForBytes(n: Int): Long = n * 1_000_000L / BYTES_PER_SEC

    /** MEDIA_DATA body on the MIC channel: [timestamp u64 BE, us][PCM]. */
    fun dataPayload(tsUs: Long, pcm: ByteArray): ByteArray {
        val out = ByteArray(8 + pcm.size)
        for (i in 0 until 8) out[i] = (tsUs ushr (56 - 8 * i)).toByte()
        System.arraycopy(pcm, 0, out, 8, pcm.size)
        return out
    }
}

/** The phone asks the HU for the microphone (MicrophoneRequest). Implemented by the bridge core. */
interface AaMicSink {
    /** true = accepted, PCM goes through AaPeer.sendMicPcm. false = refused (the phone gets an error). */
    fun onMicOpen(): Boolean

    fun onMicClose(why: String)
}

/** Audio source on the phone (AudioRecord). */
interface PhoneMic {
    /** Start recording; sink receives PCM16 mono 16 kHz. false = did not start (no permission etc.). */
    fun start(sink: (ByteArray) -> Unit): Boolean

    fun stop()
}

/** Cancellable delayed task (for the fallback timer). */
fun interface MicTimerHandle {
    fun cancel()
}

/**
 * AA microphone routing: who provides audio and from where.
 *  - open from AA: CAR/AUTO modes ask the HU to record (CarLife MIC_RECORD_RECOG_START), PHONE records from the phone right away;
 *  - HU data (VR 0x58001) goes to AA; in AUTO with no data within huTimeoutMs - fallback to the phone microphone;
 *  - close from AA or CarLife loss: stop recording on the HU (MIC_RECORD_END) / on the phone.
 * No Android: everything external comes as lambdas. Log: prefix MIC.
 */
class AaMicRouter(
    private val log: (String, Boolean) -> Unit,
    private val mode: () -> MicMode,
    /** There is a live CarLife session (after START), the HU can be asked to record. */
    private val huLinkUp: () -> Boolean,
    /** Recording request to the HU: true = start, false = stop. false in reply = sending failed. */
    private val huRecord: (start: Boolean) -> Boolean,
    private val phone: () -> PhoneMic?,
    /** PCM -> phone (AapSession.sendMicPcm). */
    private val toAa: (pcm: ByteArray, capturedAtUs: Long) -> Unit,
    private val schedule: (delayMs: Long, task: Runnable) -> MicTimerHandle,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val nowUs: () -> Long = { System.nanoTime() / 1_000 },
    private val huTimeoutMs: Long = HU_TIMEOUT_MS,
    /** Baidu MD (ReceiveDataThread.FILTER_PAKCAGE_NUM) drops the first 20 VR packets after recording starts. */
    private val huSkipPackets: Int = HU_SKIP_PACKETS,
) {
    enum class State { IDLE, HU_WAIT, HU, PHONE }

    private val lock = Any()
    private var state = State.IDLE
    private var openMode = MicMode.AUTO
    private var gen = 0
    private var timer: MicTimerHandle? = null
    private var openedAt = 0L
    private var huReqAt = 0L
    private var huBytes = 0L
    private var huPackets = 0L
    private var huSkipped = 0
    private var huIgnoredLogged = false
    private var huLastLogAt = 0L
    private var huLastLogBytes = 0L
    private var phoneBytes = 0L
    private var phoneStarted = false
    private var fellBack = false
    private var huSilentLogged = false

    val current: State get() = synchronized(lock) { state }
    val bytesFromHu: Long get() = synchronized(lock) { huBytes }
    val bytesFromPhone: Long get() = synchronized(lock) { phoneBytes }

    /** The phone opened the microphone. false = refused (in CAR mode no CarLife, in PHONE AudioRecord did not start). */
    fun open(): Boolean {
        synchronized(lock) {
            if (state != State.IDLE) {
                log("MIC open при уже открытом (${state}): закрываю прошлый", true)
                stopLocked("повторный open")
            }
            val m = mode()
            openMode = m
            gen++
            openedAt = nowMs()
            huBytes = 0
            huPackets = 0
            huSkipped = 0
            huIgnoredLogged = false
            huLastLogAt = 0
            huLastLogBytes = 0
            phoneBytes = 0
            phoneStarted = false
            fellBack = false
            huSilentLogged = false
            val link = huLinkUp()
            log("MIC open от AA: режим=${m.label}, CarLife ${if (link) "жив" else "не готов"}", true)
            when (m) {
                MicMode.PHONE -> return startPhoneLocked("режим «телефон»")
                MicMode.CAR -> {
                    if (!link) {
                        log("MIC отказ: режим «машина», а CarLife-сессии нет", true)
                        return false
                    }
                    if (!requestHuLocked()) {
                        log("MIC отказ: запрос записи к ГУ не ушёл", true)
                        return false
                    }
                    return true
                }
                MicMode.AUTO -> {
                    if (link && requestHuLocked()) return true
                    return startPhoneLocked("авто: ГУ недоступен")
                }
            }
        }
    }

    fun close(why: String) {
        synchronized(lock) {
            if (state == State.IDLE) return
            stopLocked(why)
        }
    }

    /** CarLife session closed (USB broken): HU recording is gone, in AUTO switch to the phone. */
    fun onCarlifeLost() {
        synchronized(lock) {
            if (state != State.HU_WAIT && state != State.HU) return
            log("MIC: CarLife закрыт во время записи с ГУ (получено $huBytes Б)", true)
            timer?.cancel()
            timer = null
            if (openMode == MicMode.AUTO) {
                fellBack = true
                state = State.IDLE
                startPhoneLocked("ГУ отключился")
            }
        }
    }

    /** PCM from the HU (VR 0x58001, message body). */
    fun onHuData(pcm: ByteArray) {
        val captured: Long
        synchronized(lock) {
            when (state) {
                State.HU_WAIT -> {
                    state = State.HU
                    timer?.cancel()
                    timer = null
                    huLastLogAt = nowMs()
                    log("MIC: ГУ прислал первые данные: ${pcm.size} Б спустя ${nowMs() - huReqAt} мс после запроса", true)
                }
                State.HU -> {}
                else -> {
                    if (!huIgnoredLogged) {
                        huIgnoredLogged = true
                        log("MIC: данные ГУ (${pcm.size} Б) при состоянии $state игнорирую", false)
                    }
                    return
                }
            }
            huPackets++
            if (huSkipped < huSkipPackets) {
                huSkipped++
                return
            }
            huBytes += pcm.size
            val t = nowMs()
            if (t - huLastLogAt >= 1000) {
                val dt = (t - huLastLogAt) / 1000.0
                log("MIC: с ГУ ${huBytes} Б (+%.0f Б/с, ждём ${AaMicFormat.BYTES_PER_SEC}), пакетов $huPackets, последний ${pcm.size} Б".format((huBytes - huLastLogBytes) / dt), true)
                huLastLogAt = t
                huLastLogBytes = huBytes
            }
            captured = nowUs() - AaMicFormat.usForBytes(pcm.size)
        }
        toAa(pcm, captured)
    }

    private fun onPhoneData(pcm: ByteArray) {
        val captured: Long
        synchronized(lock) {
            if (state != State.PHONE) return
            phoneBytes += pcm.size
            captured = nowUs() - AaMicFormat.usForBytes(pcm.size)
        }
        toAa(pcm, captured)
    }

    private fun requestHuLocked(): Boolean {
        if (!huRecord(true)) return false
        state = State.HU_WAIT
        huReqAt = nowMs()
        val g = gen
        log("MIC: запросила запись у ГУ (MIC_RECORD_RECOG_START), жду данные ${huTimeoutMs} мс", true)
        timer = schedule(huTimeoutMs, Runnable { onHuTimeout(g) })
        return true
    }

    private fun onHuTimeout(g: Int) {
        synchronized(lock) {
            if (g != gen || state != State.HU_WAIT) return
            if (openMode == MicMode.AUTO) {
                log("MIC: ГУ молчит ${huTimeoutMs} мс (данных 0 Б, пакетов $huPackets): fallback на микрофон телефона", true)
                huRecord(false)
                fellBack = true
                state = State.IDLE
                startPhoneLocked("fallback: ГУ не прислал данных")
            } else if (!huSilentLogged) {
                huSilentLogged = true
                log("MIC: ГУ молчит ${huTimeoutMs} мс, режим «машина»: fallback выключен, жду дальше", true)
            }
        }
    }

    private fun startPhoneLocked(reason: String): Boolean {
        val p = phone()
        if (p == null) {
            log("MIC: микрофон телефона недоступен ($reason)", true)
            return false
        }
        state = State.PHONE
        phoneStarted = true
        val ok = try {
            p.start { onPhoneData(it) }
        } catch (e: Exception) {
            log("MIC: микрофон телефона не запустился: ${e.javaClass.simpleName}: ${e.message}", true)
            false
        }
        if (!ok) {
            state = State.IDLE
            phoneStarted = false
            log("MIC: микрофон телефона не запустился ($reason)", true)
            return false
        }
        log("MIC: источник = микрофон телефона ($reason)", true)
        return true
    }

    private fun stopLocked(why: String) {
        val was = state
        timer?.cancel()
        timer = null
        gen++
        if (was == State.HU_WAIT || was == State.HU) {
            log("MIC: останавливаю запись на ГУ (MIC_RECORD_END)", true)
            huRecord(false)
        }
        if (phoneStarted) {
            try {
                phone()?.stop()
            } catch (_: Exception) {
            }
            phoneStarted = false
        }
        state = State.IDLE
        log(
            "MIC close ($why): был $was, с ГУ ${huBytes} Б ($huPackets пакетов), с телефона ${phoneBytes} Б, " +
                "длительность ${nowMs() - openedAt} мс${if (fellBack) ", был fallback" else ""}", true
        )
    }

    companion object {
        const val HU_TIMEOUT_MS = 2000L

        /** 0: HU packets are not trimmed. Baidu uses 20, but the Honda HU packet size is unknown (at 4096 B that is 2.5 s of speech). */
        const val HU_SKIP_PACKETS = 0
    }
}
