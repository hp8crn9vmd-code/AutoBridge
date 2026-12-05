package com.autobridge.app.aa

/**
 * PCM музыки AA (48 кГц, стерео) перед отправкой в CarLife MEDIA: эквалайзер, ресэмпл под частоту MEDIA INIT и лог
 * смены настроек (EQ, частота, размер пакета). Вынесено из [AaBridgeCore] без изменения логики и строк лога (ADR 0109);
 * зовётся под блокировкой ядра.
 */
internal class MediaPcmChain(
    private val log: (String, Boolean) -> Unit,
    /** Настройки эквалайзера читаются на каждом буфере: меняются из UI на лету. */
    private val eq: () -> EqSettings,
) {
    private var resampler: MusicResampler? = null    // null при 48000: PCM идёт как есть
    private var rateLogged = SOURCE_RATE
    private var chunkLogged = CarlifeAudio.MAX_CHUNK
    private val equalizer = Equalizer(SOURCE_RATE, 2)
    private var eqLogged: EqSettings? = null

    /** Новая CarLife-сессия: лог частоты и пакета заново, хвост ресэмплера сброшен. */
    fun newSession() {
        rateLogged = SOURCE_RATE
        chunkLogged = CarlifeAudio.MAX_CHUNK
        resampler?.reset()
    }

    /** MEDIA INIT с частотой [rate]: каждый новый INIT - поток с чистого листа. [why] - причина не-48 кГц для лога. */
    fun onInit(rate: Int, why: () -> String) {
        resampler = if (rate == SOURCE_RATE) null else resampler?.takeIf { it.outRate == rate }?.also { it.reset() } ?: MusicResampler(rate)
        if (rate != SOURCE_RATE && rate != rateLogged) {
            log("BRIDGE музыка $rate Гц, ресэмпл $SOURCE_RATE→$rate (${why()})", true)
        }
        rateLogged = rate
    }

    /** Эквалайзер (на месте, в [pcm]) и ресэмпл; пустой результат - ресэмплер копит вход, отправлять нечего. */
    fun process(pcm: ByteArray): ByteArray {
        val e = eq()
        if (e != eqLogged) {
            eqLogged = e
            log("BRIDGE EQ: ${if (e.isFlat) "без обработки" else "полосы ${e.bandsCsv()} дБ, preamp ${e.preamp} дБ"}", false)
        }
        equalizer.update(e)
        equalizer.process(pcm)
        return resampler?.process(pcm) ?: pcm
    }

    /** Размер пакета MEDIA из настройки: в лог при смене. */
    fun noteChunk(chunkMax: Int) {
        if (chunkMax != chunkLogged) {
            chunkLogged = chunkMax
            log("BRIDGE музыка: пакеты по $chunkMax Б (настройка)", true)
        }
    }

    companion object {
        const val SOURCE_RATE = 48000
    }
}
